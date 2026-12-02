package com.turfraiders.game

/**
 * A tiny QR code encoder (byte mode, error correction level M, versions 1–10) so the host can
 * show a code a friend's camera app can scan. Follows the QR spec (ISO 18004) closely; the
 * structure mirrors Project Nayuki's well-known reference implementation.
 */
object Qr {
    private val ECC_PER_BLOCK = intArrayOf(-1, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26) // level M
    private val NUM_BLOCKS = intArrayOf(-1, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5)             // level M

    /** Returns the module grid (true = dark) for [text], or null if it's too long. [forceMask] for tests. */
    fun encode(text: String, forceMask: Int = -1): Array<BooleanArray>? {
        val data = text.toByteArray(Charsets.UTF_8)
        var ver = 1
        while (ver <= 10 && 4 + 8 * (if (ver < 10) 1 else 2) + data.size * 8 > dataCodewords(ver) * 8) ver++
        if (ver > 10) return null
        // --- data bits: byte mode, count, bytes, terminator, padding
        val bits = BitBuf()
        bits.append(4, 4)
        bits.append(data.size, if (ver < 10) 8 else 16)
        for (b in data) bits.append(b.toInt() and 0xFF, 8)
        val cap = dataCodewords(ver) * 8
        bits.append(0, minOf(4, cap - bits.size))
        bits.append(0, (8 - bits.size % 8) % 8)
        var pad = 0xEC
        while (bits.size < cap) { bits.append(pad, 8); pad = pad xor 0xEC xor 0x11 }
        val dataBytes = ByteArray(bits.size / 8) { i -> var v = 0; for (k in 0 until 8) v = (v shl 1) or bits[i * 8 + k]; v.toByte() }
        val all = addEcc(dataBytes, ver)
        val size = ver * 4 + 17
        val m = Array(size) { BooleanArray(size) }
        val fn = Array(size) { BooleanArray(size) }
        drawFunctions(m, fn, ver)
        drawCodewords(m, fn, all)
        var mask = forceMask
        if (mask < 0) {
            var best = Int.MAX_VALUE
            for (k in 0 until 8) {
                applyMask(m, fn, k); drawFormat(m, fn, k)
                val p = penalty(m)
                if (p < best) { best = p; mask = k }
                applyMask(m, fn, k) // undo (xor)
            }
        }
        applyMask(m, fn, mask)
        drawFormat(m, fn, mask)
        return m
    }

    private class BitBuf {
        private val b = ArrayList<Int>()
        val size get() = b.size
        operator fun get(i: Int) = b[i]
        fun append(v: Int, n: Int) { for (i in n - 1 downTo 0) b.add((v ushr i) and 1) }
    }

    private fun rawModules(ver: Int): Int {
        var r = (16 * ver + 128) * ver + 64
        if (ver >= 2) {
            val na = ver / 7 + 2
            r -= (25 * na - 10) * na - 55
            if (ver >= 7) r -= 36
        }
        return r
    }

    private fun dataCodewords(ver: Int) = rawModules(ver) / 8 - ECC_PER_BLOCK[ver] * NUM_BLOCKS[ver]

    // ---- Reed–Solomon over GF(256), polynomial 0x11D
    private fun mul(x: Int, y: Int): Int {
        var z = 0
        for (i in 7 downTo 0) { z = (z shl 1) xor ((z ushr 7) * 0x11D); z = z xor (((y ushr i) and 1) * x) }
        return z
    }

    private fun divisor(degree: Int): IntArray {
        val r = IntArray(degree); r[degree - 1] = 1
        var root = 1
        for (i in 0 until degree) {
            for (j in 0 until degree) { r[j] = mul(r[j], root); if (j + 1 < degree) r[j] = r[j] xor r[j + 1] }
            root = mul(root, 0x02)
        }
        return r
    }

    private fun remainder(data: ByteArray, from: Int, len: Int, div: IntArray): IntArray {
        val r = IntArray(div.size)
        for (k in 0 until len) {
            val f = (data[from + k].toInt() and 0xFF) xor r[0]
            System.arraycopy(r, 1, r, 0, r.size - 1); r[r.size - 1] = 0
            for (i in r.indices) r[i] = r[i] xor mul(div[i], f)
        }
        return r
    }

    private fun addEcc(data: ByteArray, ver: Int): IntArray {
        val nb = NUM_BLOCKS[ver]
        val ecl = ECC_PER_BLOCK[ver]
        val raw = rawModules(ver) / 8
        val numShort = nb - raw % nb
        val shortLen = raw / nb
        val div = divisor(ecl)
        val blocks = ArrayList<IntArray>()
        var k = 0
        for (i in 0 until nb) {
            val dlen = shortLen - ecl + (if (i < numShort) 0 else 1)
            val ecc = remainder(data, k, dlen, div)
            val blk = IntArray(shortLen + 1)
            for (j in 0 until dlen) blk[j] = data[k + j].toInt() and 0xFF
            // short blocks keep a hole at index dlen so the interleave lines up
            val eccStart = shortLen + 1 - ecl
            for (j in 0 until ecl) blk[eccStart + j] = ecc[j]
            if (i < numShort) blk[dlen] = -1
            blocks.add(blk)
            k += dlen
        }
        val out = ArrayList<Int>()
        for (i in 0 until shortLen + 1) for (j in 0 until nb) {
            if (i != shortLen - ecl || j >= numShort) { val v = blocks[j][i]; if (v >= 0) out.add(v) }
        }
        return out.toIntArray()
    }

    // ---- function patterns
    private fun set(m: Array<BooleanArray>, fn: Array<BooleanArray>, x: Int, y: Int, dark: Boolean) { m[y][x] = dark; fn[y][x] = true }

