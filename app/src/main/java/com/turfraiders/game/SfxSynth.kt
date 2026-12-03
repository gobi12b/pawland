package com.turfraiders.game

import kotlin.random.Random

/**
 * Sound-effect recipes. Each category has its own timbre so sounds don't blur into each other or into the music:
 *  - rewards: bells (capture, caught, star, gold, win)
 *  - UI and cues: wood (click, countdown, leaving home)
 *  - setbacks: soft plucks falling (KO, your KO, lose)
 *  - movement: airy noise (whoosh, zoom)
 *  - pets: formant-shaped voices
 * Musical sounds take a [key] offset in semitones so they are always in the key of the music playing.
 */
internal object SfxSynth {
    /** Sounds whose notes follow the music's key (the rest are unpitched or pet voices). */
    fun tonal(id: Int) = id in TONAL

    private val TONAL = setOf(
        Sfx.CAPTURE, Sfx.CAUGHT, Sfx.KO, Sfx.MY_KO, Sfx.CHIME, Sfx.WIN, Sfx.LOSE, Sfx.COUNTDOWN, Sfx.GO, Sfx.STAR,
        Sfx.LEAVE_HOME, Sfx.POP, Sfx.ZOOM, Sfx.BUBBLE, Sfx.YARN, Sfx.GOLD,
    )

    fun render(id: Int, key: Int, rate: Int): ShortArray {
        val k = key.toFloat()
        return when {
            id >= Sfx.PET && id < Sfx.PET + 8 -> pet(id - Sfx.PET, rate)
            id in REWARDS -> reward(id, k, rate)
            id in CUES -> cue(id, k, rate)
            else -> other(id, k, rate)
        }
    }

    private val REWARDS = setOf(Sfx.CAPTURE, Sfx.CAUGHT, Sfx.CHIME, Sfx.WIN, Sfx.STAR, Sfx.GOLD, Sfx.GO)
    private val CUES = setOf(Sfx.CLICK, Sfx.COUNTDOWN, Sfx.LEAVE_HOME, Sfx.KO, Sfx.MY_KO, Sfx.LOSE, Sfx.DANGER)

    private fun reward(id: Int, k: Float, rate: Int): ShortArray = when (id) {
        Sfx.CAPTURE -> Buf(rate, 0.8f).apply {
            listOf(72f, 76f, 79f, 84f).forEachIndexed { i, m -> bell(i * 0.06f, midi(m + k), 0.6f, 1f - i * 0.1f, 7f) }
        }.toShorts(0.55f)
        Sfx.CAUGHT -> Buf(rate, 0.7f).apply {
            sweep(0f, 300f, 1200f, 0.08f, 0.6f)
            bell(0.06f, midi(84f + k), 0.5f, 1f, 8f)
            bell(0.14f, midi(88f + k), 0.5f, 0.9f, 8f)
            bell(0.14f, midi(79f + k), 0.5f, 0.4f, 8f)
        }.toShorts(0.6f)
        Sfx.CHIME -> Buf(rate, 0.6f).apply {
            listOf(79f, 84f, 86f, 88f, 91f, 96f).forEachIndexed { i, m -> bell(i * 0.035f, midi(m + k), 0.35f, 0.8f, 12f) }
        }.toShorts(0.5f)
        Sfx.WIN -> Buf(rate, 2.6f).apply {
            // ta-da: a quick brassy pickup, a rising arpeggio, then the full chord ringing out with a sparkle on top
            for (m in listOf(67f, 72f, 76f)) square(0f, midi(m + k), 0.1f, 0.25f)
            for (m in listOf(67f, 72f, 76f, 79f)) square(0.16f, midi(m + k), 0.7f, 0.3f)
            listOf(72f, 76f, 79f, 84f).forEachIndexed { i, m -> bell(0.16f + i * 0.1f, midi(m + k), 1f, 0.8f, 3f) }
            for (m in listOf(60f, 72f, 76f, 79f, 84f, 88f)) bell(0.6f, midi(m + k), 1.9f, 0.5f, 1.6f)
            listOf(91f, 96f, 100f, 103f).forEachIndexed { i, m -> bell(0.75f + i * 0.07f, midi(m + k), 0.6f, 0.25f, 6f) }
        }.toShorts(0.65f)
        Sfx.STAR -> Buf(rate, 0.6f).apply {
            bell(0f, midi(84f + k), 0.6f, 1f, 6f)
            bell(0.04f, midi(91f + k), 0.5f, 0.5f, 8f)
        }.toShorts(0.5f)
        Sfx.GOLD -> Buf(rate, 1.2f).apply {
            listOf(76f, 79f, 84f, 88f).forEachIndexed { i, m -> bell(i * 0.08f, midi(m + k), 0.7f, 0.8f, 4f) }
            for (m in listOf(84f, 88f, 91f)) bell(0.4f, midi(m + k), 0.8f, 0.5f, 3f)
            listOf(96f, 100f, 103f, 108f).forEachIndexed { i, m -> bell(0.45f + i * 0.05f, midi(m + k), 0.4f, 0.18f, 8f) }
        }.toShorts(0.6f)
        else -> Buf(rate, 0.6f).apply { // GO: a bright open fifth with a wood accent
            bell(0f, midi(88f + k), 0.6f, 1f, 6f)
            bell(0f, midi(81f + k), 0.6f, 0.5f, 6f)
            wood(0f, midi(81f + k), 0.5f)
        }.toShorts(0.55f)
    }

