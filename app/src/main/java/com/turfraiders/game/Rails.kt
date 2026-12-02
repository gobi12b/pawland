package com.turfraiders.game

import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max

/**
 * Glide rails: the smoothed outline of the island and of every pond, pulled [INSET] world
 * units inside the land and resampled every [STEP] units with arclength. A pet pressed
 * against an edge rides its rail by arclength — no grid collision while gliding — so the
 * glide is perfectly smooth and corners are just curves.
 */
class Rails(e: Engine) {
    class Loop(val x: FloatArray, val y: FloatArray, val n: Int, val step: Float) {
        val len = n * step
    }

    val loops = ArrayList<Loop>()

    init { build(e) }

    /** Point and unit tangent on [loop] at arclength [s] (wraps), into [out] = x, y, tx, ty. */
    fun at(loop: Int, s: Float, out: FloatArray) {
        val l = loops[loop]
        var t = s % l.len
        if (t < 0f) t += l.len
        val f = t / l.step
        val i = floor(f).toInt() % l.n
        val j = (i + 1) % l.n
        val k = f - floor(f)
        out[0] = l.x[i] + (l.x[j] - l.x[i]) * k
        out[1] = l.y[i] + (l.y[j] - l.y[i]) * k
        val tx = l.x[j] - l.x[i]
        val ty = l.y[j] - l.y[i]
        val tl = max(1e-6f, hypot(tx, ty))
        out[2] = tx / tl
        out[3] = ty / tl
    }

    /** Nearest rail point within [maxD] of (x, y): returns loop index (or -1) and writes arclength to [sOut]. */
    fun nearest(x: Float, y: Float, maxD: Float, sOut: FloatArray): Int {
        var best = maxD * maxD
        var bl = -1
        for (li in loops.indices) {
            val l = loops[li]
            for (i in 0 until l.n) {
                val dx = l.x[i] - x
                val dy = l.y[i] - y
                val d = dx * dx + dy * dy
                if (d < best) { best = d; bl = li; sOut[0] = i * l.step }
            }
        }
        return bl
    }

