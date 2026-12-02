package com.turfraiders.game

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterTest {
    private fun v(s: String) = Updater.parse(s)!!

    @Test
    fun ordersReleasesAndBetas() {
        assertTrue(Updater.newer(v("v0.7.0-beta"), v("0.6.2-beta")))
        assertTrue(Updater.newer(v("v0.7.0"), v("0.7.0-beta")))
        assertTrue(Updater.newer(v("v0.7.1-beta"), v("0.7.0")))
        assertTrue(Updater.newer(v("v0.7.0-beta.2"), v("0.7.0-beta.1")))
        assertFalse(Updater.newer(v("v0.6.2-beta"), v("0.6.2-beta")))
        assertTrue(Updater.newer(v("v0.1.0"), v("0.0.0")))
    }

    @Test
    fun ignoresNonVersionTags() {
        assertNull(Updater.parse("rolling"))
        assertNull(Updater.parse("ai-fix-beta"))
        assertNull(Updater.parse("build-11"))
        assertNull(Updater.parse("beta-20261202-2332"))
        assertNull(Updater.parse("0.0.0-local"))
    }
}
