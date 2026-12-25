package com.isa.framextv.sense

import com.isa.framextv.core.PictureRect
import java.util.Locale

/*
 * The pure logic behind LayerProbe: reading the "HWC layers" table that the system compositor
 * prints, choosing an app's video layer in it, and putting it into words. No Android classes, so
 * all of it can be tested with captured text.
 *
 * The table, as Android 12 and later print it (11 uses "- - -" between layers and has no
 * "(Seamlessness)"; 10 has no "Window Type" column; 8 and 9 have neither that nor "Transform"):
 *
 *   Display 4619827259835644672 HWC layers (top to bottom):
 *   ------------------------------------------------------------ ...
 *    Layer name
 *              Z |  Window Type |  Comp Type |  Transform |   Disp Frame (LTRB) |          Source Crop (LTRB) | ...
 *   ------------------------------------------------------------ ...
 *    de354f3 SurfaceView[com.isa.framextv[...]v.ui.TestPatternActivity](BLAST)#296
 *              8 |            0 |     DEVICE |          0 |    0    0 1920 1080 |    0.0    0.0 1920.0 1080.0 | ...
 *   ------------------------------------------------------------ ...
 *
 * Names longer than 77 characters are printed as their first 36, "[...]" and their last 36.
 */

/** One layer of the compositor's table. */
internal data class TableLayer(
    /** The name as printed, so a long one has "[...]" in place of its middle. */
    val name: String,
    /** How it reaches the panel, in capitals: "DEVICE", "CLIENT", "SIDEBAND", ... Empty when not printed. */
    val composition: String,
    /** Where it sits on the display, in the table's own pixels. */
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    /** Size of the part of the buffer being shown, in buffer pixels. 0 when not printed. */
    val sourceWidth: Float,
    val sourceHeight: Float,
    /** What tells this layer from every other one before and after it, or null when nothing does. See [LayerIdentity]. */
    val identity: String? = null,
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val hasArea: Boolean get() = right > left && bottom > top
}

/**
 * The layers the compositor puts on one display, lowest in the stack first.
 * [active] is what the table's title says about its display, or null when it says nothing.
 */
internal data class LayerTable(val active: Boolean?, val layers: List<TableLayer>)

/** Reads the layer tables out of the compositor's dump. */
internal object LayerTableParser {

    private const val TITLE_START = "Display"
    private const val TITLE_MARK = "HWC layers"

    /** A data row starts with the layer's depth: a number, or "rel" and a number. */
    private val ROW_START = Regex("""^\s*(rel\s+)?(-?\d+)\s*\|""")
    private val WORD = Regex("""[A-Za-z][A-Za-z_]*""")
    private val SPACES = Regex("""\s+""")
    private val CAMEL_HUMP = Regex("""([a-z0-9])([A-Z])""")

    /**
     * The table to use: the active display's when the dump says which that is, else the first one
     * that has layers. Null when the dump holds no table at all.
     */
    fun read(dump: String): LayerTable? {
        val tables = parse(dump)
        return tables.firstOrNull { it.active == true && it.layers.isNotEmpty() }
            ?: tables.firstOrNull { it.layers.isNotEmpty() }
            ?: tables.firstOrNull()
    }

    /** Every table in [dump], one per display, in the order printed. */
    fun parse(dump: String): List<LayerTable> {
        val tables = ArrayList<LayerTable>()
        var draft: Draft? = null
        for (raw in dump.lineSequence()) {
            val line = raw.trimEnd()
            if (draft != null && draft.endsBefore(line)) {
                tables.add(draft.build())
                draft = null
            }
            if (draft == null) {
                if (isTitle(line)) draft = Draft(line)
            } else {
                draft.take(line)
            }
        }
        draft?.let { tables.add(it.build()) }
        return tables
    }

    /**
     * "Device" and "SolidColor" (Android 10 and older) become "DEVICE" and "SOLID_COLOR", as newer
     * versions print them.
     */
    fun compositionName(printed: String): String {
        val spaced = if (printed.any { it.isLowerCase() }) printed.replace(CAMEL_HUMP, "$1_$2") else printed
        return spaced.uppercase(Locale.ROOT)
    }

    private fun isTitle(line: String): Boolean =
        line.trimStart().startsWith(TITLE_START) && line.contains(TITLE_MARK)

