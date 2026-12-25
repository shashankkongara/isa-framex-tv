package com.isa.framextv.sense

/**
 * Gives each layer of a table something by which it can be told from every other layer there ever
 * was, so that the same film in a sharper picture can be told from the next film.
 *
 * From Android 13 on that is its name: the number behind "#" is counted up for the whole system.
 * Before that a new layer is given the lowest number that is free, so the next film's layer is
 * mostly called just like the last one's ("...#0"). But MediaTek's composer, which prints its own
 * list further down in the same dump, does count its layers up:
 *
 *   HWC Layer :40 (unknow)
 *           Visible Region                  Surface Damage
 *           [0, 0, 3840, 2160]        [0, 0, 0, 0]
 *       Compostion Type : Device    Z = 0 Buffer handle/Fence = 0xf4056f80/-1 ...
 *        Source crop (l,t,r,b) = [0, 0, 1920, 1080]  Display frame (l,t,r,b) = [0, 0, 3840, 2160]
 *
 * That number stays when a stream changes its size, for tunneled video too. (The "Handle" of a
 * tunneled layer does not stay, so it is of no use.)
 */
internal object LayerIdentity {

    private const val START = "HWC Layer :"
    private val NUMBER = Regex("""^HWC Layer :(\d+)\b""")
    private val TYPE = Regex("""Type : (\w+)( Target)?\s+Z = (\d+)""")
    private val FRAME = Regex("""Display frame \(l,t,r,b\) = \[(-?\d+), (-?\d+), (-?\d+), (-?\d+)]""")

    /** One layer in the composer's own list. */
    private class Entry(val number: String) {
        var composition: String? = null
        var depth = 0
        var frame: List<Int>? = null
    }

    /**
     * [table] with an identity for each layer, taken from the [dump] it was read from. Where there
     * is any doubt which is which, the layers stay without one.
     */
    fun fill(table: LayerTable, dump: String, namesAreUnique: Boolean): LayerTable {
        if (namesAreUnique) return table.copy(layers = table.layers.map { it.copy(identity = it.name) })
        // Both lists hold the same layers in the same order, or they are not of the same moment.
        val entries = read(dump)
        if (entries.size != table.layers.size) return table
        val match = table.layers.zip(entries).all { (layer, entry) ->
            entry.composition == layer.composition &&
                entry.frame == listOf(layer.left, layer.top, layer.right, layer.bottom)
        }
        if (!match) return table
        return table.copy(layers = table.layers.zip(entries) { layer, entry -> layer.copy(identity = "hwc ${entry.number}") })
    }

    /** The composer's own list, lowest layer first, without the picture that everything else is drawn into. */
    private fun read(dump: String): List<Entry> {
        val from = dump.indexOf(START)
        if (from < 0) return emptyList()
        val entries = ArrayList<Entry>()
        for (line in dump.substring(from).lineSequence()) {
            val number = NUMBER.find(line)
            if (number != null) {
                entries.add(Entry(number.groupValues[1]))
                continue
            }
            // A list that is written in another way than expected names nobody, but does no harm.
            val entry = entries.lastOrNull() ?: continue
            // What comes after the last layer's frame has nothing to do with it.
            if (entry.frame != null) continue
            TYPE.find(line)?.let {
                entry.composition = if (it.groupValues[2].isEmpty()) LayerTableParser.compositionName(it.groupValues[1]) else null
                entry.depth = it.groupValues[3].toIntOrNull() ?: 0
            }
            FRAME.find(line)?.let { entry.frame = it.groupValues.drop(1).mapNotNull(String::toIntOrNull) }
        }
        return entries.filter { it.composition != null }.sortedBy { it.depth }
    }
}
