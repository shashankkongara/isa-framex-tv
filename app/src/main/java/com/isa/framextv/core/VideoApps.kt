package com.isa.framextv.core

/**
 * Apps this app knows play films and shows. Any other app counts as a video app too while it has a
 * playing media session, or once the viewer has saved a zoom for it; this list only covers apps
 * that give no such sign. A wrong or missing name does no harm.
 */
object VideoApps {

    val KNOWN: Set<String> = setOf(
        // YouTube and clients
        "com.google.android.youtube.tv",
        "com.google.android.youtube.tvunplugged",
        "com.google.android.youtube.tvkids",
        "com.teamsmart.videomanager.tv",
        "com.liskovsoft.smarttubetv.beta",
        // Subscription services
        "com.netflix.ninja",
        "com.amazon.amazonvideo.livingroom",
        "com.amazon.avod",
        "com.disney.disneyplus",
        "com.hulu.livingroomplus",
        "com.wbd.stream",
        "com.hbo.hbonow",
        "com.apple.atve.androidtv.appletv",
        "com.peacocktv.peacockandroid",
        "com.cbs.ott",
        "com.crunchyroll.crunchyroid",
        "in.startv.hotstar",
        "com.graymatrix.did",
        "com.sonyliv",
        "com.tubitv",
        "tv.pluto.android",
        "com.google.android.videos",
        "tv.twitch.android.app",
        // Players
        "org.xbmc.kodi",
        "org.videolan.vlc",
        "com.plexapp.android",
        "org.jellyfin.androidtv",
        "tv.emby.embyatv",
        "com.mxtech.videoplayer.ad",
        "com.stremio.one",
        // This app's own test film
        "com.isa.framextv",
    )

    /** Screens that must never be zoomed, whatever they play. The home screen is added at run time. */
    val NEVER: Set<String> = setOf(
        "com.android.systemui",
        "com.android.tv.settings",
        "com.google.android.tv.settings",
        "com.android.settings",
        "com.google.android.apps.tv.launcherx",
        "com.google.android.tvlauncher",
        "com.google.android.leanbacklauncher",
        "com.google.android.katniss",
        "com.google.android.inputmethod.latin",
        "com.google.android.tv.axel",
    )

    fun isKnown(pkg: String?): Boolean = pkg != null && pkg in KNOWN

    fun isNever(pkg: String?): Boolean = pkg == null || pkg in NEVER
}
