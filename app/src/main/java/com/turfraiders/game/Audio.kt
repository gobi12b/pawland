package com.turfraiders.game

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Process
import android.util.Log
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.tanh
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
    const val DANGER = 8       // heartbeat when a rival is about to cut you (played by the mixer, on the beat)
    const val COUNTDOWN = 9    // 3-2-1 tick
    const val GO = 10
    const val STAR = 11
    const val LEAVE_HOME = 12  // rising tick-tock as you step off your land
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
 * Software audio: every sound and music loop is synthesised in code ([SfxSynth], [MusicSynth]) at the
 * device's native sample rate and mixed into one low-latency AudioTrack.
 *
 * The music reacts to play: [trailing] brings in a hi-hat drive layer and pulls the pad back, [danger]
 * muffles the music and puts a heartbeat on its beat, [glide] is a continuous wind bed following speed,
 * and [endRound] stops the loop for a win/lose stinger. Sound effects are re-rendered in each song's key.
 */
object Audio {
    private const val TAG = "Audio"
    private const val CHUNK = 256
    private const val MAX_VOICES = 16
    private const val MUSIC_LEVEL = 0.55f

    @Volatile var musicOn = true
    @Volatile var sfxOn = true

    /** You are out of your yard drawing a trail. */
    @Volatile var trailing = false

    /** A rival is about to cut your trail. */
    @Volatile var danger = false

    @Volatile private var glideTarget = 0f
    @Volatile private var paused = false
    @Volatile private var duckUntil = 0L
    @Volatile private var duckDepth = 0.4f
    @Volatile private var holdUntil = 0L
    @Volatile private var otherAudio = false
    @Volatile private var wantTrack = -1
    @Volatile private var preparedTrack = -1
    @Volatile private var bank: Array<ShortArray?>? = null

