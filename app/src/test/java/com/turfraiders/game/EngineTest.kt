package com.turfraiders.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

class EngineTest {
    @Test
    fun botsPlayEveryLevel() {
        for (lv in Levels.all) {
            val e = Engine(lv, 42)
            makeBots(e, lv.bots + 2, 20, lv.skill)
            e.start()
            var t = 0f
            val t0 = System.nanoTime()
            var peak = 0
            while (!e.over) {
                e.update(1f / 60f); t += 1f / 60f; check(t < 200f)
                peak = maxOf(peak, e.players.sumOf { it.cells })
            }
            val ms = (System.nanoTime() - t0) / 1e6 / (t * 60)
            for (p in e.players) assertEquals(e.owner.count { it.toInt() == p.id }, e.counts[p.id])
            for (i in e.owner.indices) if (!e.mask[i]) assertEquals(0, e.owner[i].toInt())
            val total = e.players.sumOf { it.cells }
            println(
                "%-20s land=%5d claimed=%2d%% (peak %2d%%) kills=%2d  %.2f ms/tick".format(
                    lv.name, e.landCells, total * 100 / e.landCells, peak * 100 / e.landCells, e.players.sumOf { it.kills }, ms,
                ),
            )
            // caught bots only return when there's a big open patch, so judge the match by its peak
            assertTrue("${lv.name}: bots should claim land (peak ${peak * 100 / e.landCells}%)", peak > e.landCells / 10)
        }
    }

    @Test
    fun humanIsOutAfterKo() {
        val e = Engine(Levels.get(0), 1)
        val me = e.addPlayer(1, "me", PALETTE[0], 0)
        makeBots(e, 2, 20, 0.5f)
        e.start()
        e.ko(me, e.player(20), "test")
        e.update(0.016f)
        assertTrue(me.out)
        assertTrue(e.over)
    }

    @Test
    fun snapshotRoundTrip() {
        val lv = Levels.get(3)
        val host = Engine(lv, 7)
        makeBots(host, 6, 20, 0.6f)
        host.trackDirty = true
        host.start()
        val mirror = Engine(lv)
        fun sync(full: Boolean) {
            val bos = ByteArrayOutputStream()
            DataOutputStream(bos).use { Wire.write(host, it, full) }
            Wire.read(mirror, DataInputStream(bos.toByteArray().inputStream()))
            host.clearDirty()
        }
        sync(true)
        repeat(60 * 40) { k ->
            host.update(1f / 60f)
            if (k % 2 == 0) sync(false)
        }
        sync(false)
        assertTrue(host.owner.contentEquals(mirror.owner))
        assertTrue(host.trail.contentEquals(mirror.trail))
        assertEquals(host.players.size, mirror.players.size)
    }

    @Test
    fun livesRespawnKeepingHalfTheLand() {
        val e = Engine(Levels.get(0), 3)
        val me = e.addPlayer(1, "You", PALETTE[0], 0)
        me.lives = 3
        makeBots(e, 2, 20, 0.5f)
        e.start()
        val before = e.counts[1]
        e.ko(me, e.player(20), "test")
        assertTrue(!me.out)
        assertEquals(2, me.lives)
        val kept = e.counts[1]
        assertTrue("kept $kept of $before", kept in before / 2 - 1..before / 2 + 1)
        repeat(4 * 60) { e.update(1f / 60f) }
        assertTrue(me.alive)
        assertTrue(!e.over)
        // last life: out for good
        e.ko(me, null, ""); repeat(4 * 60) { e.update(1f / 60f) }
        e.ko(me, null, ""); e.update(0.016f)
        assertTrue(me.out)
        assertTrue(e.over)
    }

    @Test
    fun countdownFreezesEverything() {
        val e = Engine(Levels.get(2), 5)
        makeBots(e, 3, 20, 0.5f)
        e.start()
        e.startDelay = Rules.COUNTDOWN
        val xs = e.players.map { it.x }
        repeat(60) { e.update(1f / 60f) }
        assertEquals(xs, e.players.map { it.x })
        assertEquals(Rules.MATCH_TIME, e.timeLeft, 0f)
        repeat(60) { e.update(1f / 60f) }
        assertTrue(e.players.map { it.x } != xs)
    }

