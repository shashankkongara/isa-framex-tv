package com.isa.framextv.hud

import com.isa.framextv.R
import com.isa.framextv.core.PictureRect
import com.isa.framextv.core.RememberScope
import com.isa.framextv.core.ZoomChoice
import com.isa.framextv.core.ZoomPrefs
import com.isa.framextv.core.ZoomSpec
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/** The shape of a TV screen. */
internal const val FRAME = 16f / 9f

/** A 2.39:1 film with black bars above and below, as it sits on a TV screen. */
internal val SCOPE: PictureRect = PictureRect.forAspect(2.39f, FRAME)

/** A host state with ordinary values; each test changes what it is about. */
internal fun panelState(
    appName: String = "Netflix",
    title: String? = "A film",
    choice: ZoomChoice = ZoomChoice.Auto,
    prefs: ZoomPrefs = ZoomPrefs(),
    zoom: ZoomSpec = ZoomSpec.IDENTITY,
    detected: PictureRect? = null,
    frameAspect: Float = FRAME,
    remember: RememberScope = RememberScope.TITLE,
    canStretch: Boolean = true,
    engineName: String? = "Display",
    notice: String? = null,
) = PanelState(appName, title, choice, prefs, zoom, detected, frameAspect, remember, canStretch, engineName, notice)

/**
 * The words that ship in the app, read straight from its string resource files, and put together
 * the way Android does it. With these the label tests check the real text, placeholders included.
 */
internal object ShippedWords : Words {

    private val textByName: Map<String, String> = readStringResources()

    private val nameById: Map<Int, String> = R.string::class.java.fields.associate { it.getInt(null) to it.name }

    override fun say(word: Word, vararg args: Any): String = String.format(Locale.US, raw(word), *args)

    /** The words for [word] exactly as written in the resource file, placeholders and all. */
    fun raw(word: Word): String {
        val name = nameById[word.resId] ?: error("$word points at no string resource")
        return textByName[name] ?: error("string '$name' is in no strings file")
    }

    private fun readStringResources(): Map<String, String> {
        // Gradle runs unit tests from the module folder; an IDE may run them from the project folder.
        val folder = listOf("src/main/res/values", "app/src/main/res/values").map { File(it) }.firstOrNull { it.isDirectory }
            ?: error("cannot find the string resources from ${File("").absolutePath}")
        val out = HashMap<String, String>()
        for (file in folder.listFiles { f -> f.name.startsWith("strings") && f.name.endsWith(".xml") }.orEmpty()) {
            val strings = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("string")
            for (i in 0 until strings.length) {
                val node = strings.item(i)
                val name = node.attributes.getNamedItem("name").nodeValue
                out[name] = node.textContent.replace("\\'", "'").replace("\\\"", "\"").replace("\\n", "\n")
            }
        }
        return out
    }
}
