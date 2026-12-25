package com.isa.framextv.helper

import android.graphics.Point
import android.graphics.Rect
import android.os.Build
import android.os.IBinder
import java.lang.reflect.Method

/**
 * Hidden-API access to the physical display, for the helper process that runs as the shell user.
 *
 * Everything here is reflection on platform classes that are not part of the public SDK. It only
 * works in a process started with app_process from an ADB shell, where the shell user holds
 * ACCESS_SURFACE_FLINGER and hidden-API checks are off.
 *
 * Classes, methods and service links are looked up once and kept: the zoom is written sixty times
 * a second during a glide and the sizes are read again with every heartbeat.
 */
internal object DisplayHack {

    private val surfaceControl: Class<*> by lazy { Class.forName("android.view.SurfaceControl") }

    /** com.android.server.display.DisplayControl, which took over the display-token calls in Android 14. */
    private val displayControl: Class<*>? by lazy { loadDisplayControl() }

    /** A link to the window service with the three calls used on it. */
    private class WindowService(val service: Any, val initialSize: Method, val baseSize: Method, val rotation: Method?)

    /** A reusable compositor transaction with the two calls used on it. */
    private class Transaction(val instance: Any, val setProjection: Method, val apply: Method)

    @Volatile
    private var windowService: WindowService? = null
    private var transaction: Transaction? = null

    /** What went wrong last, in a few words. Null when nothing has. */
    @Volatile
    var lastError: String? = null
        private set

    private fun loadDisplayControl(): Class<*>? {
        if (Build.VERSION.SDK_INT < 34) return null
        return try {
            val factory = Class.forName("com.android.internal.os.ClassLoaderFactory")
            val create = factory.getDeclaredMethod(
                "createClassLoader",
                String::class.java, String::class.java, String::class.java, ClassLoader::class.java,
                Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, String::class.java,
            )
            val serverJars = System.getenv("SYSTEMSERVERCLASSPATH")?.takeIf { it.isNotBlank() }
                ?: "/system/framework/services.jar"
            val loader = create.invoke(
                null, serverJars, null, null, ClassLoader.getSystemClassLoader(), 0, true, null,
            ) as ClassLoader
            val cls = loader.loadClass("com.android.server.display.DisplayControl")
            val load = Runtime::class.java.getDeclaredMethod("loadLibrary0", Class::class.java, String::class.java)
            load.isAccessible = true
            load.invoke(Runtime.getRuntime(), cls, "android_servers")
            cls
        } catch (t: Throwable) {
            lastError = "DisplayControl: ${describe(t)}"
            null
        }
    }

    /** The ids of the physical displays, or none when no known method works on this version. */
    fun physicalDisplayIds(): LongArray {
        val owners = listOfNotNull(displayControl, surfaceControl)
        for (owner in owners) {
            try {
                return owner.getMethod("getPhysicalDisplayIds").invoke(null) as LongArray
            } catch (t: Throwable) {
                lastError = "getPhysicalDisplayIds on ${owner.simpleName}: ${describe(t)}"
            }
        }
        return LongArray(0)
    }

    /** Token of the built-in (first physical) display, or null if no known method works on this version. */
    fun physicalDisplayToken(): IBinder? {
        // Android 14+: DisplayControl.getPhysicalDisplayToken(long)
        displayControl?.let { dc ->
            for (id in physicalDisplayIds()) {
                try {
                    val token = dc.getMethod("getPhysicalDisplayToken", Long::class.javaPrimitiveType).invoke(null, id)
                    if (token is IBinder) return token
                } catch (t: Throwable) {
                    lastError = "DisplayControl.getPhysicalDisplayToken: ${describe(t)}"
                }
            }
        }
        // Android 10 to 13: SurfaceControl.getInternalDisplayToken()
        try {
            val token = surfaceControl.getMethod("getInternalDisplayToken").invoke(null)
            if (token is IBinder) return token
        } catch (t: Throwable) {
            lastError = "getInternalDisplayToken: ${describe(t)}"
        }
        // Android 10 to 13, by id
        for (id in physicalDisplayIds()) {
            try {
                val token = surfaceControl.getMethod("getPhysicalDisplayToken", Long::class.javaPrimitiveType).invoke(null, id)
                if (token is IBinder) return token
            } catch (t: Throwable) {
                lastError = "SurfaceControl.getPhysicalDisplayToken: ${describe(t)}"
            }
        }
        // Android 9 and older: SurfaceControl.getBuiltInDisplay(0)
        try {
            val token = surfaceControl.getMethod("getBuiltInDisplay", Int::class.javaPrimitiveType).invoke(null, 0)
            if (token is IBinder) return token
        } catch (t: Throwable) {
            lastError = "getBuiltInDisplay: ${describe(t)}"
        }
        return null
    }