    @Test
    fun gentleStartOnFirstArea() {
        val e = Engine(Levels.get(0), 11)
        val me = e.addPlayer(1, "You", PALETTE[0], 0)
        makeBots(e, 3, 20, 0.5f)
        e.start()
        for (b in e.players) if (b !== me) assertTrue(Math.hypot((b.x - me.x).toDouble(), (b.y - me.y).toDouble()) >= Rules.HUMAN_SPAWN_GAP)
        assertEquals(Rules.SPAWN_PROTECT_EASY, me.protect, 0f)
        me.protect = 0f
        assertTrue(!Bot.huntAllowed(e, me))     // hunt delay
        e.time = 30f
        assertTrue(!Bot.huntAllowed(e, me))     // no captures yet on L1
        me.captures = 1
        assertTrue(!Bot.huntAllowed(e, me))     // fresh-spawn hunt grace
        me.huntGrace = 0f
        assertTrue(Bot.huntAllowed(e, me))
    }

    @Test
    fun youGrammar() {
        val e = Engine(Levels.get(0), 2)
        val me = e.addPlayer(1, "You", PALETTE[0], 0)
        val d = e.addPlayer(2, "Luna", PALETTE[1], 1, Bot(1, 0.5f))
        e.start()
        e.ko(me, d, "${d.name} caught ${me.obj()}")
        assertEquals("Luna caught you", e.feed.last().text)
        assertEquals("Caught by Luna", me.lastKiller)
        assertEquals(1, e.feed.last().victim)
    }

    @Test
    fun soloWaitsForFirstTouch() {
        val e = Engine(Levels.get(1), 9)
        val me = e.addPlayer(1, "You", PALETTE[0], 0)
        makeBots(e, 3, 20, 0.5f)
        e.waitForStart = true
        e.start()
        val xs = e.players.map { it.x }
        repeat(120) { e.update(1f / 60f) }
        assertEquals(xs, e.players.map { it.x })      // nobody moves, clock paused
        assertEquals(Rules.MATCH_TIME, e.timeLeft, 0f)
        me.target = 0f
        repeat(60) { e.update(1f / 60f) }
        assertTrue(me.started)
        assertTrue(e.players.map { it.x } != xs)
    }

    @Test
    fun catchingTakesOverTheYard() {
        val e = Engine(Levels.get(2), 4)
        makeBots(e, 2, 20, 0.5f)
        e.start()
        val a = e.player(20)!!
        val b = e.player(21)!!
        val total = e.counts[20] + e.counts[21]
        e.ko(b, a, "", inherit = true)
        assertEquals(0, e.counts[21])
        assertEquals(total, e.counts[20])
    }

    private fun noseToNose(gentle: Boolean): Pair<Engine, Player> {
        val e = Engine(Levels.get(0), 21)
        val me = e.addPlayer(1, "You", PALETTE[0], 0)
        val bot = e.addPlayer(20, "Max", PALETTE[1], 1, Bot(3, 0.5f))
        e.gentleBumps = gentle
        e.start()
        // find open ground away from everyone's yard
        var spot = -1
        for (i in e.mask.indices) {
            val x = (i % e.gw + 0.5f) / e.res
            val y = (i / e.gw + 0.5f) / e.res
            if (e.mask[i] && e.owner[i].toInt() == 0 && e.insideMap(x - 2f, y) && e.insideMap(x + 2f, y) &&
                e.owner[e.cellAt(x + 0.4f, y)].toInt() == 0 && e.owner[e.cellAt(x - 0.4f, y)].toInt() == 0) { spot = i; break }
        }
        val x = (spot % e.gw + 0.5f) / e.res
        val y = (spot / e.gw + 0.5f) / e.res
        me.x = x - 0.2f; me.y = y; me.angle = 0f; me.target = 0f; me.protect = 0f; me.started = true
        bot.x = x + 0.2f; bot.y = y; bot.angle = Math.PI.toFloat(); bot.protect = 0f
        e.update(1f / 60f)
        return e to me
    }

    @Test
    fun easyAreasBounceNoseBumps() {
        val (e, me) = noseToNose(gentle = true)
        assertTrue(me.alive)
        assertTrue(e.player(20)!!.alive)
        assertTrue(e.fx.any { it.type == FxType.BUMP })
        val (hard, me2) = noseToNose(gentle = false)
        assertTrue(!me2.alive)                      // original rule: both caught
        assertTrue(hard.fx.none { it.type == FxType.BUMP })
    }

