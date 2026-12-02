package com.turfraiders.game

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DifficultyTest {
    @After fun reset() { Difficulty.current = Difficulty.NORMAL }

    @Test
    fun difficultyScalesTheArea() {
        val lv = Levels.get(3)
        Difficulty.current = Difficulty.NORMAL
        val n = Triple(lv.botSkill, lv.botSpeed, lv.lives)
        val nBots = lv.botCount
        Difficulty.current = Difficulty.EASY
        assertTrue(lv.botSkill < n.first)
        assertTrue(lv.botSpeed < n.second)
        assertEquals(n.third + 1, lv.lives)
        assertEquals(nBots - 1, lv.botCount)
        Difficulty.current = Difficulty.HARD
        assertTrue(lv.botSkill > n.first)
        assertTrue(lv.botSpeed <= 1f)
        assertTrue(lv.lives >= 1)
        assertEquals(nBots + 1, lv.botCount)
    }

    @Test
    fun hardBotsCatchMoreThanEasyBots() {
        fun caughtPerMatch(d: Difficulty): Int {
            Difficulty.current = d
            var deaths = 0
            for (seed in 1L..4L) {
                val s = LocalSession(Levels.get(4), "me", 0)
                val e = s.engine
                val me = e.player(1)!!
                me.lives = 99
                e.startDelay = 0f
                var t = 0f
                var h = 0f
                while (t < 60f && !e.over) {
                    // a simple looping player that keeps leaving its yard
                    h += 1.2f / 120f
                    me.started = true; me.touching = true; me.target = h
                    e.update(1f / 120f); t += 1f / 120f
                }
                deaths += me.deaths
            }
            return deaths
        }
        val easy = caughtPerMatch(Difficulty.EASY)
        val hard = caughtPerMatch(Difficulty.HARD)
        println("DIFF easy deaths=$easy hard deaths=$hard")
        assertTrue("hard ($hard) should catch the player at least as often as easy ($easy)", hard >= easy)
    }
}
