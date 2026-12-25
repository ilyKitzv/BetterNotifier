package com.handheldnotify.phone

import kotlin.math.abs

/**
 * Draws a text as a QR code (ISO/IEC 18004): byte mode, medium error correction, versions
 * 1 to 20, which is room for 666 bytes. [dark] is indexed by row, then column.
 */
internal class QrCode private constructor(private val version: Int, data: ByteArray) {

    val size = version * 4 + 17
    val dark = Array(size) { BooleanArray(size) }
    private val reserved = Array(size) { BooleanArray(size) }

    init {
        drawPatterns()
        drawData(withErrorCorrection(data))
        val best = (0..7).minByOrNull { mask ->
            applyMask(mask)
            drawFormat(mask)
            penalty().also { applyMask(mask) } // applying a mask twice removes it
        }!!
        applyMask(best)
        drawFormat(best)
    }

    // -------------------------------------------------------------- patterns

    private fun set(row: Int, col: Int, value: Boolean) {
        dark[row][col] = value
        reserved[row][col] = true
    }

    private fun drawPatterns() {
        for (i in 0 until size) {
            set(6, i, i % 2 == 0)
            set(i, 6, i % 2 == 0)
        }
        for ((row, col) in listOf(3 to 3, 3 to size - 4, size - 4 to 3)) {
            for (dr in -4..4) for (dc in -4..4) {
                val r = row + dr
                val c = col + dc
                val ring = maxOf(abs(dr), abs(dc))
                if (r in 0 until size && c in 0 until size) set(r, c, ring != 2 && ring != 4)
            }
        }
        val centers = alignmentCenters()
        val last = centers.size - 1
        for (i in centers.indices) for (j in centers.indices) {
            // The three corners already hold finder patterns.
            if ((i == 0 && j == 0) || (i == 0 && j == last) || (i == last && j == 0)) continue
            for (dr in -2..2) for (dc in -2..2) {
                set(centers[i] + dr, centers[j] + dc, maxOf(abs(dr), abs(dc)) != 1)
            }
        }
        drawFormat(0) // reserves the area; the real value follows once a mask is chosen
        if (version >= 7) {
            var rest = version
            repeat(12) { rest = (rest shl 1) xor ((rest ushr 11) * 0x1F25) }
            val bits = (version shl 12) or rest
            for (i in 0 until 18) {
                val bit = (bits ushr i) and 1 == 1
                val a = size - 11 + i % 3
                set(a, i / 3, bit)
                set(i / 3, a, bit)
            }
        }
    }

    private fun alignmentCenters(): List<Int> {
        if (version == 1) return emptyList()
        val count = version / 7 + 2
        val step = (version * 8 + count * 3 + 5) / (count * 4 - 4) * 2
        return listOf(6) + (count - 2 downTo 0).map { size - 7 - it * step }
    }

    private fun drawFormat(mask: Int) {
        val data = mask // medium error correction is level 0
        var rest = data
        repeat(10) { rest = (rest shl 1) xor ((rest ushr 9) * 0x537) }
        val bits = ((data shl 10) or rest) xor 0x5412
        fun bit(i: Int) = (bits ushr i) and 1 == 1
        for (i in 0..5) set(i, 8, bit(i))
        set(7, 8, bit(6))
        set(8, 8, bit(7))
        set(8, 7, bit(8))
        for (i in 9..14) set(8, 14 - i, bit(i))
        for (i in 0..7) set(8, size - 1 - i, bit(i))
        for (i in 8..14) set(size - 15 + i, 8, bit(i))
        set(size - 8, 8, true)
    }

    // ------------------------------------------------------------------ data

    private fun drawData(bytes: ByteArray) {
        var index = 0
        var right = size - 1
        while (right >= 1) {
            if (right == 6) right = 5
            for (step in 0 until size) for (j in 0..1) {
                val col = right - j
                val upward = (right + 1) and 2 == 0
                val row = if (upward) size - 1 - step else step
                if (!reserved[row][col] && index < bytes.size * 8) {
                    dark[row][col] = (bytes[index ushr 3].toInt() ushr (7 - (index and 7))) and 1 == 1
                    index++
                }
            }
            right -= 2
        }
    }

    private fun withErrorCorrection(data: ByteArray): ByteArray {
        val blocks = BLOCKS[version]
        val extra = EXTRA[version]
        val total = rawBits(version) / 8
        val shortBlocks = blocks - total % blocks
        val shortSize = total / blocks - extra
        val generator = ReedSolomon.generator(extra)
        var at = 0
        val parts = List(blocks) { i ->
            val length = shortSize + if (i < shortBlocks) 0 else 1
            val part = data.copyOfRange(at, at + length)
            at += length
            part to ReedSolomon.remainder(part, generator)
        }
        val out = ArrayList<Byte>(total)
        for (i in 0..shortSize) parts.forEach { (part, _) -> if (i < part.size) out += part[i] }
        for (i in 0 until extra) parts.forEach { (_, check) -> out += check[i] }
        return out.toByteArray()
    }

    // ------------------------------------------------------------------ mask