    @Test
    fun youOnlyMoveWhileHolding() {
        val e = Engine(Levels.get(1), 31)
        val me = e.addPlayer(1, "You", PALETTE[0], 0)
        e.start()
        me.target = 0f; me.touching = true
        e.update(1f / 60f)
        me.touching = false // finger lifted inside the yard
        val x0 = me.x; val y0 = me.y
        repeat(60) { e.update(1f / 60f) }
        assertEquals(x0, me.x, 1e-4f); assertEquals(y0, me.y, 1e-4f)
        // outside the yard it stops too
        me.touching = true
        repeat(80) { e.update(1f / 60f) }
        assertTrue(me.trailing)
        me.touching = false
        val x1 = me.x; val y1 = me.y
        repeat(30) { e.update(1f / 60f) }
        assertEquals(x1, me.x, 1e-4f); assertEquals(y1, me.y, 1e-4f)
    }

    @Test
    fun respawnWaitsForTouchWithShield() {
        val e = Engine(Levels.get(0), 8)
        val me = e.addPlayer(1, "You", PALETTE[0], 0)
        me.lives = 3
        e.start()
        me.target = 0f
        e.update(1f / 60f)
        e.ko(me, null, "")
        repeat(4 * 60) { e.update(1f / 60f) }
        assertTrue(me.alive)
        assertTrue(!me.started)
        assertEquals(Rules.RESPAWN_SHIELD, me.protect, 0.01f)
        val x0 = me.x
        repeat(30) { e.update(1f / 60f) }
        assertEquals(x0, me.x, 1e-4f) // no old heading carried over
    }

    @Test
    fun yardsSpawnFarApart() {
        for (id in 0..2) {
            val lv = Levels.get(id)
            val e = Engine(lv, 100L + id)
            e.addPlayer(1, "You", PALETTE[0], 0)
            makeBots(e, lv.bots, 20, lv.skill)
            e.start()
            for (a in e.players) for (b in e.players) if (a !== b)
                assertTrue("${lv.name}: ${a.name}/${b.name}", Math.hypot((a.x - b.x).toDouble(), (a.y - b.y).toDouble()) >= Rules.YARD_GAP - 1e-3)
        }
    }

    @Test
    fun noInstantWinAtTheOldGoal() {
        val e = Engine(Levels.get(0), 4)
        val me = e.addPlayer(1, "You", PALETTE[0], 0)
        e.fullCapture = true; e.timed = false
        e.start()
        var n = 0
        for (i in e.mask.indices) if (e.mask[i] && n < e.landCells * 0.6f) { e.setOwner(i, 1); n++ }
        repeat(30) { e.update(1f / 60f) }
        assertTrue(!e.over)                       // 60% is no longer a win
        assertTrue(me.alive)
    }

    @Test
    fun claimingTheWholeMapCompletesIt() {
        val e = Engine(Levels.get(0), 4)
        val me = e.addPlayer(1, "You", PALETTE[0], 0)
        e.fullCapture = true; e.timed = false
        e.start()
        var n = 0
        for (i in e.mask.indices) if (e.mask[i] && n < e.landCells * 0.995f) { e.setOwner(i, 1); n++ }
        e.update(1f / 60f)
        assertTrue(e.over)
        assertEquals(1, e.winnerId)
        assertEquals(e.landCells, e.counts[1])   // the last slivers are swept up
        assertTrue(e.fx.any { it.type == FxType.CAPTURE && it.who == 1 })
    }

    @Test
    fun soloHasNoClock() {
        val e = Engine(Levels.get(0), 4)
        e.addPlayer(1, "You", PALETTE[0], 0)
        e.fullCapture = true; e.timed = false
        e.start()
        repeat((Rules.MATCH_TIME * 60 + 120).toInt()) { e.update(1f / 60f) }
        assertTrue(!e.over)
    }

    @Test
    fun caughtRivalWithNoRoomIsEliminated() {
        val e = Engine(Levels.get(4), 6)
        val me = e.addPlayer(1, "You", PALETTE[0], 0)
        val bot = e.addPlayer(20, "Max", PALETTE[1], 1, Bot(1, 0.5f))
        e.start()
        // you own everything except the rival's own yard: there's nowhere left to respawn
        for (i in e.mask.indices) if (e.mask[i] && e.owner[i].toInt() == 0) e.setOwner(i, 1)
        e.ko(bot, me, "")
        repeat(7 * 60) { e.update(1f / 60f) } // the spawner looks every 2 s
        assertTrue(!bot.alive)
        assertTrue(bot.out)
    }

