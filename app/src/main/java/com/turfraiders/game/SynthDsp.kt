package com.turfraiders.game

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/*
 * Synthesis building blocks: pure Kotlin (no Android APIs), so every sound can be
 * rendered and measured in unit tests. Times are in seconds, pitches in Hz.
 */

internal fun midi(m: Float) = 440f * 2f.pow((m - 69f) / 12f)

/** A float sample buffer. With [wrap], notes that run past the end continue at the start (seamless loops). */
internal class Buf(val rate: Int, size: Int, val wrap: Boolean = false) {
    constructor(rate: Int, seconds: Float, wrap: Boolean = false) : this(rate, (seconds * rate).toInt(), wrap)

    val d = FloatArray(max(2, size))
    val size get() = d.size

    fun at(seconds: Float) = (seconds * rate).toInt()

    fun add(i: Int, v: Float) {
        if (i < d.size) {
            d[i] += v
        } else if (wrap) {
            var j = i - d.size
            while (j >= d.size) j -= d.size
            d[j] += v
        }
    }

    fun peak(): Float {
        var m = 1e-6f
        for (v in d) m = max(m, abs(v))
        return m
    }

    fun rms(): Float {
        var s = 0.0
        for (v in d) s += (v * v).toDouble()
        return kotlin.math.sqrt(s / d.size).toFloat().coerceAtLeast(1e-6f)
    }

    /** Scales so the loudest sample sits at [peak] (0..1 of full scale). */
    fun toShorts(peak: Float): ShortArray = scaled(peak / peak())

    /** Applies a fixed [gain] instead (so stems rendered separately keep their balance). */
    fun scaled(gain: Float): ShortArray =
        ShortArray(d.size) { (d[it] * gain * 32767f).roundToInt().coerceIn(-32767, 32767).toShort() }
}

/** Table-lookup sine: [sin1] takes a phase in cycles, so callers keep phases in 0..1. */
internal object Osc {
    private const val N = 4096
    private val table = FloatArray(N + 1) { sin(2.0 * PI * it / N).toFloat() }

    fun sin1(c: Float): Float {
        var fr = c - c.toInt() // cheaper than floor(): phases are almost always small and positive
        if (fr < 0f) fr += 1f
        val x = fr * N
        val i = min(x.toInt(), N - 1)
        val a = table[i]
        val slope = table[i + 1] - a
        val f = x - i
        return a + slope * f
    }
}

/** Chamberlin state-variable filter (band-pass), used for formants and tuned noise. */
internal class Svf {
    private var low = 0f
    private var band = 0f

    /** [damp] = 1/Q. The peak gain at [f] is about 1/[damp]. */
    fun bp(x: Float, f: Float, damp: Float, rate: Int): Float {
        val c = 2f * Osc.sin1(min(f, rate / 7f) / (2f * rate))
        low += c * band
        val high = x - low - damp * band
        band += c * high
        return band
    }
}

/** One-pole low-pass, coefficient from a cutoff in Hz. */
internal class OnePole(f: Float, rate: Int) {
    private val a = 1f - exp(-2f * PI.toFloat() * f / rate)
    var y = 0f
    fun lp(x: Float): Float {
        y += (x - y) * a
        return y
    }
}

// ------------------------------------------------------------ additive instruments

/**
 * Additive tone: partial k at [ratios]·f with amplitude [amps] and exponential decay rate [decays] (1/s).
 * Partials above Nyquist are skipped (no aliasing); a short fade at the end avoids clicks.
 */
@Suppress("LongParameterList")
internal fun Buf.partials(start: Float, f: Float, dur: Float, vol: Float, ratios: FloatArray, amps: FloatArray, decays: FloatArray, attack: Float) {
    val s0 = at(start)
    val n = (dur * rate).toInt()
    val atkN = max(1f, attack * rate)
    val fadeN = min(n / 2, (0.012f * rate).toInt()).coerceAtLeast(1)
    val nyq = rate * 0.45f
    for (p in ratios.indices) {
        val fp = f * ratios[p]
        if (fp >= nyq || amps[p] == 0f) continue
        val inc = fp / rate
        val k = exp(-decays[p] / rate)
        var env = amps[p] * vol
        var ph = 0f
        for (i in 0 until n) {
            if (env < 1e-5f) break
            val shape = min(1f, i / atkN) * (if (i > n - fadeN) (n - i).toFloat() / fadeN else 1f)
            add(s0 + i, Osc.sin1(ph) * env * shape)
            ph += inc
            if (ph >= 1f) ph -= 1f
            env *= k
        }
    }
}

