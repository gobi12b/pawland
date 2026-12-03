package com.turfraiders.game

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

internal enum class Inst { BELL, PLUCK, MARIMBA, EPIANO, SQUARE, FLUTE, KALIMBA }
internal enum class Amb { NONE, BIRDS, CHIMES, POND, CAFE, PARK, WAVES, SPARKLE }

internal class Chord(val deg: Int, val major: Boolean) {
    val triad get() = if (major) MAJ else MIN

    private companion object {
        val MAJ = intArrayOf(0, 4, 7)
        val MIN = intArrayOf(0, 3, 7)
    }
}

/**
 * A drum/bass groove, one character per 16th note.
 * kick/snare/rim: 'x' hit. hat: 'x' closed, 'o' open, 's' shaker. bass: 'x' root, 'o' octave, 'f' fifth.
 * [swing] delays the off-beat 8ths by that fraction of a 16th (0.67 = full triplet shuffle).
 */
internal class Groove(
    val kick: String, val snare: String, val hat: String, val bass: String,
    val rim: String = "", val swing: Float = 0f, val clap: Boolean = false,
)

/** One area's song: key, tempo, A and B progressions, lead and comping instruments, groove and ambience. */
internal class Song(
    val root: Int, val bpm: Float, val a: List<Chord>, val b: List<Chord>,
    val lead: Inst, val comp: Inst, val stabs: String?, val groove: Groove, val amb: Amb,
) {
    /** Semitones from C, folded into -6..+5, for tuning sound effects to this song. */
    val key get() = Math.floorMod(root - 60 + 6, 12) - 6

    fun chordAt(bar: Int): Chord = (if (bar / 8 == 2) b else a)[bar % 4]
}

/**
 * A rendered song. [main] loops forever; [pads] are one stem per distinct chord (so the pad can fade on its own),
 * [padOfBar] says which one sounds in each bar; [drive] is a one-bar 16th-note hi-hat layer added while you are
 * out on a trail. All three share one gain so they mix in balance.
 */
internal class MusicLoop(
    val main: ShortArray, val pads: Array<ShortArray>, val padOfBar: IntArray, val drive: ShortArray,
    val barLen: Int, val key: Int,
) {
    val beatLen get() = barLen / 4
}

internal object MusicSynth {
    const val BARS = 32 // A (8) · A' (8) · B (8) · A (8)

    private val I = Chord(0, true)
    private val ii = Chord(2, false)
    private val iii = Chord(4, false)
    private val IV = Chord(5, true)
    private val V = Chord(7, true)
    private val vi = Chord(9, false)

    private val POP = Groove("x.......x.......", "....x.......x...", "..x...x...x...x.", "x.....x.x.......")
    private val BACKBEAT = Groove("x.....x.x.......", "....x.......x...", "x.x.x.x.x.x.x.x.", "x..x..x.x.....f.")
    private val SHUFFLE = Groove("x.......x.x.....", "....x.......x...", "x.x.x.x.x.x.x.x.", "x.......f...o...", swing = 0.6f)
    private val HALF = Groove("x.........x.....", "........x.......", "x...x...x...x...", "x.........f.....", rim = "......x.......x.")
    private val BOSSA = Groove("x..x....x..x....", "................", "ssssssssssssssss", "x..f....x..f....", rim = "x..x..x...x..x..")
    private val GALLOP = Groove("x.x...x.x.x...x.", "....x.......x...", "x.xxx.xxx.xxx.xx", "x.xox.x.x.xox.x.")
    private val DEMBOW = Groove("x...x...x...x...", "...x..x....x..x.", "..x...x...x...x.", "x..x..x.x..x..x.")
    private val FOUR = Groove("x...x...x...x...", "....x.......x...", "..o...o...o...o.", "x.o.x.o.x.o.x.o.", clap = true)