    private fun isRule(line: String): Boolean {
        val trimmed = line.trim()
        return trimmed.length >= 3 && trimmed.all { it == '-' || it == ' ' }
    }

    private fun fourInts(cell: String): IntArray? {
        val parts = cell.split(SPACES)
        if (parts.size != 4) return null
        val numbers = IntArray(4)
        for (i in 0 until 4) numbers[i] = parts[i].toIntOrNull() ?: return null
        return numbers
    }

    private fun fourFloats(cell: String?): FloatArray? {
        val parts = cell?.split(SPACES) ?: return null
        if (parts.size != 4) return null
        val numbers = FloatArray(4)
        for (i in 0 until 4) numbers[i] = parts[i].toFloatOrNull()?.takeIf { it.isFinite() } ?: return null
        return numbers
    }

    /** Where the columns this app reads are, taken from the table's own header row. */
    private class Columns(header: String) {
        private val names = header.split('|').map { it.trim().lowercase(Locale.ROOT) }
        val composition = names.indexOfFirst { it.startsWith("comp") }
        val frame = names.indexOfFirst { it.startsWith("disp frame") }
        val crop = names.indexOfFirst { it.startsWith("source crop") }
        val hasWindowType = names.any { it.startsWith("window type") }
    }

    private class Row(val layer: TableLayer, val relative: Boolean, val depth: Long?)

    /** One table while it is being read. */
    private class Draft(private val title: String) {
        private var columns: Columns? = null
        private var pendingName: String? = null
        private val rows = ArrayList<Row>()

        /** True when [line] is no longer part of this table. */
        fun endsBefore(line: String): Boolean {
            if (line.isBlank() || isTitle(line)) return true
            // Everything inside the table is indented or a rule of dashes.
            return !line[0].isWhitespace() && !isRule(line)
        }

        fun take(line: String) {
            if (isRule(line)) return
            val row = parseRow(line)
            when {
                row != null -> {
                    val name = pendingName
                    pendingName = null
                    if (name != null) rows.add(Row(row.layer.copy(name = name), row.relative, row.depth))
                }
                columns == null && rows.isEmpty() && line.contains('|') -> columns = Columns(line)
                else -> pendingName = line.trim()
            }
        }

        fun build(): LayerTable {
            val layers = rows.map { it.layer }
            val active = when {
                title.contains("(active)") -> true
                title.contains("(inactive)") -> false
                else -> null
            }
            return LayerTable(active, if (topFirst()) layers.reversed() else layers)
        }

        /**
         * Android up to 13 lists layers from the bottom of the stack up. Later versions say
         * "(top to bottom)" when they list from the top. Should a version do so without saying,
         * its depth column gives it away: there it counts the whole stack, and counts down.
         */
        private fun topFirst(): Boolean {
            if (title.contains("top to bottom", ignoreCase = true)) return true
            if (title.contains("bottom to top", ignoreCase = true)) return false
            // Only tables with a window-type column number the whole stack; older ones number
            // each layer among its neighbours, which says nothing about the order of rows.
            if (columns?.hasWindowType != true || rows.size < 2) return false
            var above: Long? = null
            for (row in rows) {
                val depth = row.depth
                if (row.relative || depth == null) return false
                if (above != null && depth >= above) return false
                above = depth
            }
            return true
        }

        /** The numbers of one layer, or null when [line] is not a data row. The name comes from the line before. */
        private fun parseRow(line: String): Row? {
            val start = ROW_START.find(line) ?: return null
            val cells = line.split('|').map { it.trim() }
            val layout = columns

            // The header says where the frame is. If a row has more cells than the header (a cell
            // with a "|" of its own), look for the first cell that holds four whole numbers.
            var frame: IntArray? = null
            var frameAt = layout?.frame ?: -1
            if (frameAt in cells.indices) frame = fourInts(cells[frameAt])
            if (frame == null) {
                frameAt = (1 until cells.size).firstOrNull { fourInts(cells[it]) != null } ?: return null
                frame = fourInts(cells[frameAt]) ?: return null
            }

            val cropAt = layout?.crop?.takeIf { it > frameAt && it in cells.indices } ?: (frameAt + 1)
            val crop = fourFloats(cells.getOrNull(cropAt))

            val before = 1 until frameAt
            val compositionAt = layout?.composition?.takeIf { it in before && WORD.matches(cells[it]) }
                ?: before.firstOrNull { WORD.matches(cells[it]) }
            val composition = compositionAt?.let { compositionName(cells[it]) } ?: ""

            val layer = TableLayer(
                name = "",
                composition = composition,
                left = frame[0], top = frame[1], right = frame[2], bottom = frame[3],
                sourceWidth = crop?.let { (it[2] - it[0]).coerceAtLeast(0f) } ?: 0f,
                sourceHeight = crop?.let { (it[3] - it[1]).coerceAtLeast(0f) } ?: 0f,
            )
            return Row(layer, relative = start.groups[1] != null, depth = start.groupValues[2].toLongOrNull())
        }
    }
}

