package com.isa.framextv.sense

/**
 * Layer tables for the tests: text the compositor really printed, and hand-made tables in the layouts
 * of older Android versions. The lines are long because the compositor's are.
 */
internal object LayerFixtures {

    /**
     * `dumpsys SurfaceFlinger --hwclayers` on the Android 17 (API 37) TV emulator while this app's test pattern,
     * a full-screen SurfaceView, was in front. Unchanged.
     */
    val API37_TEST_PATTERN = """Display 4619827259835644672 HWC layers (top to bottom):
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 Layer name
           Z |  Window Type |  Comp Type |  Transform |   Disp Frame (LTRB) |          Source Crop (LTRB) |     Frame Rate (Explicit) (Seamlessness) [Focused]
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 de354f3 SurfaceView[com.isa.framextv[...]v.ui.TestPatternActivity](BLAST)#296
           8 |            0 |     DEVICE |          0 |    0    0 1920 1080 |    0.0    0.0 1920.0 1080.0 |                                              [*]
---------------------------------------------------------------------------------------------------------------------------------------------------------------
"""

    /**
     * The same on the emulator's home screen: four layers, top one first. Unchanged.
     */
    val API37_HOME = """Display 4619827259835644672 HWC layers (top to bottom):
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 Layer name
           Z |  Window Type |  Comp Type |  Transform |   Disp Frame (LTRB) |          Source Crop (LTRB) |     Frame Rate (Explicit) (Seamlessness) [Focused]
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 VRI-Taskbar#63
           8 |         2019 |     DEVICE |          0 |    0 1032 1920 1080 |    0.0    0.0 1920.0   48.0 |              Cat::High           Default    [ ]
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 VRI-StatusBar#78
           7 |         2000 |     DEVICE |          0 |    0    0 1920   48 |    0.0    0.0 1920.0   48.0 |              Cat::High           Default    [ ]
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 VRI-com.google.android.apps.nexuslau[...]uslauncher.NexusLauncherActivity#301
           4 |            1 |     DEVICE |          0 |    0    0 1920 1080 |    0.0    0.0 1920.0 1080.0 |              Cat::High           Default    [ ]
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 Wallpaper BBQ wrapper#43
           1 |            0 |     DEVICE |          0 |    0    0 1920 1080 |   42.0  276.0  880.0  748.0 |              Cat::High           Default    [ ]
---------------------------------------------------------------------------------------------------------------------------------------------------------------
"""

    /**
     * The test pattern again while the display showed only the middle 1600 x 900 of the screen (a zoom of 1.2
     * in the crop form). The frame is cut off at the panel's edges; the source crop shows the zoom. Unchanged.
     */
    val API37_TEST_PATTERN_ZOOMED = """Display 4619827259835644672 HWC layers (top to bottom):
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 Layer name
           Z |  Window Type |  Comp Type |  Transform |   Disp Frame (LTRB) |          Source Crop (LTRB) |     Frame Rate (Explicit) (Seamlessness) [Focused]
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 168b66e SurfaceView[com.isa.framextv[...]v.ui.TestPatternActivity](BLAST)#319
           8 |            0 |     DEVICE |          0 |    0    0 1920 1080 |  160.0   90.0 1760.0  990.0 |                                              [*]
---------------------------------------------------------------------------------------------------------------------------------------------------------------
"""

    /**
     * The test pattern behind a system dialog, with the dim layer Android puts between the two. Three layers,
     * one of them a plain colour without a source. Unchanged.
     */
    val API37_DIALOG_OVER_PATTERN = """Display 4619827259835644672 HWC layers (top to bottom):
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 Layer name
           Z |  Window Type |  Comp Type |  Transform |   Disp Frame (LTRB) |          Source Crop (LTRB) |     Frame Rate (Explicit) (Seamlessness) [Focused]
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 VRI-com.android.systemui/com.android.systemui.wifi.WifiDebuggingActivity#362
          12 |            1 |     DEVICE |          0 |  368  200 1552  880 |    0.0    0.0 1184.0  680.0 |        Cat::NoPreference           Default    [*]
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 Dim Layer for - Task=16#365
          11 |            0 | SOLID_COLOR |          0 |    0    0 1920 1080 |    0.0    0.0    0.0    0.0 |                                              [ ]
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 168b66e SurfaceView[com.isa.framextv[...]v.ui.TestPatternActivity](BLAST)#319
           8 |            0 |     DEVICE |          0 |    0    0 1920 1080 |    0.0    0.0 1920.0 1080.0 |                                              [ ]
---------------------------------------------------------------------------------------------------------------------------------------------------------------
"""