private val BELL_R = floatArrayOf(1f, 2f, 3.01f, 4.2f)
private val BELL_A = floatArrayOf(1f, 0.35f, 0.12f, 0.04f)
internal fun Buf.bell(start: Float, f: Float, dur: Float, vol: Float, decay: Float = 6f) =
    partials(start, f, dur, vol, BELL_R, BELL_A, floatArrayOf(decay, decay * 2f, decay * 3f, decay * 5f), 0.004f)

private val PLUCK_R = FloatArray(7) { it + 1f }
private val PLUCK_A = FloatArray(7) { 1f / (it + 1f) }
/** Guitar/harp-like pluck: bright attack that mellows as upper partials die first. */
internal fun Buf.pluck(start: Float, f: Float, dur: Float, vol: Float, decay: Float = 4f) =
    partials(start, f, dur, vol, PLUCK_R, PLUCK_A, FloatArray(7) { decay * (1f + 0.8f * it) }, 0.002f)

/** Round bass with enough upper harmonics that a phone speaker can still "hear" the note. */
internal fun Buf.bass(start: Float, f: Float, dur: Float, vol: Float) =
    partials(start, f, dur, vol, PLUCK_R, floatArrayOf(0.6f, 0.8f, 0.6f, 0.4f, 0.25f, 0.14f, 0.08f),
        FloatArray(7) { 3f + 2.5f * it }, 0.004f)

internal fun Buf.marimba(start: Float, f: Float, dur: Float, vol: Float) =
    partials(start, f, dur, vol, floatArrayOf(1f, 3.99f, 10.1f), floatArrayOf(1f, 0.3f, 0.07f), floatArrayOf(6f, 28f, 70f), 0.002f)

internal fun Buf.kalimba(start: Float, f: Float, dur: Float, vol: Float) =
    partials(start, f, dur, vol, floatArrayOf(1f, 2f, 5.4f), floatArrayOf(1f, 0.15f, 0.25f), floatArrayOf(4.5f, 9f, 30f), 0.002f)

/** Hollow wood "tok" (UI sounds, rim, countdown). */
internal fun Buf.wood(start: Float, f: Float, vol: Float) =
    partials(start, f, 0.12f, vol, floatArrayOf(1f, 2.73f, 5.2f), floatArrayOf(1f, 0.45f, 0.18f), floatArrayOf(38f, 60f, 95f), 0.001f)

/** FM electric piano: a bell-ish tine that settles into a warm tone. */
internal fun Buf.epiano(start: Float, f: Float, dur: Float, vol: Float) {
    val s0 = at(start)
    val n = ((dur + 0.15f) * rate).toInt()
    val relN = (0.15f * rate).toInt()
    var pc = 0f
    var pm = 0f
    for (i in 0 until n) {
        val t = i.toFloat() / rate
        val index = 1.4f * exp(-t * 7f) + 0.25f
        val env = min(1f, t / 0.003f) * exp(-t * 1.8f) * (if (i > n - relN) (n - i).toFloat() / relN else 1f)
        add(s0 + i, Osc.sin1(pc + index / (2f * PI.toFloat()) * Osc.sin1(pm)) * env * vol)
        pc += f / rate
        pm += f / rate
        if (pc >= 1f) pc -= 1f
        if (pm >= 1f) pm -= 1f
    }
}

/** Soft chiptune lead: band-limited square with a delayed vibrato. */
internal fun Buf.square(start: Float, f: Float, dur: Float, vol: Float) = sustained(start, f, dur, vol, SQUARE_A, 0f)

/** Breathy whistle/flute lead. */
internal fun Buf.flute(start: Float, f: Float, dur: Float, vol: Float) = sustained(start, f, dur, vol, FLUTE_A, 0.12f)

private val SQUARE_A = floatArrayOf(1f, 0f, 0.28f, 0f, 0.13f, 0f, 0.07f, 0f, 0.04f)
private val FLUTE_A = floatArrayOf(1f, 0.12f, 0.05f)