    /**
     * Sets how the layer stack (what apps draw) maps onto the display that [token] stands for.
     * [layerStack] is in logical pixels, [display] in physical pixels, [orientation] is the
     * display's rotation as the window service counts it. Throws when the system will not take it.
     */
    @Synchronized
    fun setProjection(token: IBinder, layerStack: Rect, display: Rect, orientation: Int) {
        val modern = try {
            val tx = transaction ?: newTransaction().also { transaction = it }
            tx.setProjection.invoke(tx.instance, token, orientation, layerStack, display)
            tx.apply.invoke(tx.instance)
            return
        } catch (t: Throwable) {
            // It may hold half a request now; begin with a new one next time.
            transaction = null
            lastError = "Transaction.setDisplayProjection: ${describe(t)}"
            t
        }
        // Older static form on the global transaction (Android 9 and older).
        try {
            surfaceControl.getMethod("openTransaction").invoke(null)
            try {
                surfaceControl.getMethod(
                    "setDisplayProjection",
                    IBinder::class.java, Int::class.javaPrimitiveType, Rect::class.java, Rect::class.java,
                ).invoke(null, token, orientation, layerStack, display)
            } finally {
                surfaceControl.getMethod("closeTransaction").invoke(null)
            }
        } catch (t: Throwable) {
            // Report the failure of the form this Android version really has.
            val modernIsMissing = modern is NoSuchMethodException || modern is ClassNotFoundException
            throw if (modernIsMissing) t else modern
        }
    }

    /** One transaction serves every write: applying it empties it, ready for the next. */
    private fun newTransaction(): Transaction {
        val type = Class.forName("android.view.SurfaceControl\$Transaction")
        return Transaction(
            instance = type.getConstructor().newInstance(),
            setProjection = type.getMethod(
                "setDisplayProjection",
                IBinder::class.java, Int::class.javaPrimitiveType, Rect::class.java, Rect::class.java,
            ),
            apply = type.getMethod("apply"),
        )
    }

    /** Size apps lay out in (after any `wm size` override) and the size of the panel as the system sees it. */
    data class Sizes(val logical: Point, val physical: Point, val rotation: Int)

    /** Asks the window service for the sizes as they are now. Null when it cannot be asked. */
    fun readSizes(): Sizes? {
        // Two tries: the link that was kept is useless if the window service has restarted since.
        repeat(2) {
            try {
                val wm = windowService ?: findWindowService().also { windowService = it }
                val initial = Point()
                val base = Point()
                wm.initialSize.invoke(wm.service, 0, initial)
                wm.baseSize.invoke(wm.service, 0, base)
                val rotation = try {
                    wm.rotation?.invoke(wm.service) as? Int ?: 0
                } catch (t: Throwable) {
                    0
                }
                return Sizes(logical = base, physical = initial, rotation = rotation)
            } catch (t: Throwable) {
                windowService = null
                lastError = "readSizes: ${describe(t)}"
            }
        }
        return null
    }

    private fun findWindowService(): WindowService {
        val binder = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java).invoke(null, "window") as IBinder
        val service = Class.forName("android.view.IWindowManager\$Stub")
            .getMethod("asInterface", IBinder::class.java).invoke(null, binder)
            ?: throw IllegalStateException("no window service")
        val type = Class.forName("android.view.IWindowManager")
        return WindowService(
            service = service,
            initialSize = type.getMethod("getInitialDisplaySize", Int::class.javaPrimitiveType, Point::class.java),
            baseSize = type.getMethod("getBaseDisplaySize", Int::class.javaPrimitiveType, Point::class.java),
            rotation = runCatching { type.getMethod("getDefaultDisplayRotation") }.getOrNull(),
        )
    }

    private fun describe(t: Throwable): String {
        val root = generateSequence(t) { it.cause }.last()
        return "${root.javaClass.simpleName}: ${root.message}"
    }
}