    /**
     * Parts of the whole `dumpsys SurfaceFlinger` of the first state. Whole lines, unchanged; "(...)" marks
     * where lines were left out. Kept: the table with what surrounds it, and every other line that could be
     * taken for part of one.
     */
    val API37_FULL_EXCERPT = """Build configuration: [sf PRESENT_TIME_OFFSET=0 FORCE_HWC_FOR_RBG_TO_YUV=0 MAX_VIRT_DISPLAY_DIM=0 RUNNING_WITHOUT_SYNC_FRAMEWORK=0 NUM_FRAMEBUFFER_SURFACE_BUFFERS=2]

Display identification data:
Display 4619827259835644672 (HWC display 0): port=0 pnpId=GGL screenPartStatus=UNSUPPORTED displayName="EMU_display_0"

Wide-Color information:
(...)
DisplayColorSetting: Managed
Display 4619827259835644672 color modes:
(...)
       HWC min duration:         0 ns
(...)
    HWC missed frame count: 272
(...)
  Layer [296] de354f3 SurfaceView[com.isa.framextv/com.isa.framextv.ui.TestPatternActivity](BLAST)#296
(...)
  Layer [297] Background for de354f3 SurfaceView[com.isa.framextv/com.isa.framextv.ui.TestPatternActivity]#297
(...)
  Layer [296] de354f3 SurfaceView[com.isa.framextv/com.isa.framextv.ui.TestPatternActivity](BLAST)#296
(...)
  Layer [297] Background for de354f3 SurfaceView[com.isa.framextv/com.isa.framextv.ui.TestPatternActivity]#297
(...)
 │  │  │  │  │        │  │  ├─ (Relative) Background for de354f3 SurfaceView[c[...]framextv.ui.TestPatternActivity]#297 parent=295 pid=7613 uid=10232
 │  │  │  │  │        │  │  ├─ (Relative) de354f3 SurfaceView[com.isa.framextv[...]framextv.ui.TestPatternActivity]#295 parent=294 pid=7613 uid=10232
 │  │  │  │  │        │  │  │  └─ de354f3 SurfaceView[com.isa.framextv[...]v.ui.TestPatternActivity](BLAST)#296 pid=7613 uid=10232
(...)
 └─ VRI-NotificationShade#79 requestedFrameRate: {0.00 Hz FrameRateCompatibility::Default FrameRateCategory::High} desiredHdrSdrRatio=1 pid=1064 uid=10199


Mergeable Hierarchies


Display 4619827259835644672 HWC layers (top to bottom):
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 Layer name
           Z |  Window Type |  Comp Type |  Transform |   Disp Frame (LTRB) |          Source Crop (LTRB) |     Frame Rate (Explicit) (Seamlessness) [Focused]
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 de354f3 SurfaceView[com.isa.framextv[...]v.ui.TestPatternActivity](BLAST)#296
           8 |            0 |     DEVICE |          0 |    0    0 1920 1080 |    0.0    0.0 1920.0 1080.0 |                                              [*]
---------------------------------------------------------------------------------------------------------------------------------------------------------------

Window Infos:
  max send vsync id: -1
  max send delay (ns): 0 ns
  unsent messages: 0

Displays (1 entries)
Display 4619827259835644672
    port=0
    connectionType=Internal
    colorModes=
        ColorMode::NATIVE
(...)
Display 4619827259835644672 (physical, "EMU_display_0")
(...)
   HWC Support: wideColorGamut=false hdr10plus=false hdr10=false hlg=false dv=false metadata=0 
(...)
  - Output Layer 0xb4000070d02428a0(de354f3 SurfaceView[com.isa.framextv/com.isa.framextv.ui.TestPatternActivity](BLAST)#296)
"""