    @Test
    fun wallSlideNeverSticksInCorners() {
        // Duck Pond: push straight into the pond and the outer shore from many spots
        val e = Engine(Levels.get(2), 2)
        val me = e.addPlayer(1, "You", PALETTE[0], 0)
        e.start()
        me.started = true; me.touching = true
        var tested = 0
        for (i in e.mask.indices step 7) {
            if (!e.mask[i]) continue
            val x = (i % e.gw + 0.5f) / e.res
            val y = (i / e.gw + 0.5f) / e.res
            // find the closest wall direction
            var wall = Float.NaN
            for (k in 0 until 16) {
                val a = (k * Math.PI / 8).toFloat()
                if (!e.insideMap(x + kotlin.math.cos(a) * 0.4f, y + kotlin.math.sin(a) * 0.4f)) { wall = a; break }
            }
            if (wall.isNaN()) continue
            me.x = x; me.y = y; me.alive = true; me.protect = 99f; me.touching = true; me.started = true; me.railLoop = -1
            me.angle = wall; me.target = wall // keep pushing into the wall
            var moved = 0.0
            repeat(30) {
                val px = me.x; val py = me.y
                e.update(1f / 60f)
                moved += Math.hypot((me.x - px).toDouble(), (me.y - py).toDouble())
                me.target = wall; me.angle = wall; me.touching = true; me.started = true // finger held
            }
            assertTrue("stuck at $x,$y", moved > 0.5)
            if (++tested >= 60) break
        }
        assertTrue(tested > 20)
    }

    @Test
    fun catchingAlsoTakesTheTrail() {
        val e = Engine(Levels.get(2), 12)
        makeBots(e, 2, 20, 0.5f)
        e.start()
        val a = e.player(20)!!
        val b = e.player(21)!!
        // fake a trail for b on neutral ground
        var cells = 0
        for (i in e.mask.indices) if (e.mask[i] && e.owner[i].toInt() == 0 && e.trail[i].toInt() == 0 && cells < 20) {
            e.setTrail(i, b.id); b.trailCells.add(i); cells++
        }
        val before = e.counts[a.id] + e.counts[b.id]
        e.ko(b, a, "", inherit = true)
        assertEquals(before + cells, e.counts[a.id])
    }

    @Test
    fun tightTurns() {
        val e = Engine(Levels.get(4), 3)
        val me = e.addPlayer(1, "You", PALETTE[0], 0)
        e.start()
        me.started = true; me.touching = true
        me.x = e.worldSize / 2; me.y = e.worldSize / 2; me.angle = 0f; me.target = Math.PI.toFloat()
        var t = 0f
        var minX = me.x; var maxY = me.y; var minY = me.y
        while (abs(wrapAngle(me.angle - Math.PI.toFloat())) > 0.02f && t < 1f) {
            e.update(1f / 120f); t += 1f / 120f
            minX = minOf(minX, me.x); maxY = maxOf(maxY, me.y); minY = minOf(minY, me.y)
        }
        assertTrue("180 turn took $t s", t <= 0.35f)
        assertTrue("turn circle ${maxY - minY}", maxY - minY <= 1f)
    }

    @Test
    fun edgeGlideIsFastAndFollowsInput() {
        // a square map with straight edges
        val square = Level(99, "Box", "", "", size = 40, bots = 0, par = 60f, skill = 0.5f,
            skyTop = 0, skyBottom = 0, ground = 0, groundDeco = 0, cliff = 0, deco = listOf("x")) { u, v -> abs(u) < 0.8f && abs(v) < 0.8f }
        fun run(target: Float): Pair<Float, Float> {
            val e = Engine(square, 5)
            val me = e.addPlayer(1, "You", PALETTE[0], 0)
            e.start()
            me.started = true; me.touching = true; me.protect = 99f
            var top = 0f
            while (e.insideMap(e.worldSize / 2, top)) top += 0.05f // find the top edge
            while (!e.insideMap(e.worldSize / 2, top)) top += 0.05f
            me.x = e.worldSize / 2; me.y = top + 0.2f; me.angle = target; me.target = target
            var x0 = me.x
            repeat(60) { e.update(1f / 120f); me.target = target }  // 0.5 s pressing into the top edge
            x0 = me.x
            repeat(12) { e.update(1f / 120f); me.target = target }  // measure over 0.1 s
            return (me.x - x0) / 0.1f to me.glide
        }
        // pressing diagonally up-right into the top edge: glide right at >= 2x speed
        val (vx, glide) = run(-Math.PI.toFloat() / 4)
        assertTrue("glide x speed $vx", vx >= 2f * Rules.SPEED * 0.95f)
        assertTrue(glide >= 2f)
        // up-left: glide left
        assertTrue(run(-3 * Math.PI.toFloat() / 4).first < -Rules.SPEED)
        // straight up into the edge: still moves (no stall)
        assertTrue(abs(run(-Math.PI.toFloat() / 2).first) > Rules.SPEED)
    }

