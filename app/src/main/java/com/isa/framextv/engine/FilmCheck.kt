package com.isa.framextv.engine

/**
 * Asks the helper again whether there is a video chip when it had found none as the link came up.
 *
 * Right after the projector starts, the maker's service may not be there yet, or be slow to answer.
 * The link can last for days, and without the chip a film that goes past Android's compositor
 * cannot be zoomed. Most devices have no such chip, so the questions get rarer and then stop.
 *
 * Main thread only.
 *
 * @param ask sends INFO to the helper and hands over its answer.
 * @param onFound gets the helper's new details once they name a chip.
 */
internal class FilmCheck(
    private val clock: Scheduler,
    private val ask: (onReply: (String?) -> Unit) -> Unit,
    private val onFound: (info: String) -> Unit,
) {
    private var asked = 0

    /** Goes up with every change of the link, so that an answer from before it is not listened to. */
    private var round = 0

    private val question = Runnable {
        val now = round
        asked++
        ask { reply ->
            if (now == round) {
                val info = HelperWire.details(reply)
                // Whoever is told links this check anew, which goes on asking if something is still missing.
                if (info != null && isNews(info)) onFound(info) else askLater()
            }
        }
    }

    /** The helper has named a chip on this link. */
    private var chipKnown = false

    /** The link came up and the helper said [info]. */
    fun linked(info: String?) {
        unlinked()
        chipKnown = HelperCommands.canZoomFilm(info)
        if (!isAll(info)) askLater()
    }

    /** The link is down: whoever comes next is asked anew. */
    fun unlinked() {
        round++
        asked = 0
        clock.cancel(question)
    }

    /** True for an answer that names a chip for the first time, or everything there is to find. */
    private fun isNews(info: String): Boolean = isAll(info) || (HelperCommands.canZoomFilm(info) && !chipKnown)

    /** The maker's service both enlarges a film and measures points of the picture. */
    private fun isAll(info: String?): Boolean = HelperCommands.canZoomFilm(info) && HelperCommands.canMeasure(info)

    private fun askLater() {
        if (asked < TIMES) clock.post(question, FIRST_MS shl asked)
    }

    companion object {
        /** The first wait. Each one after it is twice as long. */
        const val FIRST_MS = 5_000L

        /** This many questions, the last about ten minutes after the link came up. */
        const val TIMES = 7
    }
}