/** Chooses an app's video layer among the layers of a table. */
internal object VideoLayerPicker {

    private const val CUT = "[...]"
    private const val SIDEBAND = "SIDEBAND"

    /** A cut-off package name must show at least this much to count. Shorter ones always fit whole. */
    private const val MIN_CUT_PREFIX = 8

    /**
     * The video layer of app [pkg]: one of its SurfaceView layers that has a size. A tunneled one
     * (SIDEBAND) wins, because that is certainly video; otherwise the lowest in the stack, because
     * players put the video under their menus and subtitles. Null when the app has none.
     */
    fun pick(table: LayerTable, pkg: String): TableLayer? {
        val mine = table.layers.filter { it.hasArea && isVideoSurface(it.name) && belongsTo(it.name, pkg) }
        return mine.firstOrNull { it.composition == SIDEBAND } ?: mine.firstOrNull()
    }

    /**
     * True for the layer a SurfaceView draws into: "SurfaceView - <window>#0" up to Android 11,
     * "SurfaceView[<window>](BLAST)#0" after. The black layer Android puts behind each one
     * ("Background for ...") is not it.
     */
    fun isVideoSurface(name: String): Boolean = name.contains("SurfaceView") && !name.contains("Background for")

    /**
     * True when layer [name] belongs to app [pkg]. Layers carry their window's name, which starts
     * with the package ("com.app/com.app.PlayerActivity").
     *
     * In a shortened name the package is often cut off where the gap begins. Then it is enough
     * that the name's first part ends with the beginning of the package: the rest cannot be seen.
     */
    fun belongsTo(name: String, pkg: String): Boolean {
        if (pkg.isEmpty()) return false
        var at = name.indexOf(pkg)
        while (at >= 0) {
            if (isBreak(name, at - 1) && isBreak(name, at + pkg.length)) return true
            at = name.indexOf(pkg, at + 1)
        }
        val cut = name.indexOf(CUT)
        if (cut < 0) return false
        val head = name.substring(0, cut)
        for (shown in minOf(pkg.length - 1, head.length) downTo MIN_CUT_PREFIX) {
            if (head.endsWith(pkg.substring(0, shown)) && isBreak(head, head.length - shown - 1)) return true
        }
        return false
    }

    /**
     * True when no package name runs on at [index]: "com.app" must not be found inside
     * "com.app.other" or "x.com.app".
     */
    private fun isBreak(text: String, index: Int): Boolean {
        if (index < 0 || index >= text.length) return true
        val c = text[index]
        return !(c.isLetterOrDigit() || c == '_' || c == '.')
    }
}

/** Which of the display's two sizes the table's numbers are in. */
internal enum class TableSpace {
    /** The panel's own pixels (the display mode), for example 3840 x 2160. */
    PANEL,

    /** The size apps draw at, for example 1920 x 1080. */
    SCREEN,
}

/** Turns the table's pixels into fractions of the display. */
internal object LayerMath {

    /** Where [layer] sits, as fractions of a display of [size]. Not held to 0..1: a zoomed layer reaches outside. */
    fun frame(layer: TableLayer, size: PixelSize): PictureRect = PictureRect(
        layer.left / size.width.toFloat(),
        layer.top / size.height.toFloat(),
        layer.right / size.width.toFloat(),
        layer.bottom / size.height.toFloat(),
    )

