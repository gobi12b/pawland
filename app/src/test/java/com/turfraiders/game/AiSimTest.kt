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
            makeBots(e, lv.bots + 1, 20, lv.skill)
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
        val lv = Level(
            6, "Box", "", "", size = 40, bots = 0, par = 60f, skill = 0.9f,
            skyTop = 0, skyBottom = 0, ground = 0, groundDeco = 0, cliff = 0, deco = listOf("x"),
        ) { u, v ->
            kotlin.math.abs(u) < 0.85f && kotlin.math.abs(v) < 0.85f
        }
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

    /** Results of [playerStyle]: per-minute rates over all matches. */
    data class Duel(val caughtPerMin: Float, val killsPerMin: Float, val firstKill: Float, val huntsPerMin: Float, val minutes: Float)

    /**
     * A scripted, player-like human: medium loops out of the yard (out 1.6 s, across 1.4 s, home),
     * and it goes for any bot trail within 5u. Returns how often the bots catch it and vice versa.
     */
    private fun playerStyle(levels: List<Int>, seeds: LongRange, secs: Float = 120f): Duel {
        Bot.Stats.reset()
        var playerKills = 0
        var playerDeaths = 0
        var minutes = 0f
        var firstSum = 0f
        var matches = 0
        for (id in levels) for (seed in seeds) {
            val lv = Levels.get(id)
            val e = Engine(lv, seed * 7 + id)
            val me = e.addPlayer(1, "You", PALETTE[0], 0)
            me.lives = 99
            makeBots(e, lv.bots, 20, lv.skill)
            e.start()
            me.started = true
            var t = 0f
            var phaseStart = 0f
            var heading = 0f
            var first = secs
            val dt = 1f / 60f
            while (!e.over && t < secs) {
                if (!me.alive) { e.update(dt); t += dt; continue }
                me.touching = true
                me.target = scriptedTarget(e, me, t - phaseStart, heading)
                if (!me.trailing && t - phaseStart > 4.5f) { phaseStart = t; heading = (t * 1.7f) % 6.283f }
                val before = me.deaths
                e.update(dt); t += dt
                if (me.deaths > before) {
                    if (first == secs) first = t
                    val k = e.players.firstOrNull { it.brain != null && me.lastKiller.contains(it.name) }?.brain
                    if (k != null && k.preyId == me.id && k.mode in Bot.HUNT..Bot.SHADOW && k.mode != Bot.ENCIRCLE) Bot.Stats.interceptKills++
                }
            }
            playerKills += me.kills
            playerDeaths += me.deaths
            minutes += t / 60f
            firstSum += first
            matches++
        }
        return Duel(playerDeaths / minutes, playerKills / minutes, firstSum / matches, Bot.Stats.huntsOnHuman / minutes, minutes)
    }

    private fun scriptedTarget(e: Engine, me: Player, ph: Float, heading: Float): Float {
        var best = 99f; var tx = 0f; var ty = 0f
        for (b in e.players) if (b !== me && b.alive && b.trailing) {
            var k = 0
            while (k < b.trailCells.size) {
                val cx = (b.trailCells[k] % e.gw + 0.5f) / e.res; val cy = (b.trailCells[k] / e.gw + 0.5f) / e.res
                val d = Math.hypot((cx - me.x).toDouble(), (cy - me.y).toDouble()).toFloat()
                if (d < best) { best = d; tx = cx; ty = cy }
                k += 4
            }
        }
        if (best < 5f) return kotlin.math.atan2(ty - me.y, tx - me.x)
        return when {
            !me.trailing && ph > 4.5f -> heading
            ph < 1.6f -> heading
            ph < 3f -> heading + 1.571f
            else -> kotlin.math.atan2(me.exitY - me.y, me.exitX - me.x)
        }
    }

    @Test
    fun playerStyleMatches() {
        for (id in 3..6) {
            val d = playerStyle(listOf(id), 1L..3L)
            println("AISIM area ${id + 1}: player caught/min=%.2f  bots caught by player/min=%.2f  first kill at %.0fs  hunts-on-player/min=%.2f"
                .format(d.caughtPerMin, d.killsPerMin, d.firstKill, d.huntsPerMin))
        }
        val all = playerStyle((3..6).toList(), 1L..3L)
        val s = Bot.Stats
        println(
            (
                "AISIM areas 4-7: player caught/min=%.2f  bots caught by player/min=%.2f  first kill at %.0fs  " +
                    "hunts/min=%.2f  intercepts %d/%d  avg bot excursion=%.2fs  avg bot trail=%.1fu"
                ).format(
                all.caughtPerMin, all.killsPerMin, all.firstKill, all.huntsPerMin, s.interceptKills, s.huntsOnHuman,
                s.excursionTime / maxOf(1, s.excursions),
                s.trailCells.toFloat() / maxOf(1, s.excursions) / (Rules.TRAIL_R * 2 * Rules.RES * Rules.RES),
            ),
        )
    }

    private fun box(id: Int) = Level(id, "Box", "", "", size = 40, bots = 0, par = 60f, skill = 0.7f,
        skyTop = 0, skyBottom = 0, ground = 0, groundDeco = 0, cliff = 0, deco = listOf("x")) { u, v ->
        kotlin.math.abs(u) < 0.85f && kotlin.math.abs(v) < 0.85f
    }

    @Test
    fun botRaidsAreBigEnoughToCatch() {
        Bot.Stats.reset()
        var far = 0f
        for (seed in 1L..3L) {
            val e = Engine(box(4), seed)
            val bot = e.addPlayer(20, "Max", PALETTE[1], 1, Bot(seed, 0.7f))
            e.start()
            e.botCap = 1
            val hx = bot.x; val hy = bot.y
            var t = 0f
            while (t < 20f) {
                e.update(1f / 60f); t += 1f / 60f
                if (bot.trailing) far = maxOf(far, Math.hypot((bot.x - hx).toDouble(), (bot.y - hy).toDouble()).toFloat())
            }
        }
        val s = Bot.Stats
        val trailU = s.trailCells.toFloat() / maxOf(1, s.excursions) / (Rules.TRAIL_R * 2 * Rules.RES * Rules.RES)
        println("AISIM raid: farthest %.1fu, avg trail %.1fu, avg excursion %.2fs".format(far, trailU, s.excursionTime / maxOf(1, s.excursions)))
        org.junit.Assert.assertTrue("goes $far u out", far >= 5f)
        org.junit.Assert.assertTrue("trail $trailU u", trailU >= 10f)
    }

    @Test
    fun botGoesForThePlayerOverOtherTargets() {
        val e = Engine(box(4), 3)
        val me = e.addPlayer(1, "You", PALETTE[0], 0)
        val bot = e.addPlayer(20, "Max", PALETTE[1], 1, Bot(9, 0.8f))
        val other = e.addPlayer(21, "Luna", PALETTE[2], 2, Bot(10, 0.5f))
        e.start()
        e.botCap = 2
        for (i in e.mask.indices) { e.setOwner(i, 0); e.setTrail(i, 0) }
        for (p in e.players) p.trailCells.clear()
        fun yard(p: Player, cx: Float, cy: Float) {
            for (i in e.mask.indices) { val x = (i % e.gw + 0.5f) / e.res; val y = (i / e.gw + 0.5f) / e.res
                if (e.mask[i] && Math.hypot((x - cx).toDouble(), (y - cy).toDouble()) <= Rules.SPAWN_R) e.setOwner(i, p.id) }
            p.x = cx; p.y = cy
        }
        fun line(p: Player, x0: Float, x1: Float, y: Float) {
            var x = x0
            while (x <= x1) {
                val i = e.cellAt(x, y)
                if (e.trail[i].toInt() == 0 && e.owner[i].toInt() != p.id) { e.setTrail(i, p.id); p.trailCells.add(i) }
                x += 0.25f
            }
            p.x = x1; p.y = y; p.trailing = true; p.angle = 0f
        }
        yard(bot, 20f, 20f); yard(me, 6f, 32f); yard(other, 34f, 32f)
        line(other, 14f, 24f, 15f)   // a rival bot's trail, slightly closer
        line(me, 14f, 24f, 26f)      // your trail, a bit farther
        me.huntGrace = 0f; me.protect = 0f; other.protect = 0f; e.time = 30f
        var t = 0f
        while (t < 1.2f) { bot.brain!!.think(e, bot, 0.05f); t += 0.05f }
        org.junit.Assert.assertEquals(Bot.HUNT, bot.brain!!.mode)
        org.junit.Assert.assertEquals(me.id, bot.brain!!.preyId)
    }
}