    fun song(track: Int): Song = when (track) {
        0 -> Song(60, 104f, listOf(I, vi, IV, V), listOf(IV, I, ii, V), Inst.BELL, Inst.MARIMBA, null, POP, Amb.NONE) // menu: C
        1 -> Song(65, 120f, listOf(I, V, vi, IV), listOf(IV, V, iii, vi), Inst.FLUTE, Inst.PLUCK, null, BACKBEAT, Amb.BIRDS) // backyard: F
        2 -> Song(67, 104f, listOf(I, iii, IV, V), listOf(vi, IV, I, V), Inst.PLUCK, Inst.MARIMBA, "..x...x...x...x.", SHUFFLE, Amb.CHIMES) // garden: G
        3 -> Song(60, 88f, listOf(vi, IV, I, V), listOf(IV, V, iii, vi), Inst.KALIMBA, Inst.EPIANO, "x.......x.......", HALF, Amb.POND) // duck pond: Am
        4 -> Song(62, 100f, listOf(I, vi, ii, V), listOf(IV, iii, ii, V), Inst.EPIANO, Inst.PLUCK, "x..x..x..x..x...", BOSSA, Amb.CAFE) // cat café: D
        5 -> Song(64, 132f, listOf(IV, V, iii, vi), listOf(I, V, vi, IV), Inst.SQUARE, Inst.PLUCK, null, GALLOP, Amb.PARK) // dog park: E
        6 -> Song(58, 98f, listOf(I, IV, vi, V), listOf(IV, I, V, vi), Inst.MARIMBA, Inst.KALIMBA, "..x..x....x..x..", DEMBOW, Amb.WAVES) // beach: Bb
        else -> Song(60, 126f, listOf(vi, IV, I, V), listOf(I, V, vi, IV), Inst.BELL, Inst.EPIANO, null, FOUR, Amb.SPARKLE) // pet palace
    }

    fun render(track: Int, rate: Int): MusicLoop {
        val s = song(track)
        val stepLen = max(1, (rate * 15f / s.bpm).roundToInt()) // one 16th note, in samples
        val barLen = stepLen * 16
        val grid = Grid(rate, stepLen, s.groove.swing)
        val main = Buf(rate, barLen * BARS, wrap = true)
        val tonal = Buf(rate, barLen * BARS, wrap = true) // lead + comp: also sent to the room reverb
        val arr = Arranger(s, grid, Notes(rate))
        arr.drums(main, Random(track * 7919 + 13))
        arr.bassLine(main)
        arr.comp(tonal)
        arr.lead(tonal, Composer(s, Random(track * 31 + 7)).compose())
        main.ambience(s.amb, s.root, barLen, Random(track * 131 + 1))
        Room(rate).mixInto(main, tonal, 0.28f)
        // equal loudness across areas (RMS), with the peak kept under full scale
        val gain = min(0.85f / main.peak(), 0.1f / main.rms())
        val (pads, padOfBar) = arr.pads(barLen)
        return MusicLoop(main.scaled(gain), Array(pads.size) { pads[it].scaled(gain) }, padOfBar, arr.drive(barLen).scaled(gain), barLen, s.key)
    }
}

private fun hit(p: String, i: Int) = i < p.length && p[i] != '.'

private fun wrapInto(m: Int, lo: Int) = lo + Math.floorMod(m - lo, 12)

/**
 * Songs repeat the same notes (same chord, pitch, length) many times: each distinct note is synthesised once
 * and pasted wherever it plays, which makes rendering several times faster. Noisy drums keep a few variants.
 */
private class Notes(val rate: Int) {
    private val cache = HashMap<String, FloatArray>()

    fun put(target: Buf, t: Float, key: String, seconds: Float, draw: Buf.() -> Unit) {
        val d = cache.getOrPut(key) { Buf(rate, seconds).apply(draw).d }
        val s0 = target.at(t)
        for (i in d.indices) target.add(s0 + i, d[i])
    }
}

