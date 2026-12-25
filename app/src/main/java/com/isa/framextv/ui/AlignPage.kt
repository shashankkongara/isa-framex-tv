package com.isa.framextv.ui

import com.isa.framextv.R
import com.isa.framextv.engine.HelperClient
import com.isa.framextv.service.FrameXStatus

/** Align picture: says what it does and opens the alignment screen. */
internal class AlignPage(host: PageHost) : Page(host) {

    override val title: CharSequence get() = text(R.string.ui_nav_align)

    override fun onBuild() {
        rows.action(text(R.string.align_page_open), text(R.string.align_page_open_summary)) { open() }
        rows.info(text(R.string.align_page_what), text(R.string.align_page_what_summary))
        rows.info(text(R.string.align_page_tip), text(R.string.align_page_tip_summary))
    }

    private fun open() {
        val handle = FrameXStatus.handle
        when {
            handle == null -> host.say(text(R.string.align_page_needs_service))
            !HelperClient.get(host.activity).isConnected -> host.say(text(R.string.align_page_needs_helper))
            else -> {
                host.say(null)
                handle.align()
            }
        }
    }
}