    private fun cue(id: Int, k: Float, rate: Int): ShortArray = when (id) {
        Sfx.CLICK -> Buf(rate, 0.1f).apply { wood(0f, 1250f, 1f) }.toShorts(0.3f)
        Sfx.COUNTDOWN -> Buf(rate, 0.25f).apply {
            wood(0f, midi(81f + k), 1f)
            bell(0f, midi(81f + k), 0.25f, 0.35f, 14f)
        }.toShorts(0.45f)
        Sfx.LEAVE_HOME -> Buf(rate, 0.3f).apply { // a rising "tick-tock": you are out of your yard now
            wood(0f, midi(79f + k), 0.8f)
            wood(0.09f, midi(84f + k), 1f)
        }.toShorts(0.45f)
        Sfx.KO -> Buf(rate, 0.5f).apply { // a rival was caught nearby: a small falling pluck
            pluck(0f, midi(76f + k), 0.4f, 1f, 9f)
            pluck(0.08f, midi(71f + k), 0.4f, 0.8f, 9f)
        }.toShorts(0.35f)
        Sfx.MY_KO -> Buf(rate, 1.3f).apply { // you got caught: gentle, falling, not punishing
            listOf(76f, 72f, 69f, 64f).forEachIndexed { i, m -> bell(i * 0.18f, midi(m + k), 0.8f, 1f, 4f) }
        }.toShorts(0.55f)
        Sfx.LOSE -> Buf(rate, 2.2f).apply { // the round is over: three slow falling notes and a low "bwomp"
            listOf(79f, 76f, 72f).forEachIndexed { i, m -> pluck(i * 0.3f, midi(m + k), 0.9f, 1f, 3f) }
            voice(0.95f, midi(55f + k), midi(43f + k), 0.9f, 1.2f, 4f, Vowel(500f, 900f), Vowel(350f, 700f))
            bass(0.95f, midi(48f + k), 1.1f, 0.5f)
        }.toShorts(0.6f)
        else -> danger(rate)
    }

    /**
     * Heartbeat "lub-dub". The sub thump alone vanishes on a phone speaker, so each beat also has a
     * 150–220 Hz body (the ear fills in the missing low fundamental) and a short knock around 1.2 kHz.
     */
    private fun danger(rate: Int): ShortArray = Buf(rate, 0.42f).apply {
        val rng = Random(Sfx.DANGER)
        for ((t, v) in listOf(0f to 1f, 0.16f to 0.75f)) {
            sweep(t, 110f, 55f, 0.12f, v * 0.35f)
            partials(t, 220f, 0.15f, v, floatArrayOf(1f, 1.5f, 2f, 3f), floatArrayOf(1f, 0.8f, 0.6f, 0.3f), floatArrayOf(26f, 30f, 36f, 45f), 0.002f)
            partials(t, 1100f, 0.04f, v * 0.3f, floatArrayOf(1f, 1.5f), floatArrayOf(1f, 0.5f), floatArrayOf(120f, 160f), 0.0005f)
            noise(t, 0.025f, v * 0.2f, rng, 120f, 1000f, 0.8f)
        }
    }.toShorts(0.32f)

