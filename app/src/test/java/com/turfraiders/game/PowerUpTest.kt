package com.turfraiders.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerUpTest {
    private fun setup(level: Int = 0, bots: Int = 0): Pair<Engine, Player> {
        val e = Engine(Levels.get(level), 11)
        val me = e.addPlayer(1, "me", PALETTE[0], 0)
        if (bots > 0) makeBots(e, bots, 20, 1, 0.5f)
        e.start()
        me.started = true
        me.touching = true
        me.angle = 0f
        me.target = 0f
        return e to me
    }

    private fun grab(e: Engine, me: Player, type: Int) {
        e.balls.add(Ball(me.x + 1.2f, me.y, 1f, type))
        var t = 0f
        while (e.balls.isNotEmpty() && t < 2f) { e.update(1f / 120f); t += 1f / 120f }
        assertTrue("picked up", e.balls.isEmpty())
        assertTrue("pickup effect for the banner", e.fx.any { it.type == FxType.PICKUP && it.who == me.id && it.value == type })
    }

    @Test
    fun boneZoomiesSpeedsYouUp() {
        val (e, me) = setup()
        grab(e, me, Pickups.BONE)
        assertTrue(me.zoom > 0f)
        val x0 = me.x
        repeat(60) { e.update(1f / 120f) }
        val fast = me.x - x0
        me.zoom = 0f
        val x1 = me.x
        repeat(60) { e.update(1f / 120f) }
        val slow = me.x - x1
        assertTrue("zoomies faster ($fast vs $slow)", fast > slow * 1.3f)
    }

    @Test
    fun bubbleBathProtectsFromBeingCaught() {
        val (e, me) = setup(2, 1)
        grab(e, me, Pickups.BUBBLE)
        assertTrue(me.bubble > 0f && me.protect > 0f)
        // head out so there's a trail, then put a rival right on it
        repeat(120) { e.update(1f / 120f) }
        assertTrue("trailing", me.trailCells.size > 0)
        val bot = e.players.first { it.brain != null }
        val cell = me.trailCells[0]
        repeat(10) {
            bot.x = (cell % e.gw + 0.5f) / e.res; bot.y = (cell / e.gw + 0.5f) / e.res
            e.update(1f / 120f)
        }
        assertTrue("the bubble kept me safe", me.alive)
    }

    @Test
    fun yarnBallLaysYourTrail() {
        val (e, me) = setup()
        // stand still at home so the yarn's trail is captured as land when it stops
        grab(e, me, Pickups.YARN)
        me.touching = false
        assertEquals(1, e.yarns.size)
        val y = e.yarns[0]
        repeat(30) { e.update(1f / 120f) }
        assertTrue("yarn rolled", hypot2(y.x - y.pts[0], y.y - y.pts[1]) > 0.5f)
        assertTrue("trail laid for its owner", me.trailCells.size > 0 || e.counts[me.id] > 0)
    }

    @Test
    fun catchingTheGoldenPetPaysBonusLand() {
        val (e, me) = setup(2, 2)
        val bot = e.players.first { it.brain != null }.also { it.golden = true }
        val before = e.counts[me.id]
        e.ko(bot, me, "caught")
        assertFalse(bot.golden)
        assertTrue("bonus land", e.counts[me.id] > before)
        assertTrue(e.fx.any { it.type == FxType.GOLD && it.who == me.id })
    }

    private fun hypot2(a: Float, b: Float) = kotlin.math.sqrt(a * a + b * b)
}