    @Test
    fun springNeverOvershoots() {
        val s = Spring(0f)
        var v = 0f
        repeat(240) { v = s.update(10f, 0.45f, 1f / 120f); assertTrue(v <= 10f + 1e-4f) }
        assertEquals(10f, v, 0.05f)
    }

    /** A plain square map; level id 0 so it gets the easy-area rules (3 lives, gentle bumps). */
    private fun boxLevel() = Level(0, "Box", "", "", size = 40, bots = 0, par = 60f, skill = 0.5f,
        skyTop = 0, skyBottom = 0, ground = 0, groundDeco = 0, cliff = 0, deco = listOf("x")) { u, v -> abs(u) < 0.85f && abs(v) < 0.85f }

    /** Clears the map, then gives [p] a round yard at (cx, cy) and puts its head in the middle. */
    private fun yard(e: Engine, p: Player, cx: Float, cy: Float, r: Float = Rules.SPAWN_R) {
        for (i in e.mask.indices) {
            val x = (i % e.gw + 0.5f) / e.res; val y = (i / e.gw + 0.5f) / e.res
            if (e.mask[i] && Math.hypot((x - cx).toDouble(), (y - cy).toDouble()) <= r) e.setOwner(i, p.id)
        }
        p.x = cx; p.y = cy; p.protect = 0f
    }

    /** Lays a ring of trail for [p] around (cx, cy) between radii r0..r1. */
    private fun ring(e: Engine, p: Player, cx: Float, cy: Float, r0: Float, r1: Float) {
        for (i in e.mask.indices) {
            val x = (i % e.gw + 0.5f) / e.res; val y = (i / e.gw + 0.5f) / e.res
            val d = Math.hypot((x - cx).toDouble(), (y - cy).toDouble())
            if (e.mask[i] && d in r0.toDouble()..r1.toDouble() && e.owner[i].toInt() != p.id) { e.setTrail(i, p.id); p.trailCells.add(i) }
        }
    }

    private fun boxEngine(): Triple<Engine, Player, Player> {
        val e = Engine(boxLevel(), 9)
        val a = e.addPlayer(20, "Max", PALETTE[1], 1, Bot(1, 0.5f))
        val b = e.addPlayer(21, "Luna", PALETTE[2], 2, Bot(2, 0.5f))
        e.start()
        for (i in e.mask.indices) e.setOwner(i, 0)
        return Triple(e, a, b)
    }

    @Test
    fun loopAroundARivalCatchesThemAndTakesAllTheirLand() {
        val (e, a, b) = boxEngine()
        yard(e, a, 30f, 30f)
        yard(e, b, 12f, 12f)
        val bLand = (e.mask.indices).filter { e.owner[it].toInt() == b.id }
        ring(e, a, 12f, 12f, 3.6f, 4.3f)
        e.capture(a)
        assertTrue(!b.alive)
        assertEquals(0, e.counts[b.id])
        assertTrue(bLand.all { e.owner[it].toInt() == a.id })
        assertTrue(e.fx.any { it.type == FxType.SURROUND && it.who == b.id && it.value == a.id })
    }

    @Test
    fun enclosingPartOfAYardWithoutTheHeadDoesNotCatch() {
        val (e, a, b) = boxEngine()
        yard(e, a, 30f, 30f)
        yard(e, b, 12f, 12f)
        val before = e.counts[b.id]
        ring(e, a, 15f, 12f, 1.6f, 2.2f) // a small loop over the edge of b's yard, b's head outside it
        e.capture(a)
        assertTrue(b.alive)
        assertTrue(e.counts[b.id] in 1 until before) // only the enclosed part changed hands
    }