    private fun other(id: Int, k: Float, rate: Int): ShortArray {
        val rng = Random(id)
        return when (id) {
            Sfx.POP -> Buf(rate, 0.7f).apply { // rubbery pop, then a bright happy sparkle
                sweep(0f, 260f, 90f, 0.12f, 1f)
                noise(0f, 0.08f, 0.5f, rng, 45f)
                listOf(79f, 84f, 88f, 91f).forEachIndexed { i, m -> bell(0.08f + i * 0.05f, midi(m + k), 0.4f, 0.7f, 9f) }
            }.toShorts(0.6f)
            Sfx.ZOOM -> Buf(rate, 0.6f).apply { // bone zoomies: an airy riser
                noiseSweep(0f, 500f, 4500f, 0.4f, 1.2f, rng)
                sweep(0f, 300f, 1400f, 0.35f, 0.5f)
                bell(0.3f, midi(88f + k), 0.3f, 0.5f, 10f)
            }.toShorts(0.5f)
            Sfx.BUBBLE -> Buf(rate, 0.7f).apply {
                listOf(0f, 0.12f, 0.22f).forEachIndexed { i, t -> sweep(t, 380f + i * 120f, 900f + i * 200f, 0.1f, 0.7f) }
                bell(0.35f, midi(84f + k), 0.35f, 0.4f, 8f)
            }.toShorts(0.5f)
            Sfx.YARN -> Buf(rate, 0.7f).apply {
                listOf(72f, 76f, 79f, 76f, 81f).forEachIndexed { i, m -> pluck(i * 0.09f, midi(m + k), 0.3f, 0.5f, 10f) }
            }.toShorts(0.45f)
            Sfx.BOOP -> Buf(rate, 0.3f).apply {
                sweep(0f, 520f, 300f, 0.16f, 0.9f)
                bell(0.02f, midi(76f), 0.25f, 0.3f, 14f)
            }.toShorts(0.4f)
            Sfx.WHOOSH -> Buf(rate, 0.5f).apply { // close call: air rushing past
                noiseSweep(0f, 400f, 3200f, 0.45f, 1.4f, rng)
                noise(0f, 0.45f, 0.15f, rng, 6f, 6000f, 1f, 0.08f)
            }.toShorts(0.45f)
            else -> ShortArray(2)
        }
    }

    private val EE = Vowel(300f, 2300f)
    private val AH = Vowel(800f, 1300f)
    private val OW = Vowel(500f, 900f)
    private val UH = Vowel(550f, 1000f)
    private val OI = Vowel(450f, 1100f)
    private val MM = Vowel(250f, 900f)

    private fun pet(species: Int, rate: Int): ShortArray {
        val rng = Random(Sfx.PET + species)
        return when (species) {
            0 -> Buf(rate, 0.5f).apply { // bunny: boing
                voice(0f, 220f, 620f, 0.12f, 0.7f, 0f, OW, OI)
                voice(0.1f, 620f, 300f, 0.3f, 0.6f, 18f, OI, EE)
            }.toShorts(0.45f)
            1 -> Buf(rate, 0.55f).apply { // kitty: mee-ow
                voice(0f, 480f, 760f, 0.18f, 0.6f, 4f, EE, AH)
                voice(0.17f, 760f, 430f, 0.3f, 0.6f, 4f, AH, OW)
            }.toShorts(0.42f)
            2 -> Buf(rate, 0.6f).apply { // puppy: woof woof
                for (i in 0..1) {
                    voice(i * 0.24f, 340f, 170f, 0.16f, 0.9f, 0f, UH, OW)
                    noise(i * 0.24f, 0.06f, 0.3f, rng, 40f, 1200f, 0.8f)
                }
            }.toShorts(0.5f)
            3 -> Buf(rate, 0.4f).apply { // fox: yip yip
                for (i in 0..1) voice(i * 0.15f, 900f, 1500f, 0.09f, 0.7f, 0f, Vowel(900f, 1800f), Vowel(700f, 2000f))
            }.toShorts(0.4f)
            4 -> Buf(rate, 0.6f).apply { // panda: munch munch + content hum
                for (i in 0..2) noise(i * 0.13f, 0.07f, 0.6f, rng, 45f, 900f, 1.2f)
                voice(0.32f, 180f, 160f, 0.25f, 0.6f, 3f, MM, MM)
            }.toShorts(0.45f)
            5 -> Buf(rate, 0.55f).apply { // piggy: oink oink, nasal
                for (i in 0..1) voice(i * 0.22f, 260f, 180f, 0.16f, 0.8f, 22f, Vowel(400f, 1400f), Vowel(450f, 1200f))
            }.toShorts(0.45f)
            6 -> Buf(rate, 0.35f).apply { // chick: cheep cheep
                for (i in 0..1) sweep(i * 0.13f, 2600f, 3600f, 0.07f, 0.6f)
            }.toShorts(0.35f)
            else -> Buf(rate, 0.55f).apply { // frog: ribbit
                for (i in 0..1) for (j in 0..3) voice(i * 0.22f + j * 0.03f, 260f, 230f, 0.025f, 0.8f, 0f, Vowel(400f, 1100f), Vowel(400f, 1100f))
            }.toShorts(0.45f)
        }
    }
}
