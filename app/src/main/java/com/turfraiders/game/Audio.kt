package com.turfraiders.game

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

object Sfx {
    const val CAPTURE = 0
    const val CAUGHT = 1       // you caught someone
    const val KO = 2           // someone else got caught
    const val MY_KO = 3        // you got caught
    const val CHIME = 4        // character picked
    const val CLICK = 5
    const val WIN = 6
    const val LOSE = 7
    const val DANGER = 8       // heartbeat when a rival is about to cut you
    const val COUNTDOWN = 9    // 3-2-1 tick
    const val GO = 10
    const val STAR = 11
    const val LEAVE_HOME = 12  // soft pluck as you step off your land
    const val WHOOSH = 13      // close call
    const val BOOP = 14        // soft nose bump
    const val PET = 15         // PET + species: boing, meow, woof, yip, munch, oink, cheep, ribbit
    const val POP = 23         // beach ball pops
    const val ZOOM = 24        // bone zoomies: rising whoosh
    const val BUBBLE = 25      // bubble bath: bloop-bloop
    const val YARN = 26        // yarn ball rolls off: soft plinks
    const val GOLD = 27        // golden pet appears / caught: bright fanfare
    const val COUNT = 28
}

/**
 * Tiny software synth: every sound and every music loop is generated in code
 * (no audio assets) and mixed into one low-latency AudioTrack.
 */
object Audio {
    private const val RATE = 22050
    private const val TAU = (2 * PI).toFloat()

    @Volatile var musicOn = true
    @Volatile var sfxOn = true

    private val sfx = arrayOfNulls<ShortArray>(Sfx.COUNT)
    private val musicCache = HashMap<Int, ShortArray>()
    private class Voice(val data: ShortArray, val vol: Float, val rate: Float) { var pos = 0f }
    private val voices = ArrayList<Voice>()

    @Volatile private var music: ShortArray? = null
    private var musicPos = 0
    @Volatile private var wantTrack = -1
    private var musicGain = 0f
    @Volatile private var paused = false
    @Volatile private var duckUntil = 0L
    private var thread: Thread? = null
    private var started = false

    fun init() {
        if (started) return
        started = true
        thread = Thread({ loop() }, "audio").apply { isDaemon = true; start() }
    }

    fun pause() { paused = true }
    fun resume() { paused = false }

    /** [semitones] shifts the pitch (and speed) of the sample. */
    fun play(id: Int, vol: Float = 1f, semitones: Float = 0f) {
        if (!sfxOn) return
        val d = sfx[id] ?: return
        synchronized(voices) {
            if (voices.size > 12) voices.removeAt(0)
            voices.add(Voice(d, vol, 2f.pow(semitones / 12f)))
        }
    }

    /** Dips the music to 40% for a moment so a big sound can land. */
    fun duck(ms: Long = 600) { duckUntil = System.nanoTime() + ms * 1_000_000 }

    /** 0 = menu theme, 1+n = Pet World area n. */
    fun music(track: Int) {
        Thread({
            synchronized(musicCache) { musicCache.getOrPut(track) { renderMusic(track) } }
            wantTrack = track
        }, "music-render").apply { isDaemon = true; start() }
    }

    // ------------------------------------------------------------ mixer

    private fun loop() {
        for (i in 0 until Sfx.COUNT) sfx[i] = renderSfx(i)
        val minBuf = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(max(minBuf, 4096))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (e: Exception) { return }
        track.play()
        val n = 512
        val mix = FloatArray(n)
        val out = ShortArray(n)
        var currentTrack = -1
        var nextMusic: ShortArray? = null
        var playing = true
        while (true) {
            if (paused) {
                if (playing) { track.pause(); playing = false }
                try { Thread.sleep(50) } catch (_: InterruptedException) {}
                continue
            }
            if (!playing) { track.play(); playing = true }

            // Music switching with a short fade.
            val want = wantTrack
            if (want != currentTrack && want >= 0) {
                if (nextMusic == null) nextMusic = synchronized(musicCache) { musicCache[want] }
                if (nextMusic != null && (musicGain <= 0.01f || music == null)) {
                    music = nextMusic; nextMusic = null; musicPos = 0; currentTrack = want
                }
            }
            val targetGain = (if (musicOn && (want == currentTrack)) 0.55f else 0f) *
                (if (System.nanoTime() < duckUntil) 0.4f else 1f)
            java.util.Arrays.fill(mix, 0f)
            val m = music
            for (i in 0 until n) {
                musicGain += (targetGain - musicGain) * 0.00025f
                if (m != null) {
                    mix[i] = m[musicPos] / 32768f * musicGain
                    musicPos++
                    if (musicPos >= m.size) musicPos = 0
                }
            }
            synchronized(voices) {
                val it = voices.iterator()
                while (it.hasNext()) {
                    val v = it.next()
                    val last = v.data.size - 1
                    var i = 0
                    while (i < n && v.pos < last) {
                        val k = v.pos.toInt()
                        val f = v.pos - k
                        mix[i] += (v.data[k] * (1f - f) + v.data[k + 1] * f) / 32768f * v.vol * 0.9f
                        v.pos += v.rate
                        i++
                    }
                    if (v.pos >= last) it.remove()
                }
            }
            for (i in 0 until n) {
                // soft clip
                val x = mix[i]
                val y = if (abs(x) < 0.8f) x else (if (x > 0) 1f else -1f) * (0.8f + 0.2f * kotlin.math.tanh((abs(x) - 0.8f) * 5f))
                out[i] = (y * 32000f).toInt().coerceIn(-32767, 32767).toShort()
            }
            track.write(out, 0, n)
        }
    }