    @Test
    fun botSurroundingYouOnAnEasyAreaTakesALifeAndAllYourLand() {
        val e = Engine(boxLevel(), 9)
        val me = e.addPlayer(1, "You", PALETTE[0], 0)
        me.lives = 3
        val bot = e.addPlayer(20, "Max", PALETTE[1], 1, Bot(1, 0.5f))
        e.start()
        for (i in e.mask.indices) e.setOwner(i, 0)
        yard(e, bot, 30f, 30f)
        yard(e, me, 12f, 12f)
        val mine = (e.mask.indices).filter { e.owner[it].toInt() == 1 }
        ring(e, bot, 12f, 12f, 3.6f, 4.3f)
        e.capture(bot)
        assertTrue(!me.alive)
        assertTrue(!me.out)            // a life lost, not the game
        assertEquals(2, me.lives)
        assertEquals(0, e.counts[1])   // no "keep half" when surrounded
        assertTrue(mine.all { e.owner[it].toInt() == bot.id })
    }

    @Test
    fun railGlideIsSmoothAlongACurvedEdge() {
        val round = Level(4, "Round", "", "", size = 40, bots = 0, par = 60f, skill = 0.5f,
            skyTop = 0, skyBottom = 0, ground = 0, groundDeco = 0, cliff = 0, deco = listOf("x")) { u, v -> u * u + v * v < 0.8f * 0.8f }
        val e = Engine(round, 3)
        val me = e.addPlayer(1, "You", PALETTE[0], 0)
        e.start()
        val c = e.worldSize / 2
        // start near the top edge
        var y = c
        while (e.insideMap(c, y - 0.1f)) y -= 0.1f
        me.x = c; me.y = y + 0.15f; me.started = true; me.touching = true; me.protect = 99f
        fun input(): Float = kotlin.math.atan2(me.y - c, me.x - c) + (Math.PI / 4).toFloat() // into the wall, 45° along it
        me.angle = input(); me.target = input()
        val dt = 1f / 120f
        var lastS = Float.NaN
        var dir = 0f
        var px = me.x; var py = me.y
        val maxStep = 1.5f * Rules.SPEED * Rules.GLIDE_HUMAN * dt
        repeat((3f / dt).toInt()) { k ->
            me.target = input(); me.touching = true
            e.update(dt)
            assertTrue("left the land", e.insideMap(me.x, me.y))
            if (k > 10) assertTrue("jump at $k", Math.hypot((me.x - px).toDouble(), (me.y - py).toDouble()) <= maxStep)
            px = me.x; py = me.y
            if (me.railLoop >= 0) {
                if (dir == 0f) dir = me.railDir
                assertEquals(dir, me.railDir)                               // never flips with a steady input
                if (!lastS.isNaN()) assertTrue((me.railS - lastS) * dir > 0f) // arclength only moves forward
                lastS = me.railS
            }
        }
        assertTrue("never attached", dir != 0f)
        assertTrue(me.glide > 2f)
    }

    @Test
    fun lastRivalGoneLetsYouFinishTheMapAt95Percent() {
        val e = Engine(Levels.get(0), 6)
        val me = e.addPlayer(1, "You", PALETTE[0], 0)
        makeBots(e, 2, 20, 0.5f)
        e.fullCapture = true; e.timed = false
        e.start()
        for (b in e.players) if (b !== me) { e.ko(b, me, ""); b.out = true } // both retired for good
        e.update(1f / 60f)
        assertTrue(e.rivalsCleared)
        assertFalse("the rest of the land is yours to claim first", e.over)

        fun own(share: Float) {
            var n = 0
            for (i in e.mask.indices) if (e.mask[i] && n < e.landCells * share) { e.setOwner(i, 1); n++ }
        }
        own(0.9f)
        e.update(1f / 60f)
        assertFalse("90% isn't enough", e.over)
        own(0.955f)
        e.update(1f / 60f)
        assertTrue(e.over)
        assertEquals(1, e.winnerId)
        assertEquals(e.landCells, e.counts[1]) // the last slivers are swept up
    }

    // ---------------------------------------------------------------- area spawner