private fun Buf.sustained(start: Float, f: Float, dur: Float, vol: Float, amps: FloatArray, breath: Float) {
    val s0 = at(start)
    val n = ((dur + 0.06f) * rate).toInt()
    val relN = (0.06f * rate).toInt()
    val atk = if (breath > 0f) 0.04f else 0.008f
    val rng = Random(s0)
    val air = OnePole(2500f, rate)
    var ph = 0f
    for (i in 0 until n) {
        val t = i.toFloat() / rate
        val vib = if (t > 0.15f) 1f + 0.005f * Osc.sin1(5.5f * t) * min(1f, (t - 0.15f) * 4f) else 1f
        var v = 0f
        for (h in amps.indices) if (amps[h] != 0f && f * (h + 1) < rate * 0.45f) v += Osc.sin1(ph * (h + 1)) * amps[h]
        if (breath > 0f) v += air.lp(rng.nextFloat() * 2f - 1f) * breath * (0.4f + exp(-t * 12f))
        val env = min(1f, t / atk) * (0.65f + 0.35f * exp(-t * 6f)) * (if (i > n - relN) (n - i).toFloat() / relN else 1f)
        add(s0 + i, v * env * vol)
        ph += f * vib / rate
        if (ph >= 1f) ph -= 1f
    }
}

/** Soft pad note with slow attack and gentle chorus. */
internal fun Buf.pad(start: Float, f: Float, dur: Float, vol: Float) {
    val s0 = at(start)
    val n = ((dur + 0.4f) * rate).toInt()
    var a = 0f
    var b = 0f
    var c = 0f
    for (i in 0 until n) {
        val t = i.toFloat() / rate
        val env = min(1f, t / 0.35f) * (if (t > dur) max(0f, 1f - (t - dur) / 0.4f) else 1f)
        add(s0 + i, (Osc.sin1(a) + Osc.sin1(b) + 0.25f * Osc.sin1(c)) * env * vol * 0.5f)
        a += f / rate
        b += f * 1.004f / rate
        c += f * 2f / rate
        if (a >= 1f) a -= 1f
        if (b >= 1f) b -= 1f
        if (c >= 1f) c -= 1f
    }
}

// ------------------------------------------------------------ drums and noise

/** Round kick with a short click on top so it still punches through small speakers. */
internal fun Buf.kick(start: Float, vol: Float) {
    val s0 = at(start)
    val n = (0.24f * rate).toInt()
    var ph = 0f
    for (i in 0 until n) {
        val t = i.toFloat() / rate
        ph += (48f + 110f * exp(-t * 28f)) / rate
        if (ph >= 1f) ph -= 1f
        add(s0 + i, Osc.sin1(ph) * exp(-t * 16f) * min(1f, t * 2000f) * vol)
    }
    partials(start, 1800f, 0.02f, vol * 0.25f, floatArrayOf(1f, 1.6f), floatArrayOf(1f, 0.6f), floatArrayOf(260f, 300f), 0.0005f)
}

/** Noise burst, optionally band-passed at [f] (0 = plain softened noise), with attack and decay. */
@Suppress("LongParameterList")
internal fun Buf.noise(start: Float, dur: Float, vol: Float, rng: Random, decay: Float, f: Float = 0f, damp: Float = 1f, attack: Float = 0f) {
    val s0 = at(start)
    val n = (dur * rate).toInt()
    val svf = Svf()
    val atkN = max(1f, attack * rate)
    val fadeN = min(n / 2, (0.005f * rate).toInt()).coerceAtLeast(1)
    var prev = 0f
    for (i in 0 until n) {
        val t = i.toFloat() / rate
        val w = rng.nextFloat() * 2f - 1f
        val x = if (f > 0f) svf.bp(w, f, damp, rate) * damp else (w + prev) * 0.5f
        prev = w
        val env = exp(-t * decay) * min(1f, i / atkN) * (if (i > n - fadeN) (n - i).toFloat() / fadeN else 1f)
        add(s0 + i, x * env * vol)
    }
}

