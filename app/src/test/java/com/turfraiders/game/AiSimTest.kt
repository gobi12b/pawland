package com.turfraiders.game

import org.junit.Test

/** Headless bot-vs-bot matches: how aggressive / productive the AI is (printed for tuning). */
class AiSimTest {
    @Test
    fun botVsBotRates() {
        var kills = 0
        var caps = 0
        var minutes = 0f
        for (lv in Levels.all) for (seed in 1L..3L) {
            val e = Engine(lv, seed * 101 + lv.id)
            makeBots(e, lv.bots + 1, 20, 0, lv.skill)
            e.start()
            var t = 0f
            while (!e.over && t < 120f) { e.update(1f / 60f); t += 1f / 60f }
            kills += e.players.sumOf { it.kills }
            caps += e.players.sumOf { it.captures }
            minutes += t / 60f
        }
        println("AISIM kills/min=%.2f captures/min=%.2f over %.1f min".format(kills / minutes, caps / minutes, minutes))
    }

    @Test
    fun sharpBotCutsAStraightLineTrail() {
        val lv = Level(6, "Box", "", "", size = 40, bots = 0, par = 60f, skill = 0.9f,
            skyTop = 0, skyBottom = 0, ground = 0, groundDeco = 0, cliff = 0, deco = listOf("x")) { u, v -> kotlin.math.abs(u) < 0.85f && kotlin.math.abs(v) < 0.85f }
        var caught = 0
        for (seed in 1L..5L) {
            val e = Engine(lv, seed)
            val me = e.addPlayer(1, "You", PALETTE[0], 0)
            val bot = e.addPlayer(20, "Max", PALETTE[1], 1, Bot(seed, 0.9f))
            e.start()
            for (i in e.mask.indices) e.setOwner(i, 0)
            fun yard(p: Player, cx: Float, cy: Float) {
                for (i in e.mask.indices) {
                    val x = (i % e.gw + 0.5f) / e.res; val y = (i / e.gw + 0.5f) / e.res
                    if (e.mask[i] && Math.hypot((x - cx).toDouble(), (y - cy).toDouble()) <= Rules.SPAWN_R) e.setOwner(i, p.id)
                }
                p.x = cx; p.y = cy
            }
            yard(me, 7f, 22f); yard(bot, 20f, 15f)
            me.started = true; me.touching = true; me.angle = 0f; me.target = 0f
            me.huntGrace = 0f; me.protect = 0f; bot.protect = 0f; e.time = 30f; e.botCap = 1
            var t = 0f
            while (me.deaths == 0 && t < 8f) { me.target = 0f; me.touching = true; e.update(1f / 60f); t += 1f / 60f }
            if (me.deaths > 0 && me.lastKiller.contains("Max")) caught++
        }
        println("AISIM straight-line player caught in $caught/5 runs")
        org.junit.Assert.assertTrue("caught $caught/5", caught >= 4)
    }
}