    /** Box level engine with you at one corner and one rival that's been caught and is waiting. */
    private fun spawnerEngine(): Triple<Engine, Player, Player> {
        val e = Engine(boxLevel(), 13)
        val me = e.addPlayer(1, "You", PALETTE[0], 0)
        val bot = e.addPlayer(20, "Max", PALETTE[1], 1, Bot(1, 0.5f))
        e.start()
        for (i in e.mask.indices) e.setOwner(i, 0)
        me.huntGrace = 0f
        e.ko(bot, me, "")
        bot.respawn = 0f
        return Triple(e, me, bot)
    }

    private fun ownRect(e: Engine, id: Int, x0: Float, x1: Float) {
        for (i in e.mask.indices) {
            val x = (i % e.gw + 0.5f) / e.res
            if (e.mask[i] && x >= x0 && x < x1) e.setOwner(i, id)
        }
    }

    @Test
    fun noSpawnWhenTheWhitePatchIsTooSmall() {
        val (e, me, bot) = spawnerEngine()
        // you own everything but a thin strip, far smaller than the threshold
        ownRect(e, 1, 0f, 34.5f)
        me.x = 5f; me.y = 20f
        assertTrue(!e.findSpawnSpot(FloatArray(2)))
        repeat(5 * 60) { e.update(1f / 60f) }
        assertTrue(!bot.alive)
    }

    @Test
    fun spawnLandsInsideTheBigWhitePatchAwayFromYou() {
        val (e, me, bot) = spawnerEngine()
        ownRect(e, 1, 0f, 16f)          // left side is yours, the right side is open land
        me.x = 6f; me.y = 20f
        val spotA = FloatArray(2)
        assertTrue(e.findSpawnSpot(spotA))
        assertTrue(spotA[0] > 16f)
        repeat(5 * 60) { e.update(1f / 60f); me.huntGrace = 0f }
        assertTrue(bot.alive)
        assertTrue(bot.x > 16f)
        assertTrue(Math.hypot((bot.x - me.x).toDouble(), (bot.y - me.y).toDouble()) >= 10.0)
    }

    @Test
    fun spawningStopsWhenTheMapIsCovered() {
        val (e, me, bot) = spawnerEngine()
        ownRect(e, 1, 0f, 33.5f)          // ~90% yours: no patch big enough, and you're past 85%
        me.x = 6f; me.y = 20f
        repeat(5 * 60) { e.update(1f / 60f) }
        assertTrue(!bot.alive)
        assertTrue(bot.out)
    }

    // ---------------------------------------------------------------- reverse / rewind

    private fun outAndBack(): Triple<Engine, Player, Float> {
        val e = Engine(boxLevel(), 17)
        val me = e.addPlayer(1, "You", PALETTE[0], 0)
        e.start()
        for (i in e.mask.indices) e.setOwner(i, 0)
        yard(e, me, 10f, 20f)
        me.started = true; me.touching = true; me.angle = 0f; me.target = 0f
        repeat(120) { e.update(1f / 120f) }        // 1 s heading east, out of the yard
        assertTrue(me.trailing)
        return Triple(e, me, me.x)
    }

    @Test
    fun steeringStraightBackFlipsInOneStep() {
        val e = Engine(boxLevel(), 17)
        val me = e.addPlayer(1, "You", PALETTE[0], 0)
        e.start()
        me.started = true; me.touching = true; me.angle = 0f; me.target = Math.PI.toFloat()
        e.update(1f / 120f)
        assertEquals(Math.PI.toFloat(), abs(me.angle), 0.05f)
    }

    @Test
    fun reversingKeepsTheTrail() {
        val (e, me, farX) = outAndBack()
        val laid = me.trailCells.size
        me.target = Math.PI.toFloat()
        repeat(36) {                                // 0.3 s back west over the same line
            e.update(1f / 120f)
            assertTrue(me.alive)                    // your own trail never catches you
            assertTrue(me.trailCells.size >= laid)  // nothing is erased
        }
        assertTrue(me.x < farX)
        assertTrue(me.trailing)
        for (k in 0 until laid) assertEquals(1, e.trail[me.trailCells[k]].toInt())
    }