/** Hi-hat: high-passed white noise (keeps the >6 kHz "air" the old 22 kHz mixer could not carry). */
internal fun Buf.hat(start: Float, vol: Float, rng: Random, open: Boolean = false) {
    val s0 = at(start)
    val dur = if (open) 0.32f else 0.06f
    val decay = if (open) 11f else 70f
    val n = (dur * rate).toInt()
    val lp = OnePole(5000f, rate)
    for (i in 0 until n) {
        val t = i.toFloat() / rate
        val w = rng.nextFloat() * 2f - 1f
        val fade = if (i > n - 64) (n - i) / 64f else 1f
        add(s0 + i, (w - lp.lp(w)) * exp(-t * decay) * vol * fade)
    }
}

internal fun Buf.snare(start: Float, vol: Float, rng: Random) {
    partials(start, 185f, 0.18f, vol * 0.5f, floatArrayOf(1f, 1.5f), floatArrayOf(1f, 0.5f), floatArrayOf(30f, 40f), 0.001f)
    noise(start, 0.2f, vol, rng, 20f, 2200f, 0.9f)
}

/** Hand clap: three quick slaps and a short tail. */
internal fun Buf.clap(start: Float, vol: Float, rng: Random) {
    for (k in 0..2) noise(start + k * 0.011f, 0.02f, vol * 0.8f, rng, 90f, 1400f, 0.8f)
    noise(start + 0.033f, 0.16f, vol, rng, 22f, 1300f, 0.7f)
}

internal fun Buf.shaker(start: Float, vol: Float, rng: Random) = noise(start, 0.07f, vol, rng, 45f, min(7500f, rate * 0.14f), 0.7f, 0.012f)

/** Sine glide from [f0] to [f1] (exponential) with a half-sine envelope. */
internal fun Buf.sweep(start: Float, f0: Float, f1: Float, dur: Float, vol: Float) {
    val s0 = at(start)
    val n = (dur * rate).toInt()
    var ph = 0f
    for (i in 0 until n) {
        val t = i.toFloat() / n
        ph += f0 * (f1 / f0).pow(t) / rate
        if (ph >= 1f) ph -= 1f
        add(s0 + i, Osc.sin1(ph) * Osc.sin1(t * 0.5f) * vol)
    }
}

/** Airy band-passed noise whose centre glides [f0] → [f1] (whooshes, risers). */
internal fun Buf.noiseSweep(start: Float, f0: Float, f1: Float, dur: Float, vol: Float, rng: Random) {
    val s0 = at(start)
    val n = (dur * rate).toInt()
    val svf = Svf()
    for (i in 0 until n) {
        val t = i.toFloat() / n
        val f = f0 * (f1 / f0).pow(t)
        val x = svf.bp(rng.nextFloat() * 2f - 1f, f, 0.5f, rate) * 0.5f
        add(s0 + i, x * Osc.sin1(t * 0.5f).pow(1.5f) * vol)
    }
}

// ------------------------------------------------------------ cartoon voices

/** A vowel as its first two formant frequencies. */
internal class Vowel(val f1: Float, val f2: Float)

/**
 * A little cartoon voice: a band-limited sawtooth gliding [f0] → [f1], shaped by two formant filters
 * that move from vowel [from] to vowel [to] (so a meow really goes "ee-ow"), with optional vibrato [vib] (Hz).
 */
@Suppress("LongParameterList")
internal fun Buf.voice(start: Float, f0: Float, f1: Float, dur: Float, vol: Float, vib: Float, from: Vowel, to: Vowel) {
    val s0 = at(start)
    val n = (dur * rate).toInt()
    val a = Svf()
    val b = Svf()
    var ph = 0f
    for (i in 0 until n) {
        val t = i.toFloat() / n
        val f = (f0 + (f1 - f0) * t) * (1f + 0.03f * Osc.sin1(vib * t * dur))
        ph += f / rate
        if (ph >= 1f) ph -= 1f
        var src = 0f
        val harm = min(30, (rate * 0.45f / f).toInt())
        for (h in 1..harm) src += Osc.sin1(ph * h) / h
        val fa = from.f1 + (to.f1 - from.f1) * t
        val fb = from.f2 + (to.f2 - from.f2) * t
        val v = 0.25f * src + a.bp(src, fa, 0.3f, rate) * 0.3f + b.bp(src, fb, 0.35f, rate) * 0.22f
        val env = min(1f, t * 12f) * (1f - t).pow(1.5f)
        add(s0 + i, v * env * vol * 0.5f)
    }
}
