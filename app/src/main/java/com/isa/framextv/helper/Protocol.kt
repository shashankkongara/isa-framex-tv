package com.isa.framextv.helper

/**
 * The contract between the app and its helper process (the one that runs as the shell user).
 *
 * Transport: a TCP socket on the loopback address. Lines of UTF-8 text, one command per line, one
 * reply line per command. A reply starts with "OK" or "ERR".
 *
 * Session:
 *   client: HELLO <token>            server: OK <protocolVersion> sdk=<n> uid=<n>
 *   client: INFO                     server: OK logical=WxH physical=WxH rotation=R display=<0|1> video=<0|1> smaller=<0|1> spots=<0|1>
 *   client: SET <crop|oversize|video> <sx> <sy> <cx> <cy> <durationMs> [size]
 *                                    server: OK            (scale >= 1; cx, cy from 0 to 1; size: the share of
 *                                                         the screen, 0.5 to 1, for video alone)
 *   client: RESET <durationMs>       server: OK
 *   client: PING                     server: OK            (also re-applies the current zoom)
 *   client: FILM                     server: OK film=<0|1> lost=<n> (does a film run through the video chip now, and
 *                                            how often its zoom was lost because the stream began anew). With a film,
 *                                            as far as known: size=WxH fps=<n> hdr=<sdr|hdr|hdr10plus|dolby>, and for dolby
 *                                            fast=<0|1>, whether the fast picture path is on
 *   client: SPOTS x,y x,y ...        server: OK b b ... (how bright these points of the projected picture are, 0 to 255;
 *                                            x and y in ten-thousandths of the screen. Works when INFO says spots=1)
 *   client: PATH <FAST|USUAL>        server: OK            (the projector's fast picture path on or off, only while a Dolby Vision
 *                                            film runs. On the usual one a shade stays where the bars were)
 *   client: PATH WATCH <0|1>         server: OK            (1: turn it on by itself in the first moments of each such film. 0, or the end
 *                                            of the app's connection: not for the next one; the one that runs keeps it)
 *   client: TUNE                    server: OK colour=<n> contrast=<n> sharpness=<n> laser=<n> (what can be read)
 *   client: TUNE <setting> <value>   server: OK   (for the picture mode that is on)
 *   client: PATH NEWS <0|1>          server: OK opening=<0|1> (whether such a film is opening just now; the answer waits until
 *                                            that is other than the number given, at most 8 s. On a connection of its own)
 *   client: KIND                     server: OK kind=<dolby|hdr10|sdr|other> (which kind of picture the apps are asked for; dolby: whatever
 *                                            the device can show. ERR where Android cannot do that)
 *   client: KIND <DOLBY|HDR10|SDR> [package]
 *                                    server: OK            (ask for that kind from now on; video apps that are not on screen are ended, so
 *                                            that they notice, and the video app named is ended even if it is)
 *   client: KEY <androidKeyCode>     server: OK            (presses a key as the shell user)
 *   client: ALIGN OPEN               server: OK            (opens the maker's correction page; then ask for the state)
 *   client: ALIGN STATE              server: OK state=<closed|opening|ready|moving|closing|failed> [at=x,y;x,y;x,y;x,y] [why=<reason>]
 *                                            (corners: top left, top right, bottom left, bottom right, in 3840 by 2160 points)
 *   client: ALIGN MOVE x,y x,y x,y x,y
 *                                    server: OK            (they move one after the other; a new MOVE replaces the last)
 *   client: ALIGN CLOSE              server: OK            (saves the corners once they have arrived and leaves the page)
 *   client: SH <name>                server: OK <output>   (one of the fixed commands in [ShellTask])
 *   client: QUIT                     server: OK            (resets the zoom and exits)
 *
 * A client that does not know the token sends "WHO" as its first line. The helper then repeats its
 * announcement broadcast, which only this app can receive, and closes the connection.
 *
 * Safety: if the helper holds a zoom and hears nothing for [WATCHDOG_MS], it resets the zoom.
 */
object Protocol {
    const val VERSION = 1

