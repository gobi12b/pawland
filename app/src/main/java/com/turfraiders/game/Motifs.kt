package com.turfraiders.game

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Tiny one-colour motifs used to pattern each pet's land, in roster order:
 * bunny carrot, kitty fish, puppy bone, fox leaf, panda bamboo, piggy flower, chick star, frog lily pad.
 */
object Motifs {
    private val path = Path()
    private val r = RectF()

    fun draw(c: Canvas, kind: Int, x: Float, y: Float, s: Float, rot: Float, p: Paint) {
        c.save()
        c.translate(x, y)
        c.rotate(rot)
        when (kind) {
            0 -> carrot(c, s, p)
            1 -> fish(c, s, p)
            2 -> bone(c, s, p)
            3 -> leaf(c, s, p)
            4 -> bamboo(c, s, p)
            5 -> flower(c, s, p)
            6 -> star(c, s, p)
            else -> lilyPad(c, s, p)
        }
        c.restore()
    }

    private fun carrot(c: Canvas, s: Float, p: Paint) {
        path.reset()
        path.moveTo(-0.45f * s, -0.5f * s)
        path.quadTo(0f, -0.75f * s, 0.45f * s, -0.5f * s)
        path.lineTo(0f, 1f * s)
        path.close()
        c.drawPath(path, p)
        for (a in listOf(-25f, 0f, 25f)) {
            c.save(); c.rotate(a, 0f, -0.6f * s)
            r.set(-0.12f * s, -1.15f * s, 0.12f * s, -0.6f * s)
            c.drawOval(r, p)
            c.restore()
        }
    }

    private fun fish(c: Canvas, s: Float, p: Paint) {
        r.set(-0.8f * s, -0.42f * s, 0.45f * s, 0.42f * s)
        c.drawOval(r, p)
        path.reset()
        path.moveTo(0.3f * s, 0f)
        path.lineTo(0.95f * s, -0.45f * s)
        path.lineTo(0.95f * s, 0.45f * s)
        path.close()
        c.drawPath(path, p)
    }

    private fun bone(c: Canvas, s: Float, p: Paint) {
        r.set(-0.7f * s, -0.16f * s, 0.7f * s, 0.16f * s)
        c.drawRoundRect(r, 0.1f * s, 0.1f * s, p)
        for (dx in listOf(-0.72f, 0.72f)) for (dy in listOf(-0.18f, 0.18f)) c.drawCircle(dx * s, dy * s, 0.22f * s, p)
    }

    private fun leaf(c: Canvas, s: Float, p: Paint) {
        path.reset()
        path.moveTo(0f, -1f * s)
        path.quadTo(0.75f * s, -0.1f * s, 0f, 0.9f * s)
        path.quadTo(-0.75f * s, -0.1f * s, 0f, -1f * s)
        path.close()
        c.drawPath(path, p)
    }

    private fun bamboo(c: Canvas, s: Float, p: Paint) {
        for (k in 0 until 3) {
            r.set(-0.16f * s, (-1f + k * 0.68f) * s, 0.16f * s, (-0.4f + k * 0.68f) * s)
            c.drawRoundRect(r, 0.08f * s, 0.08f * s, p)
        }
        c.save(); c.rotate(-40f, 0.1f * s, -0.4f * s)
        r.set(0.1f * s, -0.52f * s, 0.75f * s, -0.3f * s)
        c.drawOval(r, p)
        c.restore()
    }

    private fun flower(c: Canvas, s: Float, p: Paint) {
        for (k in 0 until 5) {
            val a = k * 2f * PI.toFloat() / 5
            c.drawCircle(cos(a) * 0.45f * s, sin(a) * 0.45f * s, 0.32f * s, p)
        }
    }

    private fun star(c: Canvas, s: Float, p: Paint) {
        path.reset()
        for (k in 0 until 10) {
            val a = -PI.toFloat() / 2 + k * PI.toFloat() / 5
            val rr = if (k % 2 == 0) 0.85f * s else 0.38f * s
            if (k == 0) path.moveTo(cos(a) * rr, sin(a) * rr) else path.lineTo(cos(a) * rr, sin(a) * rr)
        }
        path.close()
        c.drawPath(path, p)
    }

    private fun lilyPad(c: Canvas, s: Float, p: Paint) {
        r.set(-0.8f * s, -0.8f * s, 0.8f * s, 0.8f * s)
        c.drawArc(r, 20f, 320f, true, p)
    }
}