private class Grid(val rate: Int, val stepLen: Int, val swing: Float) {
    fun t(bar: Int, step: Int): Float =
        (bar * stepLen * 16 + step * stepLen + (if (step % 4 == 2) swing * stepLen else 0f)) / rate

    val step get() = stepLen.toFloat() / rate
}

/** Lays out the drums, bass, comping, lead, pads and drive layer of one song. */
private class Arranger(val s: Song, val g: Grid, val notes: Notes) {
    private val bars = MusicSynth.BARS

    fun drums(b: Buf, rng: Random) {
        val gr = s.groove
        var n = 0
        fun v() = n++ % 4 // four variants of each noisy hit, so repeats aren't identical
        for (bar in 0 until bars) {
            val fill = bar % 8 == 7
            if (bar % 8 == 0) notes.put(b, g.t(bar, 0), "cym", 0.35f) { hat(0f, 0.08f, rng, open = true) } // a soft cymbal at each section
            for (st in 0 until 16) {
                val t = g.t(bar, st)
                if (hit(gr.kick, st)) {
                    val k = if (st == 0) 0.2f else 0.16f
                    notes.put(b, t, "k$k", 0.25f) { kick(0f, k) }
                }
                if (hit(gr.snare, st) && !(fill && st >= 12)) {
                    if (gr.clap) notes.put(b, t, "c${v()}", 0.25f) { clap(0f, 0.15f, rng) } else notes.put(b, t, "s${v()}", 0.25f) { snare(0f, 0.14f, rng) }
                }
                if (hit(gr.rim, st)) notes.put(b, t, "rim", 0.13f) { wood(0f, 1700f, 0.07f) }
                if (hit(gr.hat, st)) hatHit(b, t, gr.hat[st], st, v(), rng)
            }
            // a little snare run into each new section
            if (fill) {
                for (st in 12..15) {
                    val k = 0.05f + 0.025f * (st - 12)
                    notes.put(b, g.t(bar, st), "f$st${v()}", 0.25f) { snare(0f, k, rng) }
                }
            }
        }
    }

    @Suppress("LongParameterList")
    private fun hatHit(b: Buf, t: Float, kind: Char, st: Int, variant: Int, rng: Random) = when (kind) {
        's' -> {
            val k = if (st % 2 == 0) 0.08f else 0.05f
            notes.put(b, t, "sh$k.$variant", 0.08f) { shaker(0f, k, rng) }
        }
        'o' -> notes.put(b, t, "o$variant", 0.35f) { hat(0f, 0.07f, rng, open = true) }
        else -> {
            val k = if (st % 4 == 0) 0.09f else 0.06f
            notes.put(b, t, "h$k.$variant", 0.07f) { hat(0f, k, rng) }
        }
    }

    fun bassLine(b: Buf) {
        val p = s.groove.bass
        for (bar in 0 until bars) {
            val root = wrapInto(s.root + s.chordAt(bar).deg, 40) // E2..D#3: an octave above the old bass
            for (st in 0 until 16) {
                if (!hit(p, st)) continue
                var len = 1
                while (st + len < 16 && !hit(p, st + len) && len < 4) len++
                val note = root + when (p[st]) { 'o' -> 12; 'f' -> 7; else -> 0 }
                val vol = if (st == 0) 0.2f else 0.15f
                notes.put(b, g.t(bar, st), "b$note.$len.$vol", len * g.step + 0.05f) { bass(0f, midi(note.toFloat()), len * g.step * 0.95f, vol) }
            }
        }
    }

    private fun voicing(c: Chord) = c.triad.map { wrapInto(s.root + c.deg + it, 58) }.sorted()