    /**
     * Hand-made in the layout of Android 12 and 13: rows from the bottom up, depth given relative to the
     * parent. A 4K panel with tunneled video in a letterbox.
     */
    val ANDROID_12_TUNNELED = """Display 4630946423637606531 HWC layers:
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 Layer name
           Z |  Window Type |  Comp Type |  Transform |   Disp Frame (LTRB) |          Source Crop (LTRB) |     Frame Rate (Explicit) (Seamlessness) [Focused]
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 Background for SurfaceView[com.netfl[...]ja/com.netflix.ninja.MainActivity]#0
  rel     -3 |            0 | SOLID_COLOR |          0 |    0    0 3840 2160 |    0.0    0.0    0.0    0.0 |                                              [ ]
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 SurfaceView[com.netflix.ninja/com.netflix.ninja.MainActivity](BLAST)#0
  rel     -2 |            0 |   SIDEBAND |          0 |    0  276 3840 1884 |    0.0    0.0 3840.0 1608.0 |                                              [ ]
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 com.netflix.ninja/com.netflix.ninja.MainActivity#0
  rel      0 |            1 |     DEVICE |          0 |    0    0 3840 2160 |    0.0    0.0 1920.0 1080.0 |                                              [*]
---------------------------------------------------------------------------------------------------------------------------------------------------------------
"""

    /**
     * Hand-made: two displays, the one in use second, with other text around the tables.
     */
    val ANDROID_13_TWO_DISPLAYS = """Some text before the tables.

Display 4619827551948147201 (inactive) HWC layers:
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 Layer name
           Z |  Window Type |  Comp Type |  Transform |   Disp Frame (LTRB) |          Source Crop (LTRB) |     Frame Rate (Explicit) (Seamlessness) [Focused]
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 com.example.cover/com.example.cover.ClockActivity#0
  rel      0 |            1 |     DEVICE |          0 |    0    0 1080 2092 |    0.0    0.0 1080.0 2092.0 |                                              [ ]
---------------------------------------------------------------------------------------------------------------------------------------------------------------

Display 4619827259835644672 (active) HWC layers:
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 Layer name
           Z |  Window Type |  Comp Type |  Transform |   Disp Frame (LTRB) |          Source Crop (LTRB) |     Frame Rate (Explicit) (Seamlessness) [Focused]
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 SurfaceView[org.videolan.vlc/org.vid[...].video.VideoPlayerActivity](BLAST)#0
  rel     -2 |            0 |     DEVICE |          0 |    0  138 1920  942 |    0.0    0.0 1920.0  804.0 |                                              [ ]
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 SurfaceView[org.videolan.vlc/org.vid[...].video.VideoPlayerActivity](BLAST)#1
  rel     -1 |            0 |     DEVICE |          0 |    0    0 1920 1080 |    0.0    0.0 1920.0 1080.0 |                                              [ ]
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 org.videolan.vlc/org.videolan.vlc.gui.video.VideoPlayerActivity#0
  rel      0 |            1 |     CLIENT |          0 |    0    0 1920 1080 |    0.0    0.0 1920.0 1080.0 |                                              [*]
---------------------------------------------------------------------------------------------------------------------------------------------------------------

h/w composer state:
  h/w composer enabled
"""

    /**
     * Hand-made in the layout of Android 11: dashes with gaps between the rows, the old SurfaceView names,
     * long names shortened.
     */
    val ANDROID_11 = """Display 19261083906282752 HWC layers:
-----------------------------------------------------------------------------------------------------------------------------------------------
 Layer name
           Z |  Window Type |  Comp Type |  Transform |   Disp Frame (LTRB) |          Source Crop (LTRB) |     Frame Rate (Explicit) [Focused]
-----------------------------------------------------------------------------------------------------------------------------------------------
 com.android.systemui.ImageWallpaper#0
  rel      0 |         2013 |     DEVICE |          0 |    0    0 1920 1080 |    0.0    0.0 1920.0 1080.0 |                               [ ]
- - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - -
 SurfaceView - com.google.android.you[...].youtube.tv.activity.ShellActivity#0
  rel     -2 |            0 |     DEVICE |          0 |  240    0 1680 1080 |    0.0    0.0 1440.0 1080.0 |                               [ ]
- - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - -
 com.google.android.youtube.tv/com.go[...].youtube.tv.activity.ShellActivity#0
  rel      0 |            1 |     CLIENT |          0 |    0    0 1920 1080 |    0.0    0.0 1920.0 1080.0 |                               [*]
- - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - -
"""