    // ------------------------------------------------------------ synthesis helpers

    private fun midi(m: Float) = 440f * 2f.pow((m - 69f) / 12f)

    private class Buf(seconds: Float) {
        val d = FloatArray((seconds * RATE).toInt())
        fun toShorts(peak: Float = 0.8f): ShortArray {
            var mx = 1e-6f
            for (v in d) mx = max(mx, abs(v))
            val g = peak / mx
            return ShortArray(d.size) { (d[it] * g * 32767f).toInt().coerceIn(-32767, 32767).toShort() }
        }
    }

    /** Bell-like tone: sine with a few decaying partials. */
    private fun bell(b: FloatArray, start: Float, freq: Float, dur: Float, vol: Float, decay: Float = 6f, wrap: Boolean = false) {
        val s0 = (start * RATE).toInt()
        val len = (dur * RATE).toInt()
        for (k in 0 until len) {
            val t = k.toFloat() / RATE
            val env = min(1f, t * 200f) * exp(-t * decay)
            val v = (sin(TAU * freq * t) + 0.35f * sin(TAU * freq * 2f * t) * exp(-t * decay) + 0.12f * sin(TAU * freq * 3.01f * t) * exp(-t * decay * 2f)) * env * vol
            var idx = s0 + k
            if (wrap) idx %= b.size else if (idx >= b.size) break
            b[idx] += v
        }
    }

    /** Soft pad note with slow attack and gentle chorus. */
    private fun pad(b: FloatArray, start: Float, freq: Float, dur: Float, vol: Float) {
        val s0 = (start * RATE).toInt()
        val len = ((dur + 0.4f) * RATE).toInt()
        for (k in 0 until len) {
            val t = k.toFloat() / RATE
            val env = min(1f, t / 0.35f) * (if (t > dur) max(0f, 1f - (t - dur) / 0.4f) else 1f)
            val v = (sin(TAU * freq * t) + sin(TAU * freq * 1.004f * t) + 0.25f * sin(TAU * freq * 2f * t)) * env * vol * 0.5f
            b[(s0 + k) % b.size] += v
        }
    }

    private fun noise(b: FloatArray, start: Float, dur: Float, vol: Float, rng: Random, decay: Float = 30f, wrap: Boolean = false) {
        val s0 = (start * RATE).toInt()
        val len = (dur * RATE).toInt()
        var lp = 0f
        for (k in 0 until len) {
            val t = k.toFloat() / RATE
            lp += (rng.nextFloat() * 2f - 1f - lp) * 0.5f
            val v = lp * exp(-t * decay) * vol
            var idx = s0 + k
            if (wrap) idx %= b.size else if (idx >= b.size) break
            b[idx] += v
        }
    }

    /** A soft, round kick drum. */
    private fun kick(b: FloatArray, start: Float) {
        val s0 = (start * RATE).toInt()
        val len = (0.16f * RATE).toInt()
        var ph = 0f
        for (k in 0 until len) {
            val t = k.toFloat() / RATE
            ph += TAU * (110f * exp(-t * 18f) + 45f) / RATE
            b[(s0 + k) % b.size] += sin(ph) * exp(-t * 22f) * 0.35f
        }
    }

    private fun sweep(b: FloatArray, start: Float, f0: Float, f1: Float, dur: Float, vol: Float) {
        val s0 = (start * RATE).toInt()
        val len = (dur * RATE).toInt()
        var ph = 0f
        for (k in 0 until len) {
            val t = k.toFloat() / len
            val f = f0 * (f1 / f0).pow(t)
            ph += TAU * f / RATE
            val env = sin(PI.toFloat() * t)
            if (s0 + k < b.size) b[s0 + k] += sin(ph) * env * vol
        }
    }