    private fun Buf.play(inst: Inst, f: Float, dur: Float, vol: Float) = when (inst) {
        Inst.BELL -> bell(0f, f, dur * 1.4f, vol, 4.5f)
        Inst.PLUCK -> pluck(0f, f, dur * 1.6f, vol, 3.5f)
        Inst.MARIMBA -> marimba(0f, f, dur * 1.6f, vol)
        Inst.EPIANO -> epiano(0f, f, dur, vol * 0.9f)
        Inst.SQUARE -> square(0f, f, dur * 0.9f, vol * 0.6f)
        Inst.FLUTE -> flute(0f, f, dur * 0.95f, vol * 0.75f)
        Inst.KALIMBA -> kalimba(0f, f, dur * 1.6f, vol)
    }

    /** One cached note of [inst]: its pitch, length and level make the cache key. */
    @Suppress("LongParameterList")
    private fun note(b: Buf, inst: Inst, t: Float, m: Int, dur: Float, vol: Float) =
        notes.put(b, t, "$inst.$m.$dur.$vol", dur * 1.6f + 0.25f) { play(inst, midi(m.toFloat()), dur, vol) }

    fun comp(b: Buf) {
        for (bar in 0 until bars) {
            val v = voicing(s.chordAt(bar))
            val stabs = s.stabs
            if (stabs == null) {
                for (k in 0 until 8) {
                    val m = if (ARP[k] == 3) v[0] + 12 else v[ARP[k]]
                    note(b, s.comp, g.t(bar, k * 2), m, g.step * 3f, 0.06f)
                }
            } else {
                for (st in 0 until 16) if (hit(stabs, st)) for (m in v) note(b, s.comp, g.t(bar, st), m, g.step * 1.5f, 0.04f)
            }
        }
    }

    fun lead(b: Buf, mel: Melody) {
        for (i in mel.note.indices) {
            val m = mel.note[i]
            val eighth = i % 8 // melody is in 8ths; the grid is in 16ths
            if (m >= 0) note(b, s.lead, g.t(i / 8, eighth * 2), m, mel.len[i] * g.step * 2f, 0.13f)
        }
    }

    fun pads(barLen: Int): Pair<List<Buf>, IntArray> {
        val keys = ArrayList<Int>()
        val stems = ArrayList<Buf>()
        val ofBar = IntArray(bars)
        for (bar in 0 until bars) {
            val c = s.chordAt(bar)
            val id = c.deg * 2 + (if (c.major) 1 else 0)
            var idx = keys.indexOf(id)
            if (idx < 0) {
                idx = keys.size
                keys.add(id)
                stems.add(Buf(g.rate, barLen + (0.45f * g.rate).toInt()).apply {
                    for (iv in c.triad) pad(0f, midi(wrapInto(s.root + c.deg + iv, 55).toFloat()), barLen.toFloat() / rate, 0.035f)
                })
            }
            ofBar[bar] = idx
        }
        return stems to ofBar
    }

    /** One bar of busy 16th hats and shaker: the "you're out on a trail" layer. */
    fun drive(barLen: Int): Buf = Buf(g.rate, barLen, wrap = true).apply {
        val rng = Random(99)
        for (st in 0 until 16) {
            hat(g.t(0, st), if (st % 4 == 0) 0.08f else if (st % 2 == 0) 0.055f else 0.035f, rng)
            if (st % 4 == 2) shaker(g.t(0, st), 0.05f, rng)
        }
    }

    private companion object {
        val ARP = intArrayOf(0, 1, 2, 1, 2, 3, 2, 1)
    }
}

// ------------------------------------------------------------ melody

private class Melody(val note: IntArray, val len: IntArray)

/**
 * Writes the lead in phrases of 8 bars: a two-bar motif three times, then a cadence (one long chord tone).
 * Strong beats (1 and 3) land on chord tones, weak ones on the pentatonic, so the tune follows the harmony.
 * A' sequences the motif a step up; B uses a second motif in a higher register.
 */
private class Composer(val s: Song, val rng: Random) {
    private class Motif(val hit: BooleanArray, val step: IntArray)

    private val bars = MusicSynth.BARS