    /**
     * Which size the table is drawn in, when the table itself shows it: a layer that fills the
     * display exactly gives it away. Null when no layer does (during a zoom, for instance); the
     * caller then goes by what it saw before.
     *
     * [panel] is the display mode's size and [screen] the size apps draw at, both in the panel's
     * own orientation.
     */
    fun spaceOf(table: LayerTable, panel: PixelSize, screen: PixelSize): TableSpace? {
        if (panel == screen) return TableSpace.PANEL
        val panelIsLarger = panel.width.toLong() * panel.height >= screen.width.toLong() * screen.height
        val large = if (panelIsLarger) panel else screen
        val small = if (panelIsLarger) screen else panel
        val layers = table.layers.filter { it.hasArea }
        if (layers.any { fills(it, large) }) return if (panelIsLarger) TableSpace.PANEL else TableSpace.SCREEN
        val allInsideSmall = layers.all { it.right <= small.width && it.bottom <= small.height }
        if (allInsideSmall && layers.any { fills(it, small) }) {
            return if (panelIsLarger) TableSpace.SCREEN else TableSpace.PANEL
        }
        return null
    }

    private fun fills(layer: TableLayer, size: PixelSize): Boolean =
        layer.left == 0 && layer.top == 0 && layer.right == size.width && layer.bottom == size.height
}

/** Puts layers into words, for the status screen and for finding faults. */
internal object LayerText {

    private const val MAX_LINES = 10
    private const val GAP = '\u2026'

    private val SERIAL = Regex("""#\d+$""")

    /** The hex number Android puts before a window's name ("de354f3 SurfaceView[...", "df6a497 com.app/..."). */
    private val WINDOW_HASH = Regex("""\b[0-9a-f]{5,8} (?=SurfaceView\b|\w+\.[\w.$GAP/]+)""")

    /** A package, class or "package/class" name, possibly with a gap in it. */
    private val PATH = Regex("""[\w$GAP/.]*[$GAP/.][\w$GAP/.]*""")
    private val SPACES = Regex("""\s+""")

    /**
     * One line per layer of app [pkg], top of the stack first: short name, how it is composed,
     * size and place on the display, and the size of the picture it shows. The layer [pick]ed as
     * the video is marked. Empty when the app has no layers in the table.
     */
    fun describe(table: LayerTable, pkg: String): String {
        val mine = table.layers.filter { VideoLayerPicker.belongsTo(it.name, pkg) }.reversed()
        if (mine.isEmpty()) return ""
        val video = VideoLayerPicker.pick(table, pkg)
        val lines = mine.take(MAX_LINES).map { line(it, it === video) }.toMutableList()
        if (mine.size > MAX_LINES) lines.add("and ${mine.size - MAX_LINES} more")
        return lines.joinToString("\n")
    }

    /**
     * A layer's name without what only the system needs: "SurfaceView MainActivity" for
     * "de354f3 SurfaceView[com.app/com.app.MainActivity](BLAST)#296".
     */
    fun shortName(name: String): String {
        var text = name.trim().replace(SERIAL, "").replace("(BLAST)", "").replace("[...]", GAP.toString())
        text = text.replace(WINDOW_HASH, "")
        text = PATH.replace(text) { lastPart(it.value) }
        text = text.replace('[', ' ').replace("]", "").replace(" - ", " ")
        return text.replace(SPACES, " ").trim()
    }

    private fun line(layer: TableLayer, isVideo: Boolean): String {
        val text = StringBuilder(shortName(layer.name))
        text.append(": ").append(layer.composition.ifEmpty { "?" })
        text.append(", ").append(layer.width).append(" x ").append(layer.height)
        text.append(" at ").append(layer.left).append(',').append(layer.top)
        if (layer.sourceWidth > 0f && layer.sourceHeight > 0f) {
            text.append(", source ").append(number(layer.sourceWidth)).append(" x ").append(number(layer.sourceHeight))
        }
        if (isVideo) text.append(" (video)")
        return text.toString()
    }

    /** The class name at the end of "com.app/com.app.ui.PlayerActivity". What a gap cut short keeps its gap mark. */
    private fun lastPart(path: String): String {
        val gapAt = path.lastIndexOf(GAP)
        val dotAt = path.lastIndexOfAny(charArrayOf('.', '/'))
        val part = if (dotAt > gapAt) path.substring(dotAt + 1) else path.substring(gapAt)
        return part.ifEmpty { path }
    }

    /** A whole number without its ".0"; anything else with one decimal. */
    private fun number(value: Float): String {
        val isWhole = value == Math.rint(value.toDouble()).toFloat()
        return if (isWhole) value.toInt().toString() else String.format(Locale.US, "%.1f", value)
    }
}