    private fun applyMask(mask: Int) {
        for (r in 0 until size) for (c in 0 until size) {
            val flip = when (mask) {
                0 -> (r + c) % 2 == 0
                1 -> r % 2 == 0
                2 -> c % 3 == 0
                3 -> (r + c) % 3 == 0
                4 -> (r / 2 + c / 3) % 2 == 0
                5 -> r * c % 2 + r * c % 3 == 0
                6 -> (r * c % 2 + r * c % 3) % 2 == 0
                else -> ((r + c) % 2 + r * c % 3) % 2 == 0
            }
            if (flip && !reserved[r][c]) dark[r][c] = !dark[r][c]
        }
    }

    /** How hard the code would be to read: long runs, blocks, false finders, imbalance. */
    private fun penalty(): Int {
        var score = 0
        val finder = listOf(true, false, true, true, true, false, true)
        for (byRow in listOf(true, false)) for (a in 0 until size) {
            fun at(b: Int) = if (byRow) dark[a][b] else dark[b][a]
            var run = 1
            for (b in 1..size) {
                if (b < size && at(b) == at(b - 1)) {
                    run++
                } else {
                    if (run >= 5) score += run - 2
                    run = 1
                }
            }
            for (b in 0..size - 7) {
                if (finder.indices.any { at(b + it) != finder[it] }) continue
                fun light(from: Int) = (from until from + 4).all { it !in 0 until size || !at(it) }
                if (light(b - 4) || light(b + 7)) score += 40
            }
        }
        var count = 0
        for (r in 0 until size) for (c in 0 until size) {
            if (dark[r][c]) count++
            if (r + 1 < size && c + 1 < size) {
                val v = dark[r][c]
                if (dark[r + 1][c] == v && dark[r][c + 1] == v && dark[r + 1][c + 1] == v) score += 3
            }
        }
        return score + abs(count * 20 - size * size * 10) / (size * size) * 10
    }

    /** Arithmetic for the error correction bytes. */
    private object ReedSolomon {
        private fun multiply(x: Int, y: Int): Int {
            var z = 0
            for (i in 7 downTo 0) {
                z = (z shl 1) xor ((z ushr 7) * 0x11D)
                z = z xor (((y ushr i) and 1) * x)
            }
            return z
        }

        fun generator(degree: Int): IntArray {
            val result = IntArray(degree).also { it[degree - 1] = 1 }
            var root = 1
            repeat(degree) {
                for (j in result.indices) {
                    result[j] = multiply(result[j], root) xor (result.getOrNull(j + 1) ?: 0)
                }
                root = multiply(root, 2)
            }
            return result
        }

        fun remainder(data: ByteArray, generator: IntArray): ByteArray {
            val result = IntArray(generator.size)
            data.forEach { byte ->
                val factor = (byte.toInt() and 0xFF) xor result[0]
                result.copyInto(result, 0, 1)
                result[result.size - 1] = 0
                for (i in result.indices) result[i] = result[i] xor multiply(generator[i], factor)
            }
            return ByteArray(result.size) { result[it].toByte() }
        }
    }

    companion object {
        private const val MAX_VERSION = 20

        /** Error correction bytes per block, and number of blocks, by version (medium). */
        private val EXTRA = intArrayOf(
            0, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26, 30, 22, 22, 24, 24, 28, 28, 26, 26, 26
        )
        private val BLOCKS = intArrayOf(
            0, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5, 5, 8, 9, 9, 10, 10, 11, 13, 14, 16
        )

        /** Modules left for data and error correction once the fixed patterns are drawn. */
        private fun rawBits(version: Int): Int {
            var bits = (16 * version + 128) * version + 64
            if (version >= 2) {
                val count = version / 7 + 2
                bits -= (25 * count - 10) * count - 55
                if (version >= 7) bits -= 36
            }
            return bits
        }

        private fun dataSize(version: Int) = rawBits(version) / 8 - EXTRA[version] * BLOCKS[version]

        fun encode(text: String): QrCode {
            val bytes = text.toByteArray()
            fun lengthBits(version: Int) = if (version < 10) 8 else 16
            val version = (1..MAX_VERSION).firstOrNull {
                4 + lengthBits(it) + bytes.size * 8 <= dataSize(it) * 8
            } ?: throw IllegalArgumentException("text too long for a QR code")

            val out = ByteArray(dataSize(version))
            var at = 0
            fun put(value: Int, count: Int) {
                for (i in count - 1 downTo 0) {
                    if ((value ushr i) and 1 == 1) {
                        out[at ushr 3] = (out[at ushr 3].toInt() or (0x80 ushr (at and 7))).toByte()
                    }
                    at++
                }
            }
            put(4, 4)
            put(bytes.size, lengthBits(version))
            bytes.forEach { put(it.toInt() and 0xFF, 8) }
            // Terminator and padding to a whole byte (the array is already zero), then filler.
            val used = (minOf(at + 4, out.size * 8) + 7) / 8
            for (i in used until out.size) out[i] = if ((i - used) % 2 == 0) 0xEC.toByte() else 0x11
            return QrCode(version, out)
        }
    }
}