    private fun build(e: Engine) {
        val w = e.gw
        val h = e.gh
        val res = e.res.toFloat()
        // marching squares over cell centres (keys in half-cell units), chained into loops
        val segA = IntList(1024)
        val segB = IntList(1024)
        val adj1 = HashMap<Int, Int>()
        val adj2 = HashMap<Int, Int>()
        fun key(x: Int, y: Int) = x * 65536 + y
        fun add(a: Int, b: Int) {
            val n = segA.size
            segA.add(a); segB.add(b)
            if (adj1.containsKey(a)) adj2[a] = n else adj1[a] = n
            if (adj1.containsKey(b)) adj2[b] = n else adj1[b] = n
        }
        fun m(i: Int) = e.mask[i]
        for (gy in 0 until h - 1) for (gx in 0 until w - 1) {
            val row = gy * w
            val code = (if (m(row + gx)) 8 else 0) or (if (m(row + gx + 1)) 4 else 0) or
                (if (m(row + w + gx + 1)) 2 else 0) or (if (m(row + w + gx)) 1 else 0)
            if (code == 0 || code == 15) continue
            val t = key(2 * gx + 1, 2 * gy); val r = key(2 * gx + 2, 2 * gy + 1)
            val b = key(2 * gx + 1, 2 * gy + 2); val l = key(2 * gx, 2 * gy + 1)
            when (code) {
                1, 14 -> add(l, b); 2, 13 -> add(b, r); 3, 12 -> add(l, r); 4, 11 -> add(t, r)
                6, 9 -> add(t, b); 7, 8 -> add(t, l); 5 -> { add(t, r); add(l, b) }; 10 -> { add(t, l); add(b, r) }
            }
        }
        val used = BooleanArray(segA.size)
        for (s0 in 0 until segA.size) {
            if (used[s0]) continue
            used[s0] = true
            val xs = ArrayList<Float>()
            val ys = ArrayList<Float>()
            fun push(k: Int) { xs.add(((k shr 16) * 0.5f + 0.5f) / res); ys.add(((k and 0xFFFF) * 0.5f + 0.5f) / res) }
            push(segA[s0])
            var cur = segB[s0]
            var seg = s0
            val start = segA[s0]
            var guard = 0
            while (cur != start && guard++ < 200000) {
                push(cur)
                val c1 = adj1[cur] ?: break
                val c2 = adj2[cur] ?: break
                val next = if (c1 == seg) c2 else c1
                if (used[next]) break
                used[next] = true
                cur = if (segA[next] == cur) segB[next] else segA[next]
                seg = next
            }
            if (xs.size < 8) continue
            var px = xs.toFloatArray()
            var py = ys.toFloatArray()
            // round off the grid's stair steps
            repeat(3) { val r2 = chaikin(px, py); px = r2.first; py = r2.second }
            val (rx, ry) = resample(px, py, STEP)
            if (rx.size * STEP < 2f) continue
            // pull every point inside the land along its normal
            val n = rx.size
            val ix = FloatArray(n)
            val iy = FloatArray(n)
            for (i in 0 until n) {
                val a = (i - 1 + n) % n
                val b = (i + 1) % n
                var tx = rx[b] - rx[a]
                var ty = ry[b] - ry[a]
                val tl = max(1e-6f, hypot(tx, ty)); tx /= tl; ty /= tl
                var nx = -ty
                var ny = tx
                if (!e.insideMap(rx[i] + nx * INSET, ry[i] + ny * INSET)) { nx = -nx; ny = -ny }
                var d = INSET
                while (d > 0.1f && !e.insideMap(rx[i] + nx * d, ry[i] + ny * d)) d -= 0.05f
                ix[i] = rx[i] + nx * d
                iy[i] = ry[i] + ny * d
            }
            // smooth once more after the offset, then resample to even spacing
            val sm = chaikin(ix, iy)
            val (fx, fy) = resample(sm.first, sm.second, STEP)
            if (fx.size >= 8) {
                var total = 0f
                for (i in fx.indices) total += hypot(fx[(i + 1) % fx.size] - fx[i], fy[(i + 1) % fy.size] - fy[i])
                loops.add(Loop(fx, fy, fx.size, total / fx.size))
            }
        }
    }

    private fun chaikin(x: FloatArray, y: FloatArray): Pair<FloatArray, FloatArray> {
        val n = x.size
        val ox = FloatArray(n * 2)
        val oy = FloatArray(n * 2)
        for (i in 0 until n) {
            val j = (i + 1) % n
            ox[2 * i] = x[i] * 0.75f + x[j] * 0.25f; oy[2 * i] = y[i] * 0.75f + y[j] * 0.25f
            ox[2 * i + 1] = x[i] * 0.25f + x[j] * 0.75f; oy[2 * i + 1] = y[i] * 0.25f + y[j] * 0.75f
        }
        return ox to oy
    }

    /** Evenly spaced points every [step] along the closed polyline. */
    private fun resample(x: FloatArray, y: FloatArray, step: Float): Pair<FloatArray, FloatArray> {
        val n = x.size
        var total = 0f
        for (i in 0 until n) total += hypot(x[(i + 1) % n] - x[i], y[(i + 1) % n] - y[i])
        val m = max(3, (total / step).toInt())
        val sp = total / m
        val ox = FloatArray(m)
        val oy = FloatArray(m)
        var seg = 0
        var segStart = 0f
        var segLen = hypot(x[1 % n] - x[0], y[1 % n] - y[0])
        for (k in 0 until m) {
            val s = k * sp
            while (s > segStart + segLen && seg < n - 1) {
                segStart += segLen
                seg++
                segLen = hypot(x[(seg + 1) % n] - x[seg], y[(seg + 1) % n] - y[seg])
            }
            val f = if (segLen > 1e-6f) ((s - segStart) / segLen).coerceIn(0f, 1f) else 0f
            ox[k] = x[seg] + (x[(seg + 1) % n] - x[seg]) * f
            oy[k] = y[seg] + (y[(seg + 1) % n] - y[seg]) * f
        }
        return ox to oy
    }

    companion object {
        const val STEP = 0.1f   // rail point spacing (world units)
        const val INSET = 0.35f // how far inside the edge the rail runs
    }

}
