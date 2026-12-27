package com.isa.framextv.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import com.isa.framextv.helper.OpenApps

/** Tells which app's icon is selected on the home screen, by the name the icon carries. */
internal class HomeIcons(private val service: AccessibilityService) {

    /** The selected app, or null when something else is selected. */
    fun selected(home: String): String? = try {
        val focus = service.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        val names = ArrayList<String>()
        if (focus != null && focus.packageName == home) read(focus, 0, names)
        if (names.isEmpty()) null else appNamed(names, apps(home)).also { if (it == null) Log.i(TAG, "selected is no app: $names") }
    } catch (e: RuntimeException) {
        Log.w(TAG, "cannot read the selected icon", e)
        null
    }

    private fun read(node: AccessibilityNodeInfo, depth: Int, into: MutableList<String>) {
        node.contentDescription?.toString()?.let(into::add)
        node.text?.toString()?.let(into::add)
        if (depth < 2) for (i in 0 until node.childCount.coerceAtMost(8)) node.getChild(i)?.let { read(it, depth + 1, into) }
    }

    /** Name and package of every app with an icon that may be closed. */
    private fun apps(home: String): List<Pair<String, String>> {
        val pm = service.packageManager
        return listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)
            .flatMap { pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(it), 0) }
            .map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
            .filter { it.second != home && OpenApps.mayClose(it.second) }
    }

    companion object {
        private const val TAG = "FrameX"

        /** The app one of [names] is the name of, alone or before a comma ("Netflix, app"). */
        fun appNamed(names: List<String>, apps: List<Pair<String, String>>): String? {
            val said = names.flatMap { listOf(it, it.substringBefore(',')) }.map { it.trim().lowercase() }
            return said.firstNotNullOfOrNull { name -> apps.firstOrNull { it.first.trim().lowercase() == name }?.second }
        }
    }
}
