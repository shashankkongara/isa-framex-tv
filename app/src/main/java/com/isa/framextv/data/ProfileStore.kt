package com.isa.framextv.data

import android.content.Context
import android.content.SharedPreferences
import com.isa.framextv.core.Profile
import com.isa.framextv.core.RememberScope
import com.isa.framextv.core.Titles

/**
 * Remembers the zoom chosen for each film and each app.
 *
 * Kept in the app's private storage. Film titles are stored in the form [Titles.normalize] gives.
 */
class ProfileStore private constructor(context: Context) {

    /** A remembered profile and where it came from. */
    data class Found(val profile: Profile, val scope: RememberScope)

    /** One remembered entry, for the settings screen. */
    data class Entry(val scope: RememberScope, val pkg: String, val title: String?, val profile: Profile)

    private val prefs: SharedPreferences = context.getSharedPreferences("profiles", Context.MODE_PRIVATE)

    /** The profile for [title] in app [pkg]; if that film has none, the one for the whole app; else null. */
    fun find(pkg: String, title: String?): Found? {
        val t = Titles.normalize(title)
        if (t != null) {
            Profile.decode(prefs.getString(titleKey(pkg, t), null))?.let { return Found(it, RememberScope.TITLE) }
        }
        Profile.decode(prefs.getString(appKey(pkg), null))?.let { return Found(it, RememberScope.APP) }
        return null
    }

    /** Remembers [profile]. With [RememberScope.NONE], or with TITLE and no title, nothing is stored. */
    fun save(scope: RememberScope, pkg: String, title: String?, profile: Profile) {
        when (scope) {
            RememberScope.NONE -> return
            RememberScope.APP -> prefs.edit().putString(appKey(pkg), profile.encode()).apply()
            RememberScope.TITLE -> {
                val t = Titles.normalize(title) ?: return
                val editor = prefs.edit()
                editor.putString(titleKey(pkg, t), profile.encode())
                editor.putLong(stampKey(pkg, t), System.currentTimeMillis())
                editor.apply()
                trimTitles()
            }
        }
    }

    fun forget(scope: RememberScope, pkg: String, title: String?) {
        when (scope) {
            RememberScope.NONE -> return
            RememberScope.APP -> prefs.edit().remove(appKey(pkg)).apply()
            RememberScope.TITLE -> {
                val t = Titles.normalize(title) ?: return
                prefs.edit().remove(titleKey(pkg, t)).remove(stampKey(pkg, t)).apply()
            }
        }
    }

    /** The zoom method chosen for one app (an EngineId key), or null to follow the general setting. */
    fun engineFor(pkg: String): String? = prefs.getString(engineKey(pkg), null)

    fun setEngineFor(pkg: String, engine: String?) {
        prefs.edit().apply { if (engine == null) remove(engineKey(pkg)) else putString(engineKey(pkg), engine) }.apply()
    }

    /** Everything remembered, apps first, then films by name. */
    fun entries(): List<Entry> {
        val out = ArrayList<Entry>()
        for ((key, value) in prefs.all) {
            val text = value as? String ?: continue
            val profile = Profile.decode(text) ?: continue
            when {
                key.startsWith(APP_PREFIX) -> out.add(Entry(RememberScope.APP, key.removePrefix(APP_PREFIX), null, profile))
                key.startsWith(TITLE_PREFIX) -> {
                    val rest = key.removePrefix(TITLE_PREFIX)
                    val cut = rest.indexOf(SEPARATOR)
                    if (cut > 0) out.add(Entry(RememberScope.TITLE, rest.substring(0, cut), rest.substring(cut + 1), profile))
                }
            }
        }
        return out.sortedWith(compareBy({ it.scope != RememberScope.APP }, { it.pkg }, { it.title ?: "" }))
    }

    fun clearAll() {
        prefs.edit().clear().apply()
    }

    /** Drops the films that were saved longest ago once there are more than [MAX_TITLES]. */
    private fun trimTitles() {
        val stamps = prefs.all.filterKeys { it.startsWith(STAMP_PREFIX) }
        if (stamps.size <= MAX_TITLES) return
        val oldest = stamps.entries.sortedBy { (it.value as? Long) ?: 0L }.take(stamps.size - MAX_TITLES)
        val editor = prefs.edit()
        for (entry in oldest) {
            val rest = entry.key.removePrefix(STAMP_PREFIX)
            editor.remove(entry.key).remove(TITLE_PREFIX + rest)
        }
        editor.apply()
    }

    private fun appKey(pkg: String) = APP_PREFIX + pkg
    private fun titleKey(pkg: String, title: String) = TITLE_PREFIX + pkg + SEPARATOR + title
    private fun stampKey(pkg: String, title: String) = STAMP_PREFIX + pkg + SEPARATOR + title
    private fun engineKey(pkg: String) = ENGINE_PREFIX + pkg

    companion object {
        private const val APP_PREFIX = "a|"
        private const val TITLE_PREFIX = "t|"
        private const val STAMP_PREFIX = "s|"
        private const val ENGINE_PREFIX = "e|"
        private const val SEPARATOR = '|'
        private const val MAX_TITLES = 400

        @Volatile
        private var instance: ProfileStore? = null

        fun get(context: Context): ProfileStore =
            instance ?: synchronized(this) {
                instance ?: ProfileStore(context.applicationContext).also { instance = it }
            }
    }
}