    private var rate = 48000
    private var am: AudioManager? = null
    private var started = false
    private val rnd = Random(System.nanoTime())
    private val banks = ConcurrentHashMap<Int, Array<ShortArray?>>()
    private val loops = ConcurrentHashMap<Int, MusicLoop>()
    private val renderer = Executors.newSingleThreadExecutor { r ->
        Thread(r, "audio-render").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }
    }

    private class Voice(val data: ShortArray, val vol: Float, val rate: Float, val prio: Int, var delay: Int = 0) {
        var pos = 0f
    }
    private val voices = ArrayList<Voice>()

    // the most important sounds can't be cut off by a burst of small ones
    private fun priority(id: Int) = when (id) {
        Sfx.WIN, Sfx.LOSE, Sfx.MY_KO -> 3
        Sfx.CAPTURE, Sfx.CAUGHT, Sfx.GOLD, Sfx.GO, Sfx.COUNTDOWN, Sfx.STAR -> 2
        Sfx.CLICK, Sfx.BOOP, Sfx.WHOOSH, Sfx.KO -> 0
        else -> 1
    }

    fun init(context: Context) {
        if (started) return
        started = true
        val m = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        am = m
        rate = m?.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()?.takeIf { it in 22050..48000 } ?: 48000
        otherAudio = m?.isMusicActive == true // someone's podcast or playlist is on: leave the music to them
        renderer.execute {
            ensureBank(0)
            if (bank == null) bank = banks[0]
        }
        Thread({ loop() }, "audio").apply {
            isDaemon = true
            start()
        }
    }

    fun pause() { paused = true }
    fun resume() { paused = false }

    /** [semitones] shifts the pitch (and speed) of the sample. Every play varies slightly so repeats don't sound canned. */
    fun play(id: Int, vol: Float = 1f, semitones: Float = 0f) {
        if (!sfxOn) return
        val d = bank?.get(id) ?: return
        val spread = if (SfxSynth.tonal(id)) 0.12f else 1f // tuned sounds stay in key
        val pitch = semitones + (rnd.nextFloat() * 2f - 1f) * spread
        add(Voice(d, vol * (0.9f + rnd.nextFloat() * 0.2f), 2f.pow(pitch / 12f), priority(id)))
    }

    private fun add(v: Voice) = synchronized(voices) {
        if (voices.size >= MAX_VOICES) {
            // steal the least important voice; among equals, the one nearest its end (the quietest)
            val victim = voices.minWithOrNull(compareBy<Voice> { it.prio }.thenByDescending { it.pos / it.data.size })
            if (victim == null || victim.prio > v.prio) return@synchronized
            voices.remove(victim)
        }
        voices.add(v)
    }

    private val MAJOR = intArrayOf(0, 2, 4, 5, 7, 9, 11, 12)
    private val ARP = intArrayOf(0, 4, 7, 12)

    /** Semitones for the n-th step up the major scale: combo chimes climb a tune, not a chromatic crawl. */
    fun scaleStep(n: Int): Float = MAJOR[n.coerceIn(0, MAJOR.size - 1)].toFloat()

    /** Semitones for the n-th note of a major arpeggio (0, 4, 7, 12). */
    fun arpStep(n: Int): Float = ARP[n.coerceIn(0, ARP.size - 1)].toFloat()

    /** Dips the music to [depth] for [ms] so a big sound can land. */
    fun duck(ms: Long = 600, depth: Float = 0.4f) {
        duckDepth = depth
        duckUntil = System.nanoTime() + ms * 1_000_000
    }

    /** 0..1: how fast you are gliding along an edge (0 = not gliding). Drives a continuous wind bed. */
    fun glide(level: Float) { glideTarget = level.coerceIn(0f, 1f) }

    /** Back to plain music: no trail, danger or glide layers (leaving a game, pausing). */
    fun calm() {
        trailing = false
        danger = false
        glideTarget = 0f
    }

    /** The round is over: the loop stops for a stinger in the song's key, then comes back softly. */
    fun endRound(won: Boolean) {
        calm()
        play(if (won) Sfx.WIN else Sfx.LOSE)
        holdUntil = System.nanoTime() + (if (won) 2_700L else 2_300L) * 1_000_000
    }

    /** 0 = menu theme, 1+n = Pet World area n. Renders in the background if needed; the old track fades out. */
    fun music(track: Int) {
        calm()
        wantTrack = track
        ensure(track)
    }

    /** Render a track ahead of time (e.g. the next area while the player browses the map). */
    fun prepare(track: Int) {
        preparedTrack = track
        ensure(track)
    }

    private fun ensure(track: Int) {
        if (loops.containsKey(track)) return
        renderer.execute {
            if (!loops.containsKey(track)) {
                val t0 = System.nanoTime()
                ensureBank(MusicSynth.song(track).key)
                loops[track] = MusicSynth.render(track, rate)
                Log.i(TAG, "track $track rendered at $rate Hz in ${(System.nanoTime() - t0) / 1_000_000} ms")
            }
            // keep memory bounded: the menu, what is playing or wanted, and what was prepared
            loops.keys.retainAll(setOf(0, wantTrack, preparedTrack, curId))
        }
    }

    private fun ensureBank(key: Int) {
        if (banks.containsKey(key)) return
        val base = if (key == 0) null else banks[0]
        banks[key] = Array(Sfx.COUNT) { id ->
            if (base != null && !SfxSynth.tonal(id)) base[id] else SfxSynth.render(id, key, rate)
        }
    }

    // ------------------------------------------------------------ mixer (audio thread only)

    private var cur: MusicLoop? = null
    @Volatile private var curId = -1
    private var pos = 0
    private var musicGain = 0f
    private var padGain = 1f
    private var driveGain = 0f
    private var lpCoef = 1f
    private var lpY = 0f
    private var glideLevel = 0f
    private var heartCountdown = 0
    private var noiseSeed = 0x2545F491
    private val glideFilter = Svf()

    private fun coef(seconds: Float) = 1f - exp(-1f / (seconds * rate))

    private fun createTrack(): AudioTrack? {
        val minBuf = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        return try {
            val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
            val format = AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
            val b = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setBufferSizeInBytes(max(minBuf * 4, CHUNK * 8))
                .setTransferMode(AudioTrack.MODE_STREAM)
            if (Build.VERSION.SDK_INT >= 26) b.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            b.build().also {
                // start with a small buffer (low latency) and grow it only if the device underruns
                it.bufferSizeInFrames = max(minBuf / 2, CHUNK * 2)
            }
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "no audio output", e)
            null
        } catch (e: UnsupportedOperationException) {
            Log.w(TAG, "no audio output", e)
            null
        }
    }

    /** Is there anything to hear? If not for a while, the track is paused so the audio hardware can sleep. */
    private fun busy(): Boolean {
        val musicWanted = musicOn && !otherAudio && wantTrack >= 0
        val v = synchronized(voices) { voices.isNotEmpty() }
        return v || musicWanted || musicGain > 1e-4f || glideTarget > 0f || glideLevel > 1e-4f || (danger && sfxOn)
    }

    private fun loop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val track = createTrack() ?: return
        val mix = FloatArray(CHUNK)
        val out = ShortArray(CHUNK)
        var playing = false
        var quiet = 0
        var underruns = 0
        var lastCheck = 0L
        while (true) {
            if (paused || (quiet > rate * 2 && !busy())) {
                if (playing) {
                    track.pause()
                    track.flush()
                    playing = false
                }
                // our own track is silent now, so "music active" means another app's
                val now = System.nanoTime()
                if (now - lastCheck > 300_000_000L) {
                    lastCheck = now
                    otherAudio = am?.isMusicActive == true
                }
                try { Thread.sleep(10) } catch (_: InterruptedException) {}
                continue
            }
            if (!playing) {
                track.play()
                playing = true
                quiet = 0
            }
            java.util.Arrays.fill(mix, 0f)
            mixMusic(mix)
            mixVoices(mix)
            mixGlide(mix)
            for (i in 0 until CHUNK) out[i] = (softClip(mix[i]) * 32000f).toInt().coerceIn(-32767, 32767).toShort()
            track.write(out, 0, CHUNK)
            quiet = if (busy()) 0 else quiet + CHUNK
            if (track.underrunCount > underruns) {
                underruns = track.underrunCount
                track.bufferSizeInFrames = min(track.bufferCapacityInFrames, track.bufferSizeInFrames + CHUNK)
            }
        }
    }

    private fun softClip(x: Float) = if (abs(x) < 0.8f) x else (if (x > 0) 1f else -1f) * (0.8f + 0.2f * tanh((abs(x) - 0.8f) * 5f))

    private fun switchTrack() {
        val want = wantTrack
        if (want == curId) return
        val next = if (want >= 0) loops[want] else null
        if (want >= 0 && next == null) return // still rendering: keep playing the old one meanwhile
        if (musicGain > 0.01f && cur != null) return // fade out first
        cur = next
        curId = want
        pos = 0
        lpY = 0f
        bank = banks[next?.key ?: 0] ?: bank // sound effects follow the new key
    }

    private fun mixMusic(mix: FloatArray) {
        switchTrack()
        val now = System.nanoTime()
        val c = cur
        var target = if (musicOn && !otherAudio && wantTrack == curId && now >= holdUntil && c != null) MUSIC_LEVEL else 0f
        if (now < duckUntil) target *= duckDepth
        val down = coef(if (now < holdUntil) 0.06f else 0.15f)
        val up = coef(0.35f)
        val slow = coef(0.25f)
        val padTarget = if (trailing) 0.35f else 1f
        val driveTarget = if (trailing) 1f else 0f
        val lpTarget = if (danger) 1f - exp(-2f * PI.toFloat() * 900f / rate) else 1f
        val beatOn = danger && sfxOn
        for (i in 0 until CHUNK) {
            musicGain += (target - musicGain) * (if (target < musicGain) down else up)
            padGain += (padTarget - padGain) * slow
            driveGain += (driveTarget - driveGain) * slow
            lpCoef += (lpTarget - lpCoef) * slow
            if (c == null) {
                if (beatOn && --heartCountdown <= 0) heartbeat(i, rate * 60 / 110) // no music: a steady 110 bpm
                continue
            }
            val bar = pos / c.barLen
            val off = pos - bar * c.barLen
            var x = c.main[pos].toFloat()
            val pad = c.pads[c.padOfBar[bar]]
            x += pad[off] * padGain
            if (off < pad.size - c.barLen) x += c.pads[c.padOfBar[(bar + MusicSynth.BARS - 1) % MusicSynth.BARS]][c.barLen + off] * padGain
            x += c.drive[off] * driveGain
            lpY += (x / 32768f - lpY) * lpCoef
            mix[i] = lpY * musicGain
            if (beatOn && off % c.beatLen == 0) heartbeat(i, 0) // the heartbeat sits on the music's beat
            if (++pos >= c.main.size) pos = 0
        }
    }

    private fun heartbeat(at: Int, next: Int) {
        heartCountdown = next
        val d = bank?.get(Sfx.DANGER) ?: return
        add(Voice(d, 0.75f, 1f, 1, at))
    }

    private fun mixVoices(mix: FloatArray) = synchronized(voices) {
        val it = voices.iterator()
        while (it.hasNext()) {
            val v = it.next()
            val last = v.data.size - 1
            var i = min(v.delay, CHUNK)
            v.delay -= i
            while (i < CHUNK && v.pos < last) {
                val k = v.pos.toInt()
                val f = v.pos - k
                mix[i] += (v.data[k] * (1f - f) + v.data[k + 1] * f) / 32768f * v.vol * 0.9f
                v.pos += v.rate
                i++
            }
            if (v.pos >= last) it.remove()
        }
    }

    /** Wind while gliding: band-passed noise whose brightness and level follow your speed. */
    private fun mixGlide(mix: FloatArray) {
        val target = if (sfxOn) glideTarget else 0f
        if (target == 0f && glideLevel < 1e-4f) {
            glideLevel = 0f
            return
        }
        val k = coef(0.12f)
        for (i in 0 until CHUNK) {
            glideLevel += (target - glideLevel) * k
            noiseSeed = noiseSeed xor (noiseSeed shl 13)
            noiseSeed = noiseSeed xor (noiseSeed ushr 17)
            noiseSeed = noiseSeed xor (noiseSeed shl 5)
            val w = noiseSeed / 2.147e9f
            mix[i] += glideFilter.bp(w, 600f + 2400f * glideLevel, 0.6f, rate) * 0.6f * glideLevel * 0.1f
        }
    }
}