    /** A little cartoon voice: a pitch glide with [harm] harmonics, soft envelope and optional vibrato (Hz). */
    private fun voice(b: FloatArray, start: Float, f0: Float, f1: Float, dur: Float, vol: Float, harm: Int, vib: Float) {
        val s0 = (start * RATE).toInt()
        val len = (dur * RATE).toInt()
        var ph = 0f
        for (k in 0 until len) {
            val t = k.toFloat() / len
            val f = (f0 + (f1 - f0) * t) * (1f + 0.03f * sin(TAU * vib * t * dur))
            ph += TAU * f / RATE
            var v = 0f
            for (h in 1..harm) v += sin(ph * h) / h
            val env = min(1f, t * 12f) * (1f - t).pow(1.5f)
            if (s0 + k < b.size) b[s0 + k] += v * env * vol * 0.5f
        }
    }

    // ------------------------------------------------------------ sound effects

    private fun renderSfx(id: Int): ShortArray {
        val rng = Random(id)
        return when (id) {
            Sfx.CAPTURE -> Buf(0.8f).apply {
                listOf(72f, 76f, 79f, 84f).forEachIndexed { k, m -> bell(d, k * 0.06f, midi(m), 0.6f, 1f - k * 0.1f, 7f) }
            }.toShorts(0.55f)
            Sfx.CAUGHT -> Buf(0.7f).apply {
                sweep(d, 0f, 300f, 1200f, 0.08f, 0.6f)
                bell(d, 0.06f, midi(84f), 0.5f, 1f, 8f)
                bell(d, 0.14f, midi(88f), 0.5f, 0.9f, 8f)
            }.toShorts(0.6f)
            Sfx.KO -> Buf(0.5f).apply {
                bell(d, 0f, midi(76f), 0.4f, 1f, 10f)
                bell(d, 0.08f, midi(71f), 0.4f, 0.8f, 10f)
            }.toShorts(0.35f)
            Sfx.MY_KO, Sfx.LOSE -> Buf(1.6f).apply {
                listOf(76f, 72f, 69f, 64f).forEachIndexed { k, m -> bell(d, k * 0.22f, midi(m), 0.9f, 1f, 3.5f) }
            }.toShorts(0.6f)
            Sfx.CHIME -> Buf(0.6f).apply {
                listOf(79f, 84f, 86f, 88f, 91f, 96f).forEachIndexed { k, m -> bell(d, k * 0.035f, midi(m), 0.35f, 0.8f, 12f) }
            }.toShorts(0.5f)
            Sfx.CLICK -> Buf(0.08f).apply { bell(d, 0f, 1400f, 0.08f, 1f, 50f) }.toShorts(0.3f)
            Sfx.WIN -> Buf(2.2f).apply {
                listOf(72f, 76f, 79f, 84f).forEachIndexed { k, m -> bell(d, k * 0.12f, midi(m), 1f, 1f, 3f) }
                for (m in listOf(72f, 76f, 79f, 84f, 88f)) bell(d, 0.6f, midi(m), 1.5f, 0.6f, 1.8f)
            }.toShorts(0.65f)
            Sfx.DANGER -> Buf(0.42f).apply {
                // lub-dub
                sweep(d, 0f, 110f, 55f, 0.12f, 1f)
                sweep(d, 0.16f, 95f, 50f, 0.12f, 0.75f)
            }.toShorts(0.6f)
            Sfx.COUNTDOWN -> Buf(0.25f).apply { bell(d, 0f, midi(81f), 0.25f, 1f, 14f) }.toShorts(0.45f)
            Sfx.GO -> Buf(0.6f).apply {
                bell(d, 0f, midi(88f), 0.6f, 1f, 6f)
                bell(d, 0f, midi(81f), 0.6f, 0.5f, 6f)
            }.toShorts(0.55f)
            Sfx.STAR -> Buf(0.6f).apply {
                bell(d, 0f, midi(84f), 0.6f, 1f, 6f)
                bell(d, 0.04f, midi(91f), 0.5f, 0.5f, 8f)
            }.toShorts(0.5f)
            Sfx.LEAVE_HOME -> Buf(0.25f).apply { bell(d, 0f, midi(67f), 0.25f, 1f, 18f) }.toShorts(0.22f)
            Sfx.POP -> Buf(0.7f).apply {     // rubbery pop, then a bright happy sparkle
                sweep(d, 0f, 260f, 90f, 0.12f, 1f)
                noise(d, 0f, 0.08f, 0.5f, rng, 45f)
                listOf(79f, 84f, 88f, 91f).forEachIndexed { k, m -> bell(d, 0.08f + k * 0.05f, midi(m), 0.4f, 0.7f, 9f) }
            }.toShorts(0.6f)
            Sfx.ZOOM -> Buf(0.6f).apply {
                sweep(d, 0f, 300f, 1400f, 0.35f, 0.8f)
                noise(d, 0f, 0.4f, 0.35f, rng, 8f)
                bell(d, 0.3f, midi(88f), 0.3f, 0.5f, 10f)
            }.toShorts(0.55f)
            Sfx.BUBBLE -> Buf(0.7f).apply {
                listOf(0f, 0.12f, 0.22f).forEachIndexed { k, t -> sweep(d, t, 380f + k * 120f, 900f + k * 200f, 0.1f, 0.7f) }
                bell(d, 0.35f, midi(84f), 0.35f, 0.4f, 8f)
            }.toShorts(0.5f)
            Sfx.YARN -> Buf(0.7f).apply {
                listOf(72f, 76f, 79f, 76f, 81f).forEachIndexed { k, m -> bell(d, k * 0.09f, midi(m), 0.25f, 0.5f, 14f) }
            }.toShorts(0.45f)
            Sfx.GOLD -> Buf(1.1f).apply {
                listOf(76f, 79f, 84f, 88f).forEachIndexed { k, m -> bell(d, k * 0.08f, midi(m), 0.7f, 0.8f, 4f) }
                for (m in listOf(84f, 88f, 91f)) bell(d, 0.4f, midi(m), 0.7f, 0.5f, 3f)
            }.toShorts(0.6f)
            Sfx.PET -> Buf(0.5f).apply {     // bunny: boing
                voice(d, 0f, 220f, 620f, 0.12f, 0.7f, 3, 0f); voice(d, 0.1f, 620f, 300f, 0.3f, 0.6f, 3, 18f)
            }.toShorts(0.45f)
            Sfx.PET + 1 -> Buf(0.55f).apply { // kitty: meow
                voice(d, 0f, 480f, 760f, 0.18f, 0.6f, 6, 4f); voice(d, 0.17f, 760f, 430f, 0.3f, 0.6f, 6, 4f)
            }.toShorts(0.42f)
            Sfx.PET + 2 -> Buf(0.6f).apply {  // puppy: woof woof
                for (k in 0..1) { voice(d, k * 0.24f, 300f, 150f, 0.16f, 0.9f, 8, 0f); noise(d, k * 0.24f, 0.08f, 0.35f, rng, 40f) }
            }.toShorts(0.5f)
            Sfx.PET + 3 -> Buf(0.4f).apply {  // fox: yip yip
                for (k in 0..1) voice(d, k * 0.15f, 900f, 1500f, 0.09f, 0.7f, 4, 0f)
            }.toShorts(0.4f)
            Sfx.PET + 4 -> Buf(0.6f).apply {  // panda: munch munch + content hum
                for (k in 0..2) noise(d, k * 0.13f, 0.07f, 0.6f, rng, 45f)
                voice(d, 0.32f, 180f, 160f, 0.25f, 0.4f, 3, 3f)
            }.toShorts(0.45f)
            Sfx.PET + 5 -> Buf(0.55f).apply { // piggy: oink oink
                for (k in 0..1) voice(d, k * 0.22f, 240f, 170f, 0.16f, 0.8f, 10, 12f)
            }.toShorts(0.45f)
            Sfx.PET + 6 -> Buf(0.35f).apply { // chick: cheep cheep
                for (k in 0..1) voice(d, k * 0.13f, 2600f, 3600f, 0.07f, 0.6f, 2, 0f)
            }.toShorts(0.35f)
            Sfx.PET + 7 -> Buf(0.55f).apply { // frog: ribbit
                for (k in 0..1) for (j in 0..3) voice(d, k * 0.22f + j * 0.03f, 260f, 230f, 0.025f, 0.8f, 6, 0f)
            }.toShorts(0.45f)
            Sfx.BOOP -> Buf(0.3f).apply {
                sweep(d, 0f, 520f, 300f, 0.16f, 0.9f)
                bell(d, 0.02f, midi(76f), 0.25f, 0.3f, 14f)
            }.toShorts(0.4f)
            Sfx.WHOOSH -> Buf(0.5f).apply {
                noise(d, 0f, 0.45f, 0.8f, rng, 6f)
                sweep(d, 0f, 400f, 1400f, 0.35f, 0.3f)
            }.toShorts(0.45f)
            else -> ShortArray(2)
        }
    }

