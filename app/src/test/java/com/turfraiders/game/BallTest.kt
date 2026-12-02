package com.turfraiders.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

class BallTest {
    @Test
    fun popClaimsCircleForToucher() {
        val e = Engine(Levels.get(0), 3)
        val me = e.addPlayer(1, "me", PALETTE[0], 0)
        e.start()
        val bx = me.x + 3f
        val by = me.y
        e.balls.add(Ball(bx, by, 1f))
        val before = me.cells
        // walk the pet onto the ball
        me.started = true
        me.touching = true
        me.target = 0f
        me.angle = 0f
        var t = 0f
        while (e.balls.isNotEmpty() && t < 3f) { e.update(1f / 120f); t += 1f / 120f }
        assertTrue("ball should be popped", e.balls.isEmpty())
        val c = e.cellAt(bx + Rules.BALL_R * 0.7f, by)
        assertEquals("circle around the ball is mine", me.id, e.owner[c].toInt())
        assertTrue("I gained land", e.counts[me.id] > before)
        assertTrue("a BALL effect was emitted", e.fx.any { it.type == FxType.BALL && it.who == me.id })
    }

    @Test
    fun ballsSpawnOnlyInOpenLandAndSync() {
        val e = Engine(Levels.get(2), 5)
        e.addPlayer(1, "me", PALETTE[0], 0)
        e.start()
        e.players[0].started = true
        var t = 0f
        while (e.balls.size < Rules.BALL_MAX && t < 60f) { e.update(1f / 60f); t += 1f / 60f }
        assertTrue("balls appear", e.balls.isNotEmpty())
        for (b in e.balls) {
            val c = e.cellAt(b.x, b.y)
            assertTrue(e.mask[c])
        }
        val bos = ByteArrayOutputStream()
        DataOutputStream(bos).use { Wire.write(e, it, true) }
        val mirror = Engine(Levels.get(2))
        Wire.read(mirror, DataInputStream(bos.toByteArray().inputStream()))
        assertEquals(e.balls.size, mirror.balls.size)
        assertEquals(e.balls[0].x, mirror.balls[0].x, 1e-4f)
    }
}