    @Test
    fun cutYardKeepsOnlyItsBiggestPiece() {
        val e = Engine(boxLevel(), 17)
        val a = e.addPlayer(1, "A", PALETTE[0], 0)
        val b = e.addPlayer(2, "B", PALETTE[1], 1)
        e.start()
        for (i in e.mask.indices) e.setOwner(i, 0)
        yard(e, a, 20f, 20f, 8f)
        yard(e, b, 5f, 35f)
        // B cuts a vertical band through A's yard, off-centre: A is left in two pieces
        for (i in e.mask.indices) {
            val x = (i % e.gw + 0.5f) / e.res
            if (e.owner[i].toInt() == 1 && x in 24f..25f) e.setOwner(i, 2)
        }
        e.pruneIslands()
        for (i in e.mask.indices) {
            val x = (i % e.gw + 0.5f) / e.res
            if (e.owner[i].toInt() == 1) assertTrue(x < 24f)   // the small east sliver is gone
        }
        assertTrue(e.counts[1] > 0)
    }

    // ---------------------------------------------------------------- smarter rivals

    /** You (out of your yard, trail behind you) and a rival; bots think on their own clock. */
    private fun aiEngine(): Triple<Engine, Player, Player> {
        val lv = Level(4, "Box", "", "", size = 40, bots = 0, par = 60f, skill = 0.8f,
            skyTop = 0, skyBottom = 0, ground = 0, groundDeco = 0, cliff = 0, deco = listOf("x")) { u, v -> abs(u) < 0.85f && abs(v) < 0.85f }
        val e = Engine(lv, 21)
        val me = e.addPlayer(1, "You", PALETTE[0], 0)
        val bot = e.addPlayer(20, "Max", PALETTE[1], 1, Bot(5, 0.9f))
        e.start()
        for (i in e.mask.indices) { e.setOwner(i, 0); e.setTrail(i, 0) }
        me.trailCells.clear(); bot.trailCells.clear()
        me.huntGrace = 0f; me.protect = 0f; bot.protect = 0f
        e.time = 60f
        return Triple(e, me, bot)
    }

    /** Lays a straight trail for [p] from (x0,y) to (x1,y) and leaves its head at the end. */
    private fun trailLine(e: Engine, p: Player, x0: Float, x1: Float, y: Float) {
        var x = x0
        while (x <= x1) {
            val i = e.cellAt(x, y)
            if (e.trail[i].toInt() == 0 && e.owner[i].toInt() != p.id) { e.setTrail(i, p.id); p.trailCells.add(i) }
            x += 0.25f
        }
        p.x = x1; p.y = y; p.trailing = true; p.angle = 0f
    }

    private fun think(e: Engine, bot: Player, secs: Float) {
        var t = 0f
        while (t < secs) { bot.brain!!.think(e, bot, 0.05f); t += 0.05f }
    }

    @Test
    fun rivalAtHomeHuntsYourNearbyTrail() {
        val (e, me, bot) = aiEngine()
        yard(e, me, 30f, 30f)
        yard(e, bot, 12f, 12f)
        trailLine(e, me, 14f, 20f, 17f)      // you're far from home, your trail runs past the rival
        think(e, bot, 1.2f)
        assertEquals(Bot.HUNT, bot.brain!!.mode)
        // heading for your trail, not away from it
        val toTrail = kotlin.math.atan2(17f - bot.y, 0f)
        assertTrue(abs(wrapAngle(bot.target - toTrail)) < 1.2f)
    }

    @Test
    fun rivalOutsideCounterAttacksWhenItWinsTheRace() {
        val (e, me, bot) = aiEngine()
        yard(e, me, 32f, 32f)
        yard(e, bot, 6f, 6f)
        // the rival is out with a trail; you're coming for it, but your own long trail passes close by
        trailLine(e, bot, 8f, 14f, 10f)
        trailLine(e, me, 15f, 20f, 12f)      // your head at (20,12): ~2u from its trail, 20u from your yard
        bot.x = 14f; bot.y = 10f
        think(e, bot, 1.2f)
        // it goes for your trail (a straight hunt or a counter-attack, both fine) instead of fleeing
        assertTrue(bot.brain!!.mode == Bot.COUNTER || bot.brain!!.mode == Bot.HUNT)
    }

    @Test
    fun rivalOutsideRetreatsWhenItWouldLoseTheRace() {
        val (e, me, bot) = aiEngine()
        yard(e, bot, 6f, 6f)
        yard(e, me, 18f, 10f, 2f)            // you sit right next to its trail, safe at home
        trailLine(e, bot, 8f, 14f, 10f)
        bot.x = 14f; bot.y = 10f
        me.x = 16.5f; me.y = 10f; me.trailing = false
        think(e, bot, 1.0f) // fleeing waits out the reaction delay
        assertEquals(Bot.RETURN, bot.brain!!.mode)
    }
}