    // ------------------------------------------------------------ music

    private class Song(val root: Int, val bpm: Float, val prog: List<Pair<Int, Boolean>>, val shaker: Boolean)

    private val I = 0 to true
    private val ii = 2 to false
    private val iii = 4 to false
    private val IV = 5 to true
    private val V = 7 to true
    private val vi = 9 to false

    // upbeat tempos: bouncy, playful, never sleepy
    private fun song(track: Int): Song = when (track) {
        0 -> Song(60, 112f, listOf(I, vi, IV, V), true)          // menu: C
        1 -> Song(65, 120f, listOf(I, V, vi, IV), true)          // backyard: F
        2 -> Song(67, 116f, listOf(I, iii, IV, V), true)         // garden patch: G
        3 -> Song(60, 108f, listOf(vi, IV, I, V), true)          // duck pond: Am
        4 -> Song(62, 124f, listOf(I, vi, ii, V), true)          // cat café: D
        5 -> Song(64, 118f, listOf(IV, V, iii, vi), true)        // dog park: E
        6 -> Song(58, 122f, listOf(I, IV, vi, V), true)          // sandy beach: Bb
        else -> Song(60, 128f, listOf(vi, IV, I, V), true)       // pet palace
    }

    private fun renderMusic(track: Int): ShortArray {
        val s = song(track)
        val rng = Random(track * 7919 + 13)
        val beat = 60f / s.bpm
        val bar = beat * 4
        val bars = 16
        val b = Buf(bar * bars)
        val pent = intArrayOf(0, 2, 4, 7, 9, 12, 14, 16)
        // An 8-bar melody, repeated so the loop feels like a song.
        val melody = IntArray(32) { -1 }
        var step = 2
        for (q in 0 until 32) {
            if (rng.nextFloat() < 0.62f || q % 4 == 0) {
                step = (step + rng.nextInt(-2, 3)).coerceIn(0, pent.size - 1)
                melody[q] = step
            }
        }
        for (barIdx in 0 until bars) {
            val (deg, major) = s.prog[barIdx % s.prog.size]
            val chordRoot = s.root + deg
            val triad = if (major) intArrayOf(0, 4, 7) else intArrayOf(0, 3, 7)
            val t0 = barIdx * bar
            // a light pad underneath
            for (iv in triad) pad(b.d, t0, midi((chordRoot + iv - 12).toFloat()), bar, 0.04f)
            // bouncy bass: root / octave on the eighths
            for (k in 0 until 8) {
                val note = chordRoot - 24 + (if (k % 2 == 0) 0 else 12) + (if (k == 6) 7 else 0)
                bell(b.d, t0 + k * beat / 2, midi(note.toFloat()), beat * 0.45f, if (k % 2 == 0) 0.26f else 0.16f, 6f, wrap = true)
            }
            // drums: kick on every beat, a clap on 2 and 4
            for (q in 0 until 4) {
                kick(b.d, t0 + q * beat)
                if (q % 2 == 1) noise(b.d, t0 + q * beat, 0.12f, 0.16f, rng, 28f, wrap = true)
            }
            // arpeggio (eighth notes)
            val arp = intArrayOf(0, 1, 2, 1, 2, 3, 2, 1)
            for (k in 0 until 8) {
                val noteIdx = arp[k]
                val semis = if (noteIdx == 3) 12 else triad[noteIdx]
                bell(b.d, t0 + k * beat / 2, midi((chordRoot + semis).toFloat()), beat * 1.5f, 0.07f, 5f, wrap = true)
            }
            // melody one octave up, with a quick pickup note now and then for bounce
            if (barIdx >= 2) {
                for (q in 0 until 4) {
                    val m = melody[(barIdx % 8) * 4 + q]
                    if (m < 0) continue
                    bell(b.d, t0 + q * beat, midi((s.root + 12 + pent[m]).toFloat()), beat * 1.2f, 0.14f, 4.5f, wrap = true)
                    if ((barIdx + q) % 3 == 0) {
                        val up = pent[(m + 1).coerceAtMost(pent.size - 1)]
                        bell(b.d, t0 + q * beat + beat / 2, midi((s.root + 12 + up).toFloat()), beat * 0.6f, 0.09f, 6f, wrap = true)
                    }
                }
            }
            if (s.shaker) for (k in 0 until 8) {
                noise(b.d, t0 + k * beat / 2 + beat / 4, 0.05f, if (k % 2 == 1) 0.05f else 0.025f, rng, 70f, wrap = true)
            }
        }
        return b.toShorts(0.7f)
    }
}
