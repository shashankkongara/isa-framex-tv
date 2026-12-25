package com.isa.framextv.ui

import android.view.View
import com.isa.framextv.R
import com.isa.framextv.core.RememberScope
import com.isa.framextv.data.ProfileStore
import com.isa.framextv.service.ShapeMemory
import java.util.Locale

/**
 * Saved films: every zoom the app remembers, for whole apps first and then film by film. OK on one
 * offers to forget it; the first row forgets them all, after asking.
 *
 * The list is read on another thread each time the page comes into view, and the rows are only
 * made again when it differs from what is showing. A long list is put on screen a batch at a
 * time, so the remote never has to wait for it.
 */
internal class SavedPage(host: PageHost) : Page(host) {

    override val title: CharSequence get() = text(R.string.ui_nav_saved)

    /** One remembered choice and the visible name of its app. */
    private data class Item(val entry: ProfileStore.Entry, val app: String)

    private val store: ProfileStore = ProfileStore.get(host.activity)

    /** The list the rows stand for; null until the first one has been read. */
    private var shown: List<Item>? = null

    /** How many of [shown] have their row already. */
    private var built = 0

    private var loading = false

    /** Something may have changed while a read was under way: read once more when it is done. */
    private var loadAgain = false

    private val more = object : Runnable {
        override fun run() {
            safely("list more saved films") {
                if (!isShowing) return
                build(BATCH)
                if (built < (shown?.size ?: 0)) host.later(0L, this)
            }
        }
    }

    override fun onBuild() {
        rows.info(text(R.string.ui_saved_loading), mark = Mark.DOT)
    }

    override fun onShow() {
        // Carry on with a list that was cut short when the page went out of view.
        if (built < (shown?.size ?: 0)) host.later(0L, more)
        load()
    }

    override fun onHide() {
        host.cancel(more)
    }

    /** The first film, not "Forget all" above it: a stray OK should not start throwing things away. */
    override fun preferredFocus(): View? = (rows.rowAt(1) ?: rows.first())?.view

    private fun load() {
        if (loading) {
            loadAgain = true
            return
        }
        loading = true
        val saved = store
        val names = host.names
        host.background("read the saved films", { saved.entries().map { Item(it, names.resolve(it.pkg)) } }) { items ->
            loading = false
            if (loadAgain) {
                // What was read may already be out of date.
                loadAgain = false
                load()
            } else if (items == null) {
                if (shown == null) showFailure()
            } else if (items != shown) {
                rebuild(items)
            }
        }
    }

    private fun showFailure() {
        host.quietly {
            val hadFocus = rows.focusedIndex() >= 0
            rows.clear()
            val row = rows.info(text(R.string.ui_saved_failed), mark = Mark.CROSS)
            if (hadFocus && !row.view.requestFocus()) host.focusSections()
        }
    }

    private fun rebuild(items: List<Item>) {
        host.cancel(more)
        host.quietly {
            val focusedAt = rows.focusedIndex()
            rows.clear()
            shown = items
            built = 0
            if (items.isEmpty()) {
                rows.info(text(R.string.ui_saved_none), text(R.string.ui_saved_none_summary), Mark.DOT)
            } else {
                val count = host.activity.resources.getQuantityString(R.plurals.ui_saved_count, items.size, items.size)
                rows.action(text(R.string.ui_saved_forget_all), count) { askForgetAll() }
                // Far enough for the row that takes the focus back to exist.
                build(maxOf(BATCH, focusedAt))
            }
            if (focusedAt >= 0) {
                // The same place in the list: after forgetting a film that is the one after it.
                val target = rows.rowAt(minOf(focusedAt, rows.size - 1))
                if (target == null || !target.view.requestFocus()) host.focusSections()
            }
        }
        if (isShowing && built < items.size) host.later(0L, more)
    }

    /** Makes the rows for the next [count] entries of [shown]. */
    private fun build(count: Int) {
        val items = shown ?: return
        val end = minOf(items.size, built + count)
        while (built < end) {
            val item = items[built]
            if (built == 0 || items[built - 1].entry.scope != item.entry.scope) {
                val whole = item.entry.scope == RememberScope.APP
                rows.heading(text(if (whole) R.string.ui_saved_apps else R.string.ui_saved_films))
            }
            rows.action(titleOf(item), host.words.profile(item.entry.profile), item.app) { ask(item) }
            built++
        }
    }

    /** Films are stored in small letters; give the title its capital back. */
    private fun titleOf(item: Item): String =
        item.entry.title?.trim()?.takeIf { it.isNotEmpty() }
            ?.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }
            ?: text(R.string.ui_saved_whole_app)

    private fun ask(item: Item) {
        val entry = item.entry
        val what = if (entry.scope == RememberScope.APP) {
            text(R.string.ui_saved_what_app, item.app)
        } else {
            text(R.string.ui_saved_what_film, titleOf(item), item.app)
        }
        host.open(
            ConfirmPage(
                host,
                title = text(R.string.ui_saved_forget_title),
                what = what,
                detail = host.words.profile(entry.profile),
                yes = text(R.string.ui_saved_forget),
                no = text(R.string.ui_saved_keep),
                safeFirst = false,
            ) {
                store.forget(entry.scope, entry.pkg, entry.title)
                host.settingsChanged()
                text(R.string.ui_saved_forgotten)
            },
        )
    }

    private fun askForgetAll() {
        host.open(
            ConfirmPage(
                host,
                title = text(R.string.ui_saved_forget_all_title),
                what = text(R.string.ui_saved_forget_all_what),
                detail = text(R.string.ui_saved_forget_all_detail),
                yes = text(R.string.ui_saved_forget_all),
                no = text(R.string.ui_saved_keep_all),
                safeFirst = true,
            ) {
                store.clearAll()
                host.settings.forgetTexts(ShapeMemory.KEY)
                host.settingsChanged()
                text(R.string.ui_saved_all_forgotten)
            },
        )
    }

    private companion object {
        /** Rows made in one go: a few screens' worth, quick enough not to be felt. */
        const val BATCH = 30
    }
}
