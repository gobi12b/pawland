package com.turfraiders.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp

/** Renders the synth offline and checks what a player would hear. */
class SynthTest {
    private val rate = 22050

    private fun ShortArray.floats() = FloatArray(size) { this[it] / 32768f }

    /** Share of the signal's energy below [hz] (two cascaded one-pole low-passes). */
    private fun lowShare(x: FloatArray, hz: Float, r: Int = rate): Float {
        val a = 1f - exp(-2f * PI.toFloat() * hz / r)
        var y1 = 0f
        var y2 = 0f
        var low = 0.0
        var all = 0.0
        for (v in x) {
            y1 += (v - y1) * a
            y2 += (y1 - y2) * a
            low += (y2 * y2).toDouble()
            all += (v * v).toDouble()
        }
        return (low / all).toFloat()
    }

    /** Goertzel power at [hz]. */
    private fun power(x: FloatArray, hz: Float): Double {
        val w = 2.0 * PI * hz / rate
        val c = 2.0 * cos(w)
        var s1 = 0.0
        var s2 = 0.0
        for (v in x) {
            val s0 = v + c * s1 - s2
            s2 = s1
            s1 = s0
        }
        return s1 * s1 + s2 * s2 - c * s1 * s2
    }

    @Test fun everySoundRendersCleanlyInEveryKey() {
        for (key in -6..5) for (id in 0 until Sfx.COUNT) {
            val d = SfxSynth.render(id, key, rate)
            assertTrue("sfx $id key $key is empty", d.size > 100)
            assertTrue("sfx $id key $key is silent", d.any { abs(it.toInt()) > 1000 })
        }
    }

    @Test fun musicalSoundsFollowTheKey() {
        val inC = SfxSynth.render(Sfx.CAPTURE, 0, rate).floats()
        val inE = SfxSynth.render(Sfx.CAPTURE, 4, rate).floats()
        // the arpeggio's first note: C5 in C, E5 in E
        assertTrue(power(inC, midi(72f)) > 4 * power(inC, midi(73f)))
        assertTrue(power(inE, midi(76f)) > power(inC, midi(76f)))
        assertTrue(power(inE, midi(73f)) < power(inE, midi(76f)))
        // pet voices are not tuned
        assertTrue(SfxSynth.render(Sfx.PET + 1, 4, rate).contentEquals(SfxSynth.render(Sfx.PET + 1, 0, rate)))
    }

    @Test fun heartbeatSurvivesAPhoneSpeaker() {
        val hb = SfxSynth.render(Sfx.DANGER, 0, rate).floats()
        // a phone speaker reproduces little below ~300 Hz: most of the heartbeat must live above that
        assertTrue("heartbeat is all sub-bass", lowShare(hb, 300f) < 0.5f)
    }

    @Test fun losingTheRoundSoundsDifferentFromLosingALife() {
        assertNotEquals(SfxSynth.render(Sfx.LOSE, 0, rate).size, SfxSynth.render(Sfx.MY_KO, 0, rate).size)
    }

    @Test fun songKeysAndIdentity() {
        assertEquals(0, MusicSynth.song(0).key)
        assertEquals(5, MusicSynth.song(1).key)   // F
        assertEquals(-5, MusicSynth.song(2).key)  // G
        assertEquals(4, MusicSynth.song(5).key)   // E
        assertEquals(-2, MusicSynth.song(6).key)  // Bb
        // every area has its own lead + groove + ambience
        val ids = (1..7).map { MusicSynth.song(it).let { s -> Triple(s.lead, s.groove, s.amb) } }
        assertEquals(ids.size, ids.toSet().size)
        assertEquals(ids.size, ids.map { it.first to it.second }.toSet().size)
    }

    @Test fun musicLoopsAreBalancedAndSeamless() {
        for (track in 0..7) {
            val t0 = System.nanoTime()
            val m = MusicSynth.render(track, rate)
            val ms = (System.nanoTime() - t0) / 1_000_000
            val x = m.main.floats()
            assertEquals(MusicSynth.BARS * m.barLen, m.main.size)
            assertEquals(m.barLen, m.drive.size)
            assertEquals(MusicSynth.BARS, m.padOfBar.size)
            val low = lowShare(x, 250f)
            println("track $track: ${m.main.size / rate}s, low-end share ${"%.2f".format(low)}, rendered in ${ms}ms")
            assertTrue("track $track is bass-heavy ($low)", low < 0.45f)
            // the loop point is continuous (notes that ring past the end were wrapped to the start)
            assertTrue("track $track clicks at the loop point", abs(m.main.last() - m.main.first()) < 3000)
        }
    }

    /** `PAWLAND_AUDIO_PREVIEW=dir ./gradlew testDebugUnitTest --tests '*SynthTest*'` writes every sound as a WAV to listen to. */
    @Test fun writePreviewWhenAsked() {
        val dir = System.getenv("PAWLAND_AUDIO_PREVIEW") ?: return
        val r = 48000
        File(dir).mkdirs()
        for (id in 0 until Sfx.COUNT) wav(File(dir, "sfx_%02d.wav".format(id)), SfxSynth.render(id, 0, r), r)
        for (track in 0..7) {
            val m = MusicSynth.render(track, r)
            val full = ShortArray(m.main.size) { i ->
                val bar = i / m.barLen
                val off = i - bar * m.barLen
                var v = m.main[i] + m.pads[m.padOfBar[bar]][off]
                val prev = m.pads[m.padOfBar[(bar + MusicSynth.BARS - 1) % MusicSynth.BARS]]
                if (off < prev.size - m.barLen) v += prev[m.barLen + off]
                v.coerceIn(-32767, 32767).toShort()
            }
            wav(File(dir, "music_$track.wav"), full, r)
            wav(File(dir, "music_${track}_drive.wav"), m.drive, r)
        }
    }

    private fun wav(f: File, d: ShortArray, r: Int) = DataOutputStream(FileOutputStream(f)).use { o ->
        fun le32(v: Int) = o.writeInt(Integer.reverseBytes(v))
        fun le16(v: Int) = o.writeShort(java.lang.Short.reverseBytes(v.toShort()).toInt())
        o.writeBytes("RIFF")
        le32(36 + d.size * 2)
        o.writeBytes("WAVEfmt ")
        le32(16)
        le16(1)
        le16(1)
        le32(r)
        le32(r * 2)
        le16(2)
        le16(16)
        o.writeBytes("data")
        le32(d.size * 2)
        for (s in d) le16(s.toInt())
    }
}
