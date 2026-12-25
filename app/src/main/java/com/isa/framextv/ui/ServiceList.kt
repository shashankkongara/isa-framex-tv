package com.isa.framextv.ui

/**
 * Android keeps the accessibility services that are switched on as one line of text: their
 * component names joined by colons. These functions read and change that line.
 *
 * A name may be written in full ("pkg/pkg.Class") or short ("pkg/.Class"). Both mean the same
 * service, so names are compared in the full form. Other apps' names are never rewritten.
 *
 * Pure text handling, no Android.
 */
internal object ServiceList {

    private const val SEPARATOR = ":"

    /** The names in [list], in order, without empty pieces. */
    fun names(list: String?): List<String> =
        list?.split(SEPARATOR)?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()

    /** True when [component] is in [list], in either spelling. */
    fun contains(list: String?, component: String): Boolean {
        val wanted = full(component)
        return names(list).any { full(it) == wanted }
    }

    /**
     * [list] with [component] added at the end. When it is already there, in either spelling, the
     * list is returned exactly as it came, so nothing is ever listed twice.
     */
    fun with(list: String?, component: String): String {
        if (contains(list, component)) return list.orEmpty()
        return (names(list) + component.trim()).joinToString(SEPARATOR)
    }

    /** [list] without [component], in either spelling. Everything else stays, in the same order. */
    fun without(list: String?, component: String): String {
        val unwanted = full(component)
        return names(list).filter { full(it) != unwanted }.joinToString(SEPARATOR)
    }

    /** "pkg/.Class" written out as "pkg/pkg.Class". Anything else comes back as it is. */
    fun full(name: String): String {
        val trimmed = name.trim()
        val slash = trimmed.indexOf('/')
        if (slash <= 0 || slash == trimmed.length - 1) return trimmed
        val pkg = trimmed.substring(0, slash)
        val cls = trimmed.substring(slash + 1)
        return if (cls.startsWith(".")) "$pkg/$pkg$cls" else trimmed
    }
}