    /** Where the helper listens. If another app has taken this port, it takes a free one and announces that. */
    const val DEFAULT_PORT = 47611
    const val WATCHDOG_MS = 8_000L
    const val HEARTBEAT_MS = 2_000L

    const val PACKAGE = "com.isa.framextv"
    const val MAIN_CLASS = "com.isa.framextv.helper.Main"

    /** Sent by the helper to the app when it starts and when asked with WHO. */
    const val ACTION_ANNOUNCE = "com.isa.framextv.HELPER_ANNOUNCE"

    /**
     * Tells the app, at the same receiver, that the display is whole again although no helper is
     * linked: the one-shot commands "stop" and "reset" have taken the zoom off.
     */
    const val ACTION_ZOOM_OFF = "com.isa.framextv.HELPER_ZOOM_OFF"
    const val ANNOUNCE_RECEIVER = "com.isa.framextv.engine.HelperAnnounceReceiver"
    const val EXTRA_TOKEN = "token"
    const val EXTRA_PORT = "port"
    const val EXTRA_VERSION = "version"

    const val MODE_CROP = "crop"
    const val MODE_OVERSIZE = "oversize"

    /** Enlarges only the film, through the projector's video chip. Works when INFO says video=1 and a film runs through it. */
    const val MODE_VIDEO = "video"

    /**
     * The address both ends use. Always the IPv4 loopback: Android's own "loopback address" is
     * IPv6 on some builds and IPv4 on others, and the two ends must agree.
     */
    val LOOPBACK: java.net.InetAddress
        get() = java.net.InetAddress.getByAddress("localhost", byteArrayOf(127, 0, 0, 1))

    const val PID_FILE = "/data/local/tmp/isa-framex-tv-helper.pid"

    /** There while the video chip may be showing a film enlarged. */
    const val VIDEO_MARK_FILE = "/data/local/tmp/isa-framex-tv-video.zoomed"

    /** There while the projector may be holding its fast picture path for this app. */
    const val PATH_MARK_FILE = "/data/local/tmp/isa-framex-tv-path.held"

    /** What Android's list of HDR kinds to leave out was before this app changed it. There only while it is changed. */
    const val KIND_BEFORE_FILE = "/data/local/tmp/isa-framex-tv-kind.before"

    const val SERVICE_COMPONENT = "com.isa.framextv/com.isa.framextv.service.FrameXService"
    const val LISTENER_COMPONENT = "com.isa.framextv/com.isa.framextv.sense.MediaListenerService"

    /**
     * The one-line shell command that starts the helper from an ADB shell and leaves it running
     * after the shell has gone. [apkPath] is the installed APK (Context.getPackageCodePath()).
     *
     * Android hangs up on everything a shell started as soon as the shell ends. On a busy device,
     * as in the first seconds after a restart, that can come before "setsid" has taken the helper
     * out of reach (measured: 8 of 40 launches lost). So the shell ignores the hang-up from the
     * start, which the helper inherits, and stays for a second to let the helper get away.
     */
    fun launchCommand(apkPath: String): String =
        "trap '' HUP; CLASSPATH='$apkPath' setsid nohup app_process / $MAIN_CLASS daemon </dev/null >/dev/null 2>&1 & sleep 1"

    /**
     * Shell commands run once, the first time an ADB shell is available, so that later the app
     * needs ADB only to start the helper. Each is harmless to repeat.
     */
    val SETUP_COMMANDS: List<String> = listOf(
        // Lets the app switch its accessibility service back on and manage wireless debugging itself.
        "pm grant $PACKAGE android.permission.WRITE_SECURE_SETTINGS",
        // Lets the app read the compositor's layer table (where the video sits; no pixels).
        "pm grant $PACKAGE android.permission.DUMP",
        // Lets the app see which film is playing and whether it is paused.
        "cmd notification allow_listener $LISTENER_COMPONENT",
        // Keeps the app's ADB key from expiring after a week without use.
        "settings put global adb_allowed_connection_time 0",
    )
}