    private fun alignPositions(ver: Int): IntArray {
        if (ver == 1) return IntArray(0)
        val num = ver / 7 + 2
        val step = (ver * 8 + num * 3 + 5) / (num * 4 - 4) * 2
        val r = IntArray(num)
        r[0] = 6
        var pos = ver * 4 + 17 - 7
        for (i in num - 1 downTo 1) { r[i] = pos; pos -= step }
        return r
    }

    private fun drawFunctions(m: Array<BooleanArray>, fn: Array<BooleanArray>, ver: Int) {
        val size = m.size
        for (i in 0 until size) { set(m, fn, 6, i, i % 2 == 0); set(m, fn, i, 6, i % 2 == 0) }
        for ((cx, cy) in listOf(3 to 3, size - 4 to 3, 3 to size - 4)) {
            for (dy in -4..4) for (dx in -4..4) {
                val d = maxOf(Math.abs(dx), Math.abs(dy))
                val x = cx + dx; val y = cy + dy
                if (x in 0 until size && y in 0 until size) set(m, fn, x, y, d != 2 && d != 4)
            }
        }
        val ap = alignPositions(ver)
        for (i in ap.indices) for (j in ap.indices) {
            if (overlapsFinder(i, j, ap.size - 1)) continue
            for (dy in -2..2) for (dx in -2..2) set(m, fn, ap[i] + dx, ap[j] + dy, maxOf(Math.abs(dx), Math.abs(dy)) != 1)
        }
        drawFormat(m, fn, 0) // reserve
        if (ver >= 7) {
            var rem = ver
            for (i in 0 until 12) rem = (rem shl 1) xor ((rem ushr 11) * 0x1F25)
            val bits = (ver shl 12) or rem
            for (i in 0 until 18) {
                val bit = ((bits ushr i) and 1) != 0
                val a = size - 11 + i % 3
                val b = i / 3
                set(m, fn, a, b, bit); set(m, fn, b, a, bit)
            }
        }
    }

    private fun drawFormat(m: Array<BooleanArray>, fn: Array<BooleanArray>, mask: Int) {
        val data = (0 shl 3) or mask // level M = 0b00
        var rem = data
        for (i in 0 until 10) rem = (rem shl 1) xor ((rem ushr 9) * 0x537)
        val bits = ((data shl 10) or rem) xor 0x5412
        fun bit(i: Int) = ((bits ushr i) and 1) != 0
        val size = m.size
        for (i in 0..5) set(m, fn, 8, i, bit(i))
        set(m, fn, 8, 7, bit(6)); set(m, fn, 8, 8, bit(7)); set(m, fn, 7, 8, bit(8))
        for (i in 9 until 15) set(m, fn, 14 - i, 8, bit(i))
        for (i in 0 until 8) set(m, fn, size - 1 - i, 8, bit(i))
        for (i in 8 until 15) set(m, fn, 8, size - 15 + i, bit(i))
        set(m, fn, 8, size - 8, true) // the always-dark module
    }

    private fun drawCodewords(m: Array<BooleanArray>, fn: Array<BooleanArray>, data: IntArray) {
        val size = m.size
        var i = 0
        var right = size - 1
        while (right >= 1) {
            if (right == 6) right = 5
            for (vert in 0 until size) for (j in 0..1) {
                val x = right - j
                val upward = ((right + 1) and 2) == 0
                val y = if (upward) size - 1 - vert else vert
                if (!fn[y][x] && i < data.size * 8) {
                    m[y][x] = ((data[i ushr 3] ushr (7 - (i and 7))) and 1) != 0
                    i++
                }
            }
            right -= 2
        }
    }

    private fun applyMask(m: Array<BooleanArray>, fn: Array<BooleanArray>, mask: Int) {
        val size = m.size
        for (y in 0 until size) for (x in 0 until size) {
            if (fn[y][x]) continue
            val inv = when (mask) {
                0 -> (x + y) % 2 == 0
                1 -> y % 2 == 0
                2 -> x % 3 == 0
                3 -> (x + y) % 3 == 0
                4 -> (x / 3 + y / 2) % 2 == 0
                5 -> x * y % 2 + x * y % 3 == 0
                6 -> (x * y % 2 + x * y % 3) % 2 == 0
                else -> ((x + y) % 2 + x * y % 3) % 2 == 0
            }
            if (inv) m[y][x] = !m[y][x]
        }
    }

    /** A simplified penalty (runs, 2x2 blocks, balance): any mask is valid, this just picks a clean one. */
    private fun penalty(m: Array<BooleanArray>): Int {
        val size = m.size
        var p = 0
        for (y in 0 until size) {
            var run = 1
            for (x in 1 until size) { if (m[y][x] == m[y][x - 1]) { run++; if (run == 5) p += 3 else if (run > 5) p++ } else run = 1 }
        }
        for (x in 0 until size) {
            var run = 1
            for (y in 1 until size) { if (m[y][x] == m[y - 1][x]) { run++; if (run == 5) p += 3 else if (run > 5) p++ } else run = 1 }
        }
        for (y in 0 until size - 1) for (x in 0 until size - 1) {
            val c = m[y][x]
            if (c == m[y][x + 1] && c == m[y + 1][x] && c == m[y + 1][x + 1]) p += 3
        }
        var dark = 0
        for (row in m) for (v in row) if (v) dark++
        val total = size * size
        val k = (Math.abs(dark * 20 - total * 10) + total - 1) / total - 1
        return p + k * 10
    }

    /** Alignment patterns are skipped where they would sit on the three finder corners. */
    private fun overlapsFinder(i: Int, j: Int, last: Int) = (i == 0 && (j == 0 || j == last)) || (i == last && j == 0)
}