    /** A two-bar rhythm (16 eighths) with a contour of scale steps. */
    private fun motif() = Motif(
        BooleanArray(16) { it % 8 == 0 || rng.nextFloat() < (if (it % 2 == 0) 0.6f else 0.28f) },
        IntArray(16) { if (rng.nextFloat() < 0.12f) (if (rng.nextBoolean()) 3 else -3) else rng.nextInt(-2, 3) },
    )

    private fun tones(lo: Int, hi: Int, base: Int, set: IntArray) = (lo..hi).filter { Math.floorMod(it - base, 12) in set }

    private fun nearest(list: List<Int>, target: Int) = list.minByOrNull { abs(it - target) * 2 + (if (it > target) 1 else 0) } ?: target

    private fun stepScale(cur: Int, steps: Int, lo: Int, hi: Int): Int {
        val sc = tones(lo - 12, hi + 12, s.root, MAJOR)
        val i = sc.indexOf(nearest(sc, cur))
        val m = sc[(i + steps).coerceIn(0, sc.size - 1)]
        // bounce off the edges of the register instead of sticking to them
        return if (m > hi || m < lo) sc[(i - steps).coerceIn(0, sc.size - 1)].coerceIn(lo, hi) else m
    }

    fun compose(): Melody {
        val slots = bars * 8
        val note = IntArray(slots) { -1 }
        val len = IntArray(slots)
        val motifs = arrayOf(motif(), motif())
        var cur = s.root + 16
        for (bar in 0 until bars) {
            val section = bar / 8
            val inPhrase = bar % 8
            val c = s.chordAt(bar)
            val lo = s.root + (if (section == 2) 9 else 4)
            val hi = lo + 19
            val chordTones = tones(lo, hi, s.root + c.deg, c.triad)
            if (inPhrase == 7) {
                cur = nearest(chordTones, cur)
                note[bar * 8] = cur
                len[bar * 8] = 6
                continue
            }
            val mo = motifs[if (section == 2) 1 else 0]
            val shift = if (section == 1 && inPhrase in 2..3) 1 else 0
            val half = inPhrase % 2 // motif is 16 steps: even bars use the first half, odd bars the second
            for (i in 0 until 8) {
                val j = half * 8 + i
                if (!mo.hit[j]) continue
                val target = stepScale(cur, mo.step[j] + (if (i == 0) shift else 0), lo, hi)
                cur = if (i % 4 == 0) nearest(chordTones, target) else nearest(tones(lo, hi, s.root, PENTA), target)
                note[bar * 8 + i] = cur
            }
        }
        for (i in 0 until slots) {
            if (note[i] < 0 || len[i] > 0) continue
            var l = 1
            while (l < 4 && note[(i + l) % slots] < 0) l++
            len[i] = l
        }
        return Melody(note, len)
    }

    companion object {
        val MAJOR = intArrayOf(0, 2, 4, 5, 7, 9, 11)
        val PENTA = intArrayOf(0, 2, 4, 7, 9)
    }
}

// ------------------------------------------------------------ ambience

