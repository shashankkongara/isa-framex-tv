package com.isa.framextv.helper

import android.os.Build
import android.os.Process
import com.isa.framextv.core.PictureKind
import kotlin.system.exitProcess

/**
 * Entry point of the helper that runs as the shell user:
 *
 *   CLASSPATH=<path to this APK> app_process / com.isa.framextv.helper.Main <command> [args]
 *
 *   daemon [port]                     stay running and take orders from the app (normal use).
 *                                     This is the supervisor: it starts the worker below and
 *                                     starts it again if it dies. It first stops a helper that
 *                                     is already running.
 *   worker [port]                     the server itself. Started by the supervisor; it stops
 *                                     when the process that started it goes away.
 *
 * One-shot commands, for trying things by hand over ADB:
 *   info                              print what this process can see, and whether a helper runs
 *   crop <scale> [cx cy]              zoom by cropping the layer stack (cx, cy from 0 to 1)
 *   oversize <scale> [cx cy]          zoom by making the display rectangle larger than the panel
 *   stretch <sx> <sy> [cx cy]         a different scale on each axis
 *   video <scale> [cx cy]             zoom only the film, through the projector's video chip
 *   reset                             back to the default projection
 *   stop                              stop a running helper and go back to the default projection
 *   kind-back                         ask the apps for every kind of picture again, as before this app changed it
 *   media                             what is playing, as the app would be told
 *   setup                             run the first-run shell commands, as the app would ask
 *
 * A one-shot zoom stays until "reset": nothing watches over it.
 *
 * Exit codes ([Exit]): 0 done, or stopped because the app asked; 1 error; 10 the app's APK is
 * gone; 11 another helper took over; 13 the worker kept failing and the supervisor gave up.
 * A worker also ends with 2 when it can get no port and with 12 when its supervisor has gone.
 */
object Main {

    private const val USAGE =
        "usage: daemon [port] | info | crop <scale> [cx cy] | oversize <scale> [cx cy] | " +
            "stretch <sx> <sy> [cx cy] | video <scale> [cx cy] | reset | stop | kind-back | media | setup"

    /** How long telling the app may take. */
    private const val TELL_MS = 5_000L

    private val ONE_SHOTS = setOf("info", "crop", "oversize", "stretch", "video", "reset", "stop", "kind-back", "media", "setup")

    /**
     * Words in the output of "info" and "stop" that the scripts in tools/ look for. They are
     * repeated in tools/common.sh; ToolsInStepTest fails when the two differ.
     */
    internal const val SAYS_RUNNING = "helper=running"

    /** "info": the supervisor is up and its worker is not serving yet. */
    internal const val SAYS_STARTING = "helper=starting"

    /** "info": no helper is running. */
    internal const val SAYS_NOT_RUNNING = "helper=stopped"

    /** "stop": followed by the pids that were stopped, or "none". */
    internal const val SAYS_STOPPED = "stopped="

    /** Runs one command and ends the process with its exit code. */
    @JvmStatic
    fun main(args: Array<String>) {
        val code = try {
            run(args.firstOrNull() ?: "info", args.drop(1))
        } catch (t: Throwable) {
            val root = generateSequence(t) { it.cause }.last()
            HelperLog.w("helper failed", t)
            println("ERR ${root.javaClass.name}: ${root.message}")
            Exit.ERROR
        }
        exitProcess(code)
    }

    private fun run(command: String, args: List<String>): Int = when (command) {
        Role.SUPERVISOR.word -> port(args)?.let { Supervisor(it).run() } ?: refuse("the port must be a number from 1024 to 65535")
        Role.WORKER.word -> port(args)?.let { Daemon(it).run() } ?: refuse("the port must be a number from 1024 to 65535")
        else -> oneShot(command, args)
    }

    /** The port to use: the default, or the one argument if it is a port an app may listen on. */
    private fun port(args: List<String>): Int? = when (args.size) {
        0 -> Protocol.DEFAULT_PORT
        1 -> args[0].toIntOrNull()?.takeIf { it in 1024..65535 }
        else -> null
    }

    private fun refuse(why: String): Int {
        println("ERR $why")
        println(USAGE)
        return Exit.ERROR
    }