    /**
     * Hand-made in the layout of Android 10: no window type, composition in mixed case.
     */
    val ANDROID_10 = """Display 19260422155234049 HWC layers:
-------------------------------------------------------------------------------------------
 Layer name
           Z |  Comp Type |  Transform |   Disp Frame (LTRB) |          Source Crop (LTRB)
-------------------------------------------------------------------------------------------
 SurfaceView - org.videolan.vlc/org.v[...].vlc.gui.video.VideoPlayerActivity#0
  rel     -2 |     Device |          0 |    0    0 1920 1080 |    0.0    0.0 1280.0  720.0
- - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - -
 org.videolan.vlc/org.videolan.vlc.gui.video.VideoPlayerActivity#0
  rel      0 |     Client |          0 |    0    0 1920 1080 |    0.0    0.0 1920.0 1080.0
- - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - -
"""

    /**
     * Hand-made in the layout of Android 8 and 9: no window type, no transform, depth as a plain number.
     */
    val ANDROID_9 = """Display 0 HWC layers:
-------------------------------------------------------------------------------
 Layer name
           Z |  Comp Type |   Disp Frame (LTRB) |          Source Crop (LTRB)
-------------------------------------------------------------------------------
 com.android.systemui.ImageWallpaper#0
           0 | SolidColor |    0    0 1920 1080 |    0.0    0.0    0.0    0.0
- - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - -
 SurfaceView - org.videolan.vlc/org.v[...].vlc.gui.video.VideoPlayerActivity#0
       21010 |   Sideband |    0  140 1920  940 |    0.0    0.0 1920.0  800.0
- - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - -
 org.videolan.vlc/org.videolan.vlc.gui.video.VideoPlayerActivity#0
       21015 |     Device |    0    0 1920 1080 |    0.0    0.0 1920.0 1080.0
- - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - -
"""

    /**
     * Hand-made: rows from the top down without the title saying so, as a version between 14 and 16 might
     * print them. The depth column, counting down, gives the order away.
     */
    val TOP_FIRST_UNSAID = """Display 4619827259835644672 (active) HWC layers:
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 Layer name
           Z |  Window Type |  Comp Type |  Transform |   Disp Frame (LTRB) |          Source Crop (LTRB) |     Frame Rate (Explicit) (Seamlessness) [Focused]
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 VRI-org.videolan.vlc/org.videolan.vlc.gui.video.VideoPlayerActivity#31
           9 |            1 |     DEVICE |          0 |    0    0 1920 1080 |    0.0    0.0 1920.0 1080.0 |                                              [*]
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 4f1c2aa SurfaceView[org.videolan.vlc[...]video.VideoPlayerActivity](BLAST)#33
           8 |            0 |     DEVICE |          0 |    0    0 1920 1080 |    0.0    0.0 1920.0 1080.0 |                                              [ ]
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 4f1c2aa SurfaceView[org.videolan.vlc[...]video.VideoPlayerActivity](BLAST)#35
           7 |            0 |     DEVICE |          0 |    0  138 1920  942 |    0.0    0.0 1920.0  804.0 |                                              [ ]
---------------------------------------------------------------------------------------------------------------------------------------------------------------
"""

    /**
     * Hand-made: a 4K panel while the oversize form of the display zoom (1.24) is on.
     */
    val OVERSIZE_ZOOM = """Display 4630946423637606531 HWC layers:
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 Layer name
           Z |  Window Type |  Comp Type |  Transform |   Disp Frame (LTRB) |          Source Crop (LTRB) |     Frame Rate (Explicit) (Seamlessness) [Focused]
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 SurfaceView[com.netflix.ninja/com.netflix.ninja.MainActivity](BLAST)#0
  rel     -2 |            0 |     DEVICE |          0 | -461 -259 4301 2419 |    0.0    0.0 3840.0 2160.0 |                                              [ ]
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 com.netflix.ninja/com.netflix.ninja.MainActivity#0
  rel      0 |            1 |     DEVICE |          0 | -461 -259 4301 2419 |    0.0    0.0 1920.0 1080.0 |                                              [*]
---------------------------------------------------------------------------------------------------------------------------------------------------------------
"""

    /** What the compositor prints when the caller may not read its state. */
    const val DENIED = "Permission Denial: can't dump SurfaceFlinger from pid=12345, uid=10123\n"
}
