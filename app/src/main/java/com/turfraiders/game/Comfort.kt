package com.turfraiders.game

import android.content.Context
import android.provider.Settings
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Photosensitivity and motion-comfort settings.
 *
 * Regression guard (keep true when adding effects): nothing larger than ~5% of the
 * screen may change brightness faster than [FlashGuard] allows, no element larger than
 * 5% of the screen may oscillate faster than 1 Hz, and no animation cycle anywhere may
 * exceed 2–3 Hz.
 */
object Comfort {
    /** "Reduce motion & flashes". */
    @Volatile var reduce = false

    /** Default ON when the system has animations switched off. */
    fun systemPrefersReduced(ctx: Context): Boolean = try {
        Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    } catch (_: Exception) { false }

    fun load(ctx: Context) {
        val prefs = ctx.getSharedPreferences("heartland", Context.MODE_PRIVATE)
        reduce = prefs.getBoolean("reduceMotion", systemPrefersReduced(ctx))
    }
}

/**
 * Slew-limited value for full-screen / large overlays (danger tint, card dim, cuts):
 * rises at most [rise] per second, falls at most [fall] per second, and holds at least
 * [hold] seconds before reversing direction, so it can never strobe.
 */
class FlashGuard(private val rise: Float = 1.0f, private val fall: Float = 0.6f, private val hold: Float = 0.5f) {
    var value = 0f
        private set
    private var dir = 0
    private var sinceTurn = 99f

    fun update(target: Float, dt: Float): Float {
        sinceTurn += dt
        val want = when { target > value + 1e-4f -> 1; target < value - 1e-4f -> -1; else -> 0 }
        if (want != 0 && want != dir) {
            if (dir != 0 && sinceTurn < hold) return value // wait before reversing
            dir = want
            sinceTurn = 0f
        }
        value = if (want > 0) min(target, value + rise * dt) else if (want < 0) max(target, value - fall * dt) else value
        return value
    }

    fun reset() { value = 0f; dir = 0; sinceTurn = 99f }
}

/** Critically damped spring (no overshoot), like Unity's SmoothDamp. */
class Spring(var value: Float = 0f) {
    var vel = 0f

    /** Moves toward [target]; reaches it in roughly [smoothTime] seconds. Optional speed/accel caps. */
    fun update(target: Float, smoothTime: Float, dt: Float, maxSpeed: Float = Float.MAX_VALUE): Float {
        val st = max(1e-4f, smoothTime)
        val omega = 2f / st
        val x = omega * dt
        val e = 1f / (1f + x + 0.48f * x * x + 0.235f * x * x * x)
        var change = value - target
        val maxChange = maxSpeed * st
        if (abs(change) > maxChange) change = if (change > 0) maxChange else -maxChange
        val t = value - change
        val temp = (vel + omega * change) * dt
        vel = (vel - omega * temp) * e
        var out = t + (change + temp) * e
        // never overshoot
        if ((target - value > 0f) == (out > target)) { out = target; vel = (out - target) / max(dt, 1e-4f) }
        value = out
        return out
    }

    fun snap(v: Float) { value = v; vel = 0f }
}

/** 2-D pan limited in speed and acceleration (for the caught-camera move). */
class LimitedPan {
    var x = 0f; var y = 0f
    private var vx = 0f; private var vy = 0f

    fun snap(px: Float, py: Float) { x = px; y = py; vx = 0f; vy = 0f }

    fun update(tx: Float, ty: Float, maxSpeed: Float, maxAccel: Float, dt: Float) {
        // desired velocity: ease in toward the target, never faster than maxSpeed
        var dvx = (tx - x) * 3f
        var dvy = (ty - y) * 3f
        val dl = sqrt(dvx * dvx + dvy * dvy)
        if (dl > maxSpeed) { dvx *= maxSpeed / dl; dvy *= maxSpeed / dl }
        var ax = (dvx - vx) / max(dt, 1e-4f)
        var ay = (dvy - vy) / max(dt, 1e-4f)
        val al = sqrt(ax * ax + ay * ay)
        if (al > maxAccel) { ax *= maxAccel / al; ay *= maxAccel / al }
        vx += ax * dt; vy += ay * dt
        x += vx * dt; y += vy * dt
    }
}

/** Exponential low-pass helper. */
fun smoothTo(cur: Float, target: Float, rate: Float, dt: Float) = cur + (target - cur) * (1f - exp(-rate * dt))
