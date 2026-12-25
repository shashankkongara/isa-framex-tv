package com.isa.framextv.ui

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import java.util.concurrent.ConcurrentHashMap

/**
 * The visible names of apps ("Netflix" for "com.netflix.ninja").
 *
 * Asking Android for a name can take a moment, so [resolve] is for a background thread; what it
 * found is kept and can be read from any thread with [cached].
 */
internal class AppNames(context: Context) {

    private val packages: PackageManager = context.applicationContext.packageManager
    private val known = ConcurrentHashMap<String, String>()

    /** The name found earlier for the app [pkg], or null when [resolve] has not found one yet. */
    fun cached(pkg: String): String? = known[pkg]

    /**
     * The name of the app [pkg]. An app that is not installed any more, or that Android does not
     * let this app see, keeps its package name. Not for the main thread.
     */
    fun resolve(pkg: String): String {
        known[pkg]?.let { return it }
        val name = try {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packages.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                packages.getApplicationInfo(pkg, 0)
            }
            packages.getApplicationLabel(info).toString().trim().ifEmpty { pkg }
        } catch (e: PackageManager.NameNotFoundException) {
            pkg
        } catch (e: RuntimeException) {
            // The package manager can fail in passing, for example while an app is being
            // updated. Not kept, so the next time gets another try.
            Log.w(TAG, "Screens: no name for $pkg", e)
            return pkg
        }
        known[pkg] = name
        return name
    }
}