/** A quiet bed of area sounds under the music. Periodic swells divide the loop, so it stays seamless. */
private fun Buf.ambience(amb: Amb, root: Int, barLen: Int, rng: Random) {
    val bar = barLen.toFloat() / rate
    val bars = MusicSynth.BARS
    fun r() = rng.nextFloat()
    when (amb) {
        Amb.BIRDS, Amb.PARK -> {
            if (amb == Amb.PARK) bed(barLen * 8, 900f, 1.5f, 0.012f, rng, highShelf = false) // wind in the trees
            for (k in 0 until bars) {
                if (r() >= (if (amb == Amb.BIRDS) 0.45f else 0.25f)) continue
                val t = (k + r()) * bar
                val base = 2800f + r() * 1400f
                repeat(2 + rng.nextInt(3)) { sweep(t + it * 0.09f, base, base * (1.12f + r() * 0.25f), 0.06f, if (amb == Amb.BIRDS) 0.02f else 0.012f) }
            }
        }
        Amb.CHIMES -> for (k in 0 until bars) {
            if (r() < 0.5f) bell((k + r()) * bar, midi((root + 24 + Composer.PENTA[rng.nextInt(5)]).toFloat()), 1.2f, 0.02f, 3f)
        }
        Amb.POND -> {
            bed(barLen * 2, 500f, 1.2f, 0.012f, rng, highShelf = false) // lapping water
            for (k in 0 until bars) repeat(1 + rng.nextInt(2)) {
                val f = 300f + r() * 200f
                sweep((k + r()) * bar, f, f * (2.2f + r()), 0.07f, 0.025f) // drips
            }
        }
        Amb.CAFE -> {
            bed(barLen * 4, 450f, 1.4f, 0.02f, rng, highShelf = false) // murmur
            for (k in 0 until bars) if (r() < 0.3f) bell((k + r()) * bar, 2600f + r() * 1600f, 0.3f, 0.012f, 25f) // cups
        }
        Amb.WAVES -> {
            bed(barLen * 4, 900f, 2f, 0.035f, rng, highShelf = false) // wash
            bed(barLen * 4, 5000f, 1.5f, 0.008f, rng, highShelf = true) // foam
        }
        Amb.SPARKLE -> for (k in 0 until bars) {
            if (r() >= 0.6f) continue
            val t = (k + r()) * bar
            repeat(3) { bell(t + it * 0.06f, midi((root + 31 + Composer.PENTA[rng.nextInt(5)]).toFloat()), 0.5f, 0.015f, 6f) }
        }
        Amb.NONE -> {}
    }
}

/** Filtered noise across the whole loop, swelling and ebbing once every [period] samples. */
@Suppress("LongParameterList")
private fun Buf.bed(period: Int, f: Float, damp: Float, vol: Float, rng: Random, highShelf: Boolean) {
    val svf = Svf()
    for (i in 0 until size) {
        val sw = Osc.sin1(i.toFloat() / period * 0.5f)
        val swell = 0.2f + 0.8f * sw * sw * (if (highShelf) sw * sw else 1f)
        add(i, svf.bp(rng.nextFloat() * 2f - 1f, f, damp, rate) * damp * swell * vol)
    }
}

/** Small Schroeder room (4 damped combs + 2 all-passes), pre-rolled so the loop's tail wraps seamlessly. */
private class Room(val rate: Int) {
    private val combs = floatArrayOf(0.0297f, 0.0371f, 0.0411f, 0.0437f).map { FloatArray(max(1, (it * rate).toInt())) }
    private val ci = IntArray(4)
    private val lp = FloatArray(4)
    private val aps = floatArrayOf(0.005f, 0.0017f).map { FloatArray(max(1, (it * rate).toInt())) }
    private val ai = IntArray(2)

    fun process(x: Float): Float {
        var y = 0f
        for (c in 0..3) {
            val buf = combs[c]
            val out = buf[ci[c]]
            lp[c] += (out - lp[c]) * 0.45f
            buf[ci[c]] = x + lp[c] * 0.8f
            ci[c] = (ci[c] + 1) % buf.size
            y += out
        }
        y *= 0.25f
        for (a in 0..1) {
            val buf = aps[a]
            val bo = buf[ai[a]]
            val out = bo - 0.7f * y
            buf[ai[a]] = y + 0.7f * out
            ai[a] = (ai[a] + 1) % buf.size
            y = out
        }
        return y
    }

    /** main += dry + wet·[send] of [src]. */
    fun mixInto(main: Buf, src: Buf, send: Float) {
        val n = src.size
        for (i in n - min(3 * rate, n) until n) process(src.d[i])
        for (i in 0 until n) main.d[i] += src.d[i] + process(src.d[i]) * send
    }
}
