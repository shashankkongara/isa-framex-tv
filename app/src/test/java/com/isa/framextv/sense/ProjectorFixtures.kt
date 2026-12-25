package com.isa.framextv.sense

/** Parts of `dumpsys SurfaceFlinger` as a Hisense-made projector (MediaTek, Android 12) printed them. "(...)" marks what was left out. */
internal object ProjectorFixtures {

    /** Prime Video plays a film in 1920 x 1080 below its own controls. */
    val PRIME_1080P = """Display 0 HWC layers:
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 Layer name
           Z |  Window Type |  Comp Type |  Transform |   Disp Frame (LTRB) |          Source Crop (LTRB) |     Frame Rate (Explicit) (Seamlessness) [Focused]
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 SurfaceView[com.amazon.amazonvideo.l[...].ignition.IgnitionActivity](BLAST)#1
  rel      0 |            0 |     DEVICE |          0 |    0    0 3840 2160 |    0.0    0.0 1920.0 1080.0 | 25.00fps ExactOrMultiple      OnlySeamless    [*]
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 SurfaceView[com.amazon.amazonvideo.l[...].ignition.IgnitionActivity](BLAST)#0
  rel      0 |            0 |     DEVICE |          0 |    0    0 3840 2160 |    0.0    0.0 1920.0 1080.0 |                                              [*]
---------------------------------------------------------------------------------------------------------------------------------------------------------------

Planner is disabled
h/w composer state:
  h/w composer enabled
======MTK_DTV HAL Dump infomation Begin======
(...)
        2 HWC Layers
-----------------------------------------------------------------------------------------------------------------------------------
HWC Layer :40 (unknow)
        Visible Region                  Surface Damage
        [0, 0, 3840, 2160]              None
    Compostion Type : Device    Z = 0 Buffer handle/Fence = 0xf4056f80/-1     Foramt = ? 00000011     dataspace = 0     mPlaneAlpha = 1     Transform = None     Blend = None
     Source crop (l,t,r,b) = [0, 0, 1920, 1080]  Display frame (l,t,r,b) = [0, 0, 3840, 2160]
    layer buffer's memory type is IOMMU_MEMORY
-----------------------------------------------------------------------------------------------------------------------------------
HWC Layer :38 (unknow)
        Visible Region                  Surface Damage
        [0, 0, 3840, 2160]              [0, 0, 0, 0]
    Compostion Type : Device    Z = 1 Buffer handle/Fence = 0xf4055e00/-1     Foramt = RGBA_8888     dataspace = 0     mPlaneAlpha = 1     Transform = None     Blend = Premultiplied
     Source crop (l,t,r,b) = [0, 0, 1920, 1080]  Display frame (l,t,r,b) = [0, 0, 3840, 2160]
    layer buffer's memory type is IOMMU_MEMORY
-----------------------------------------------------------------------------------------------------------------------------------
HWC Layer :0 (Client Target)
        Visible Region                  Surface Damage
        [0, 0, 1920, 1080]              None
    Compostion Type : Client Target    Z = 0 Buffer handle/Fence = 0xf4055b80/-1     Foramt = RGBA_8888     dataspace = 0     mPlaneAlpha = 1     Transform = None     Blend = Premultiplied
     Source crop (l,t,r,b) = [0, 0, 1920, 1080]  Display frame (l,t,r,b) = [0, 0, 1920, 1080]
-----------------------------------------------------------------------------------------------------------------------------------
curTimingWidth = 3840, curTimingHeight = 2160
"""

    /** Netflix plays a tunneled film while the oversize form of the display zoom is on. Both of its layers have the same name. */
    val NETFLIX_TUNNELED = """Display 0 HWC layers:
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 Layer name
           Z |  Window Type |  Comp Type |  Transform |   Disp Frame (LTRB) |          Source Crop (LTRB) |     Frame Rate (Explicit) (Seamlessness) [Focused]
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 SurfaceView[com.netflix.ninja/com.netflix.ninja.MainActivity](BLAST)#0
  rel      0 |            0 |   SIDEBAND |          0 | -661 -372 4501 2532 |    0.0    0.0   -1.0   -1.0 |                                              [*]
---------------------------------------------------------------------------------------------------------------------------------------------------------------
 SurfaceView[com.netflix.ninja/com.netflix.ninja.MainActivity](BLAST)#0
  rel      0 |            0 |     DEVICE |          0 | -661 -372 4501 2532 |    0.0    0.0 1920.0 1080.0 |                                              [*]
---------------------------------------------------------------------------------------------------------------------------------------------------------------

Planner is disabled
h/w composer state:
  h/w composer enabled
======MTK_DTV HAL Dump infomation Begin======
(...)
        2 HWC Layers
-----------------------------------------------------------------------------------------------------------------------------------
HWC Layer :33 (unknow)
        Visible Region                  Surface Damage
        [-661, -372, 4501, 2532]        [0, 0, 0, 0]
    Compostion Type : Sideband    Z = 0 Handle: 0xf424f8b0
     Source crop (l,t,r,b) = [0, 0, -1, -1]  Display frame (l,t,r,b) = [-661, -372, 4501, 2532]
    layer buffer's memory type is SYSTEM_HEAP
-----------------------------------------------------------------------------------------------------------------------------------
HWC Layer :32 (unknow)
        Visible Region                  Surface Damage
        [-661, -372, 4501, 2532]        [0, 0, 0, 0]
    Compostion Type : Device    Z = 1 Buffer handle/Fence = 0xf4055400/-1     Foramt = RGBA_8888     dataspace = 0     mPlaneAlpha = 1     Transform = None     Blend = Premultiplied
     Source crop (l,t,r,b) = [0, 0, 1920, 1080]  Display frame (l,t,r,b) = [-661, -372, 4501, 2532]
    layer buffer's memory type is IOMMU_MEMORY
-----------------------------------------------------------------------------------------------------------------------------------
HWC Layer :0 (Client Target)
        Visible Region                  Surface Damage
        [0, 0, 1920, 1080]              None
    Compostion Type : Client Target    Z = 0 Buffer handle/Fence = 0xf40557c0/-1     Foramt = RGBA_8888     dataspace = 0     mPlaneAlpha = 1     Transform = None     Blend = Premultiplied
     Source crop (l,t,r,b) = [0, 0, 1920, 1080]  Display frame (l,t,r,b) = [0, 0, 1920, 1080]
-----------------------------------------------------------------------------------------------------------------------------------
curTimingWidth = 3840, curTimingHeight = 2160
"""
}