    private fun oneShot(command: String, args: List<String>): Int {
        if (command !in ONE_SHOTS) return refuse("unknown command $command")
        val zoomer = Zoomer()
        println("sdk=${Build.VERSION.SDK_INT} uid=${Process.myUid()} pid=${Process.myPid()} ${zoomer.describe()}")
        val error: String? = when (command) {
            "info" -> {
                println("displays=${DisplayHack.physicalDisplayIds().joinToString(",")}")
                DisplayHack.lastError?.let { println("note=${Reply.fit(it)}") }
                println(helperStatus())
                null
            }
            "reset" -> zoomer.resetNow(force = true).also { problem -> if (problem == null) tellAppZoomIsOff() }
            "crop" -> zoomNow(zoomer, Protocol.MODE_CROP, args.take(1) + args.take(1), args.drop(1))
            "oversize" -> zoomNow(zoomer, Protocol.MODE_OVERSIZE, args.take(1) + args.take(1), args.drop(1))
            "stretch" -> zoomNow(zoomer, Protocol.MODE_CROP, args.take(2), args.drop(2))
            "video" -> zoomNow(zoomer, Protocol.MODE_VIDEO, args.take(1) + args.take(1), args.drop(1))
            "stop" -> {
                val stopped = Retirement.retire(PidFile.read())
                PidFile.delete()
                println(SAYS_STOPPED + if (stopped.isEmpty()) "none" else stopped.joinToString(","))
                // After the helper has gone, so that it cannot put its zoom back.
                zoomer.resetNow().also { problem -> if (problem == null) tellAppZoomIsOff() }
            }
            "kind-back" -> runCatching { KindSwitch().turnTo(PictureKind.DOLBY_VISION) }.exceptionOrNull()?.toString()
            "media" -> said(ShellTask.MEDIA.run())
            else -> said(ShellTask.SETUP.run())
        }
        println(if (error == null) "OK" else "ERR $error")
        return if (error == null) Exit.OK else Exit.ERROR
    }

    /**
     * Lets the app know that nothing is zoomed any more. An app whose helper has gone cannot see
     * that, and would hold its magnifier back for fear of zooming twice.
     */
    private fun tellAppZoomIsOff() {
        Exec.call(
            listOf(
                "am", "broadcast", "-n", "${Protocol.PACKAGE}/${Protocol.ANNOUNCE_RECEIVER}",
                "-a", Protocol.ACTION_ZOOM_OFF, "--receiver-foreground",
            ),
            TELL_MS,
        )
    }

    /**
     * Sets a zoom at once. [scales] are sx and sy, [centre] is empty or cx and cy. The numbers go
     * through the same checks as the app's SET command.
     */
    private fun zoomNow(zoomer: Zoomer, mode: String, scales: List<String>, centre: List<String>): String? {
        if (scales.size != 2 || (centre.isNotEmpty() && centre.size != 2)) return USAGE
        val where = centre.ifEmpty { listOf("0.5", "0.5") }
        return when (val command = Command.parse((listOf("SET", mode) + scales + where).joinToString(" "))) {
            is Command.Set -> zoomer.set(command.mode, command.zoom, 0)
            is Command.Invalid -> command.reason
            else -> USAGE
        }
    }

    /** Prints what a shell task said and turns a failure into an error for the last line. */
    private fun said(reply: TaskReply): String? {
        if (reply.ok) {
            if (reply.text.isNotEmpty()) println(reply.text)
            return null
        }
        return reply.text
    }

    /** One line about the long-running helper, from the PID file and the processes it names. */
    private fun helperStatus(): String {
        val pids = PidFile.read()
        val supervisor = pids?.supervisor?.takeIf { Processes.look(it) == Role.SUPERVISOR }
        val worker = pids?.worker?.takeIf { Processes.look(it) == Role.WORKER }
        return when {
            worker != null -> "$SAYS_RUNNING supervisor=${supervisor ?: 0} worker=$worker port=${Processes.portOf(worker)}"
            supervisor != null -> "$SAYS_STARTING supervisor=$supervisor port=${Processes.portOf(supervisor)}"
            else -> SAYS_NOT_RUNNING
        }
    }
}
