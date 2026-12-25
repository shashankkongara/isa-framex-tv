package com.isa.framextv.core.align

/**
 * A small QR code for a short web address: always version 3 (29 by 29 squares), error correction level L.
 * [dark] says for each square, row by row, whether it is dark.
 */
class QrCode private constructor(val size: Int, private val squares: BooleanArray) {

    fun dark(x: Int, y: Int): Boolean = squares[y * size + x]

    companion object {
        private const val SIZE = 29
        private const val DATA = 55
        private const val CHECK = 15

        /** The longest text that fits, in bytes. */
        const val MAX_BYTES = 53

        /** The code for [text], or null when it is too long. */
        fun of(text: String): QrCode? {
            val bytes = text.toByteArray(Charsets.UTF_8)
            if (bytes.size > MAX_BYTES) return null
            val words = codewords(bytes)
            return (0..7).map { draw(words, it) }.minByOrNull { penalty(it) }?.let { QrCode(SIZE, it) }
        }

        private fun codewords(bytes: ByteArray): IntArray {
            val bits = ArrayList<Boolean>()
            fun put(value: Int, count: Int) { for (i in count - 1 downTo 0) bits.add(value shr i and 1 == 1) }
            put(4, 4)
            put(bytes.size, 8)
            for (b in bytes) put(b.toInt() and 255, 8)
            put(0, minOf(4, DATA * 8 - bits.size))
            while (bits.size % 8 != 0) bits.add(false)
            val data = IntArray(DATA)
            for (i in data.indices) {
                data[i] = if (i * 8 < bits.size) (0..7).fold(0) { v, k -> v * 2 + if (bits[i * 8 + k]) 1 else 0 }
                else if ((i - bits.size / 8) % 2 == 0) 0xEC else 0x11
            }
            return data + check(data)
        }

        private fun times(a: Int, b: Int): Int {
            var r = 0
            for (i in 7 downTo 0) {
                r = r shl 1 xor (r ushr 7) * 0x11D
                r = r xor (b ushr i and 1) * a
            }
            return r
        }

        /** The error correction words (Reed-Solomon). */
        private fun check(data: IntArray): IntArray {
            val divisor = IntArray(CHECK).also { it[CHECK - 1] = 1 }
            var root = 1
            repeat(CHECK) {
                for (j in 0 until CHECK) {
                    divisor[j] = times(divisor[j], root)
                    if (j + 1 < CHECK) divisor[j] = divisor[j] xor divisor[j + 1]
                }
                root = times(root, 2)
            }
            val rest = IntArray(CHECK)
            for (b in data) {
                val f = b xor rest[0]
                for (j in 0 until CHECK) rest[j] = (if (j + 1 < CHECK) rest[j + 1] else 0) xor times(divisor[j], f)
            }
            return rest
        }

        private fun draw(words: IntArray, mask: Int): BooleanArray {
            val on = BooleanArray(SIZE * SIZE)
            val fixed = BooleanArray(SIZE * SIZE)
            fun set(x: Int, y: Int, dark: Boolean) {
                if (x in 0 until SIZE && y in 0 until SIZE) { on[y * SIZE + x] = dark; fixed[y * SIZE + x] = true }
            }
            for (i in 0 until SIZE) { set(6, i, i % 2 == 0); set(i, 6, i % 2 == 0) }
            for ((cx, cy) in listOf(3 to 3, SIZE - 4 to 3, 3 to SIZE - 4)) for (dx in -4..4) for (dy in -4..4) {
                val ring = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                set(cx + dx, cy + dy, ring != 2 && ring != 4)
            }
            for (dx in -2..2) for (dy in -2..2) set(22 + dx, 22 + dy, maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) != 1)
            // Level L and the mask, with their own error correction.
            val info = 1 shl 3 or mask
            var rest = info
            repeat(10) { rest = rest shl 1 xor (rest ushr 9) * 0x537 }
            val format = (info shl 10 or rest) xor 0x5412
            fun bit(i: Int) = format ushr i and 1 == 1
            for (i in 0..5) set(8, i, bit(i))
            set(8, 7, bit(6)); set(8, 8, bit(7)); set(7, 8, bit(8))
            for (i in 9..14) set(14 - i, 8, bit(i))
            for (i in 0..7) set(SIZE - 1 - i, 8, bit(i))
            for (i in 8..14) set(8, SIZE - 15 + i, bit(i))
            set(8, SIZE - 8, true)
            // The words run up and down in pairs of columns, from the right.
            var n = 0
            var right = SIZE - 1
            while (right >= 1) {
                if (right == 6) right = 5
                for (v in 0 until SIZE) for (j in 0..1) {
                    val x = right - j
                    val y = if ((right + 1) and 2 == 0) SIZE - 1 - v else v
                    if (fixed[y * SIZE + x]) continue
                    val dark = n < words.size * 8 && words[n / 8] ushr (7 - n % 8) and 1 == 1
                    n++
                    on[y * SIZE + x] = dark xor when (mask) {
                        0 -> (x + y) % 2 == 0
                        1 -> y % 2 == 0
                        2 -> x % 3 == 0
                        3 -> (x + y) % 3 == 0
                        4 -> (x / 3 + y / 2) % 2 == 0
                        5 -> x * y % 2 + x * y % 3 == 0
                        6 -> (x * y % 2 + x * y % 3) % 2 == 0
                        else -> ((x + y) % 2 + x * y % 3) % 2 == 0
                    }
                }
                right -= 2
            }
            return on
        }

        /** How hard a code is to read: long runs and blocks of one colour cost points. */
        private fun penalty(on: BooleanArray): Int {
            var cost = 0
            for (turn in 0..1) for (a in 0 until SIZE) {
                var run = 0
                for (b in 0 until SIZE) {
                    val here = if (turn == 0) on[a * SIZE + b] else on[b * SIZE + a]
                    val before = b > 0 && here == if (turn == 0) on[a * SIZE + b - 1] else on[(b - 1) * SIZE + a]
                    run = if (before) run + 1 else 1
                    if (run == 5) cost += 3 else if (run > 5) cost++
                }
            }
            for (y in 0 until SIZE - 1) for (x in 0 until SIZE - 1) {
                val i = y * SIZE + x
                if (on[i] == on[i + 1] && on[i] == on[i + SIZE] && on[i] == on[i + SIZE + 1]) cost += 3
            }
            return cost
        }
    }
}
