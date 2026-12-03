package com.turfraiders.game

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Chibi pets, drawn in code: a big round head on a tiny bean body with stubby legs
 * (the frog rides a skateboard), huge sparkly eyes, blush and a little mouth, soft
 * pastel species colours with a darker cartoon outline. The player's colour is worn
 * as a scarf so the species always reads first.
 */
object Species {
    const val BUNNY = 0; const val KITTY = 1; const val PUPPY = 2; const val FOX = 3
    const val PANDA = 4; const val PIGGY = 5; const val CHICK = 6; const val FROG = 7

    /** Fur and the darker shade used for patches/ears, per species (same order as [Characters]). */
    val fur = intArrayOf(0xFFFFF7FA.toInt(), 0xFFFFCB8E.toInt(), 0xFFF3D5AA.toInt(), 0xFFFFA75E.toInt(),
        0xFFFFFFFF.toInt(), 0xFFFFC6D2.toInt(), 0xFFFFE477.toInt(), 0xFFA3DE7E.toInt())
    val patch = intArrayOf(0xFFFFB7CB.toInt(), 0xFFF2A35F.toInt(), 0xFFC48C5A.toInt(), 0xFF4A3A35.toInt(),
        0xFF3B3B45.toInt(), 0xFFF59AB0.toInt(), 0xFFFF9F1C.toInt(), 0xFF6FB84E.toInt())

    const val MOOD_NORMAL = 0
    const val MOOD_HAPPY = 1
    const val MOOD_DIZZY = 2
    const val MOOD_SAD = 3
}

/** -1 / +1 for left/right parts (shared, so drawing allocates nothing per frame). */
private val SIDES = intArrayOf(-1, 1)

/**
 * Regression guard for animations here: every cycle stays at or below 2–3 Hz (float/breath
 * 0.4 Hz, blink ~0.3 Hz, tail sway ~1.3 Hz while moving, wheels <= 2 rev/s), and nothing
 * larger than ~5% of the screen may oscillate faster than 1 Hz.
 */
class PetPainter {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()
    private val r = RectF()
    private val shaders = HashMap<Int, RadialGradient>()
    private val m = Matrix()
    private var ow = 1f // outline width for the current figure

    private fun shade(c: Int, f: Float) = Color.rgb((Color.red(c) * f).toInt(), (Color.green(c) * f).toInt(), (Color.blue(c) * f).toInt())
    private fun lighten(c: Int, t: Float) = Color.rgb(
        (Color.red(c) + (255 - Color.red(c)) * t).toInt(),
        (Color.green(c) + (255 - Color.green(c)) * t).toInt(),
        (Color.blue(c) + (255 - Color.blue(c)) * t).toInt(),
    )
    private fun outlineOf(c: Int) = shade(c, if (c == 0xFFFFFFFF.toInt() || c == 0xFFFFF7FA.toInt()) 0.62f else 0.55f)

    /** Soft-shaded oval with a cartoon outline. */
    private fun blob(c: Canvas, cx: Float, cy: Float, rx: Float, ry: Float, color: Int, outline: Boolean = true) {
        val sh = shaders.getOrPut(color) {
            RadialGradient(-0.3f, -0.4f, 1.45f, intArrayOf(lighten(color, 0.5f), color, shade(color, 0.86f)),
                floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        }
        m.setScale(rx, ry); m.postTranslate(cx, cy)
        sh.setLocalMatrix(m)
        r.set(cx - rx, cy - ry, cx + rx, cy + ry)
        if (outline) {
            line.color = outlineOf(color); line.strokeWidth = ow
            c.drawOval(r, line)
        }
        fill.color = Color.BLACK // paint alpha multiplies the shader: keep it opaque
        fill.shader = sh
        c.drawOval(r, fill)
        fill.shader = null
    }

    private fun dot(c: Canvas, cx: Float, cy: Float, rx: Float, ry: Float, color: Int) {
        fill.color = color
        r.set(cx - rx, cy - ry, cx + rx, cy + ry)
        c.drawOval(r, fill)
    }

    /** Triangle-ish ear with rounded look (outlined), optional inner colour. */
    private fun pointyEar(c: Canvas, bx: Float, by: Float, w: Float, h: Float, tilt: Float, color: Int, inner: Int) {
        path.reset()
        path.moveTo(bx - w, by)
        path.quadTo(bx - w * 0.3f + tilt * 0.5f, by - h * 0.7f, bx + tilt, by - h)
        path.quadTo(bx + w * 0.3f + tilt * 0.5f, by - h * 0.7f, bx + w, by)
        path.close()
        line.color = outlineOf(color); line.strokeWidth = ow
        c.drawPath(path, line)
        fill.color = color
        c.drawPath(path, fill)
        if (inner != 0) {
            path.reset()
            path.moveTo(bx - w * 0.5f, by)
            path.quadTo(bx + tilt * 0.4f, by - h * 0.55f, bx + tilt * 0.75f, by - h * 0.72f)
            path.quadTo(bx + w * 0.2f + tilt * 0.4f, by - h * 0.5f, bx + w * 0.5f, by)
            path.close()
            fill.color = inner
            c.drawPath(path, fill)
        }
    }

    /**
     * Draws pet [kind] with its feet at (cx, footY). [s] is the scale (figure ≈ 1.45*s tall).
     * (hx, hy): heading on screen (hy > 0 = toward the camera). [phase]: distance travelled (wheels, tail),
     * [moving] 0..1, [time] drives blinking and idle life, [mood] a [Species] MOOD_*.
     * [jump] 0..1 plays a joyful jump + spin with a sparkle burst (-1 = none); [dance] sways for a victory.
     */
    fun draw(
        c: Canvas, kind: Int, cx: Float, footY: Float, s: Float, accent: Int, hx0: Float, hy0: Float,
        phase: Float, moving: Float, time: Float = 0f, mood: Int = Species.MOOD_NORMAL, shadow: Boolean = true,
        jump: Float = -1f, dance: Boolean = false,
    ) {
        val k = Math.floorMod(kind, Species.fur.size)
        val fur = Species.fur[k]
        val dark = Species.patch[k]
        val len = sqrt(hx0 * hx0 + hy0 * hy0)
        val hx = if (len > 1e-3f) hx0 / len else 0f
        val hy = if (len > 1e-3f) hy0 / len else 1f
        val side = abs(hx)
        val fx = hx * (0.35f + 0.65f * side)          // how far the face turns
        val back = hy < -0.4f
        ow = s * 0.055f
        val board = k == Species.FROG

        // Lively but calm (comfort guard: bounce 0.8 Hz, dance sway 1 Hz, nothing faster than 2–3 Hz;
        // Reduce motion keeps a third of the motion and drops the spin).
        val amp = if (Comfort.reduce) 0.3f else 1f
        val beat = abs(sin(time * PI.toFloat() * 0.8f))          // happy idle bounce
        var hop = beat * s * 0.035f * amp
        var squash = 1f + 0.03f * amp * (1f - 2f * beat)
        var rock = 0f
        var spin = 1f
        if (dance) { rock = sin(time * 2f * PI.toFloat()) * 8f * amp; hop += abs(sin(time * 2f * PI.toFloat())) * s * 0.06f * amp }
        if (jump in 0f..1f) {
            hop += sin(PI.toFloat() * jump) * s * 0.55f * amp
            squash = 1f + 0.08f * amp * (if (jump < 0.15f || jump > 0.85f) 1f else -0.5f)
            if (!Comfort.reduce) spin = cos(2f * PI.toFloat() * jump).let { if (abs(it) < 0.15f) 0.15f * sign(it + 1e-4f) else it }
        }
        if (mood == Species.MOOD_SAD) { hop = 0f; squash = 0.94f }
        // a quick ear flick every few seconds
        val et = (time + kind * 0.9f) % 3.7f
        val earFlick = if (et < 0.35f) sin(PI.toFloat() * et / 0.35f) * 14f * amp else 0f

        if (shadow) {
            fill.color = 0x38000000
            val sw = s * (0.42f - hop / s * 0.6f)
            r.set(cx - sw, footY - s * 0.09f, cx + sw, footY + s * 0.09f)
            c.drawOval(r, fill)
        }

        c.save()
        c.rotate(rock, cx, footY)
        c.translate(0f, -hop)
        if (spin != 1f) c.scale(spin, 1f, cx, 0f)

        val legH = if (board) 0f else s * 0.1f
        val boardH = if (board) s * 0.16f else 0f
        val bodyRx = s * (0.3f + 0.04f * side)
        val bodyRy = s * 0.24f / squash
        val bodyCy = footY - legH - boardH - bodyRy * 0.85f
        val headR = s * 0.47f
        val headRx = headR * (if (board) 1.12f else 1f) / squash.coerceAtLeast(0.9f)
        val headRy = headR * 0.92f * squash
        val headCx = cx + fx * s * 0.05f
        val headCy = bodyCy - bodyRy * 0.45f - headRy * 0.85f

        // --- skateboard (frog)
        if (board) {
            val bl = s * 0.42f
            val by = footY - s * 0.1f
            for (w in SIDES) {
                val wx = cx + w * bl * 0.6f
                dot(c, wx, by + s * 0.06f, s * 0.065f, s * 0.065f, 0xFF4A4A55.toInt())
                line.color = 0xFFDDE2E8.toInt(); line.strokeWidth = s * 0.02f
                val a = phase * 0.6f * (if (hx >= 0f) 1f else -1f) // wheels roll slowly (<= 2 rev/s)
                c.drawLine(wx - cos(a) * s * 0.045f, by + s * 0.06f - sin(a) * s * 0.045f, wx + cos(a) * s * 0.045f, by + s * 0.06f + sin(a) * s * 0.045f, line)
            }
            r.set(cx - bl, by - s * 0.05f, cx + bl, by + s * 0.03f)
            line.color = 0xFF8C5A2B.toInt(); line.strokeWidth = ow
            c.drawRoundRect(r, s * 0.05f, s * 0.05f, line)
            fill.color = accent
            c.drawRoundRect(r, s * 0.05f, s * 0.05f, fill)
        }

        // --- stubby legs, tucked and still (they glide)
        if (!board) {
            val legColor = if (k == Species.PANDA) dark else shade(fur, 0.93f)
            for (lr in SIDES) {
                val lx = cx + lr * bodyRx * (0.5f - 0.2f * side) + hx * s * 0.04f * lr
                blob(c, lx, footY - s * 0.06f, s * 0.09f, s * 0.08f, legColor)
            }
        }

        // tail behind the body unless we see the back
        if (!back) tail(c, k, cx - hx * bodyRx * 0.95f, bodyCy - bodyRy * 0.1f, s, fur, dark, hx, phase, moving)

        // --- bean body + tummy
        blob(c, cx, bodyCy, bodyRx, bodyRy, if (k == Species.PANDA) dark else fur)
        if (!back) dot(c, cx + fx * bodyRx * 0.25f, bodyCy + bodyRy * 0.15f, bodyRx * 0.55f, bodyRy * 0.6f,
            if (k == Species.PANDA) 0xFFFFFFFF.toInt() else lighten(fur, 0.55f))
        if (k == Species.CHICK) for (lr in SIDES) {  // wing nubs
            if (side > 0.8f && lr.toFloat() != -sign(hx)) continue
            val flap = sin(time * 2.5f) * 0.15f
            c.save(); c.rotate(lr * (20f + flap * 30f), cx + lr * bodyRx * 0.9f, bodyCy - bodyRy * 0.3f)
            blob(c, cx + lr * bodyRx * 0.95f, bodyCy, s * 0.07f, s * 0.13f, shade(fur, 0.95f))
            c.restore()
        }
        if (back) tail(c, k, cx - hx * bodyRx * 0.9f, bodyCy + bodyRy * 0.05f, s, fur, dark, hx, phase, moving)

        // --- ears behind the head
        earsFx(c, earFlick, mood, headCx, headCy, headRy) { ears(c, k, headCx, headCy, headRx, headRy, s, fur, dark, fx, back, true) }

        // --- head
        blob(c, headCx, headCy, headRx, headRy, fur)

        // --- scarf in the player's colour, where head meets body
        scarf(c, cx, headCy + headRy * 0.88f, s, accent, hx, back)

        if (back) {
            earsFx(c, earFlick, mood, headCx, headCy, headRy) { ears(c, k, headCx, headCy, headRx, headRy, s, fur, dark, fx, true, false) }
            if (k == Species.CHICK) tuft(c, headCx, headCy - headRy, s, fur)
            c.restore()
            return
        }

        // --- face
        val faceX = headCx + fx * headRx * 0.38f
        face(c, k, faceX, headCy, headRx, headRy, s, fur, dark, fx, side, time, mood)
        earsFx(c, earFlick, mood, headCx, headCy, headRy) { ears(c, k, headCx, headCy, headRx, headRy, s, fur, dark, fx, false, false) }
        if (k == Species.CHICK) tuft(c, headCx, headCy - headRy, s, fur)
        c.restore()
        if (jump in 0f..1f) {
            // a ring of little sparkles bursting out
            for (i in 0 until 8) {
                val a = i * PI.toFloat() / 4f + 0.3f
                val rr = s * (0.5f + 0.9f * jump)
                val sx = cx + cos(a) * rr
                val sy = footY - s * 0.8f + sin(a) * rr * 0.8f
                val al = ((1f - jump) * 255).toInt()
                dot(c, sx, sy, s * 0.04f, s * 0.04f, (al shl 24) or (if (i % 2 == 0) 0xFFD166 else 0xFFFFFF))
            }
        }
    }

    /** Ears get a little flick now and then; when sad they flatten and droop. */
    private inline fun earsFx(c: Canvas, flick: Float, mood: Int, hcx: Float, hcy: Float, hry: Float, body: () -> Unit) {
        c.save()
        if (mood == Species.MOOD_SAD) c.scale(1.12f, 0.62f, hcx, hcy - hry * 0.5f)
        else if (flick != 0f) c.rotate(flick, hcx, hcy)
        body()
        c.restore()
    }

    private fun scarf(c: Canvas, cx: Float, y: Float, s: Float, accent: Int, hx: Float, back: Boolean) {
        r.set(cx - s * 0.3f, y - s * 0.07f, cx + s * 0.3f, y + s * 0.07f)
        line.color = shade(accent, 0.6f); line.strokeWidth = ow
        c.drawRoundRect(r, s * 0.07f, s * 0.07f, line)
        fill.color = accent
        c.drawRoundRect(r, s * 0.07f, s * 0.07f, fill)
        // the knot's tails flutter behind
        val tx = cx - (if (abs(hx) > 0.2f) sign(hx) else -0.5f) * s * 0.2f
        path.reset()
        path.moveTo(tx, y)
        path.lineTo(tx - sign(hx + 0.001f) * s * 0.12f, y + s * 0.17f)
        path.lineTo(tx + s * 0.03f, y + s * 0.14f)
        path.close()
        c.drawPath(path, fill)
        if (!back) dot(c, cx - s * 0.12f, y - s * 0.02f, s * 0.05f, s * 0.025f, 0x55FFFFFF)
    }

    private fun tuft(c: Canvas, x: Float, top: Float, s: Float, fur: Int) {
        line.color = shade(fur, 0.75f); line.strokeWidth = s * 0.05f
        for (k in -1..1) {
            path.reset()
            path.moveTo(x + k * s * 0.03f, top + s * 0.04f)
            path.quadTo(x + k * s * 0.09f, top - s * 0.08f, x + k * s * 0.14f, top - s * 0.06f)
            c.drawPath(path, line)
        }
    }

    private fun tail(c: Canvas, k: Int, tx: Float, ty: Float, s: Float, fur: Int, dark: Int, hx: Float, phase: Float, moving: Float) {
        val dir = if (hx >= 0f) -1f else 1f
        val wag = sin(phase * 0.5f) * 0.4f // a slow sway while moving
        when (k) {
            Species.BUNNY -> blob(c, tx, ty, s * 0.1f, s * 0.1f, 0xFFFFFFFF.toInt())
            Species.KITTY, Species.PUPPY -> {
                line.color = outlineOf(fur); line.strokeWidth = s * 0.1f + ow
                path.reset(); path.moveTo(tx, ty)
                path.quadTo(tx + dir * s * 0.2f, ty - s * 0.02f, tx + dir * s * (0.2f + wag * 0.06f), ty - s * 0.22f)
                c.drawPath(path, line)
                line.color = if (k == Species.KITTY) dark else fur; line.strokeWidth = s * 0.1f
                c.drawPath(path, line)
            }
            Species.FOX -> {
                c.save(); c.rotate(dir * (-40f - wag * 15f), tx, ty)
                blob(c, tx + dir * s * 0.17f, ty, s * 0.2f, s * 0.1f, fur)
                dot(c, tx + dir * s * 0.32f, ty, s * 0.06f, s * 0.06f, 0xFFFFFFFF.toInt())
                c.restore()
            }
            Species.PIGGY -> {
                line.color = outlineOf(fur); line.strokeWidth = s * 0.04f
                r.set(tx + dir * s * 0.08f - s * 0.05f, ty - s * 0.05f, tx + dir * s * 0.08f + s * 0.05f, ty + s * 0.05f)
                c.drawArc(r, 0f, 290f, false, line)
            }
            Species.PANDA -> blob(c, tx, ty, s * 0.06f, s * 0.06f, 0xFFFFFFFF.toInt())
        }
    }

    private fun ears(c: Canvas, k: Int, hcx: Float, hcy: Float, hrx: Float, hry: Float, s: Float, fur: Int, dark: Int,
        fx: Float, back: Boolean, behind: Boolean) {
        val spread = hrx * (0.55f - abs(fx) * 0.2f)
        val ex = hcx - fx * hrx * 0.12f
        val top = hcy - hry * 0.72f
        when (k) {
            Species.BUNNY -> if (behind) for (lr in SIDES) {
                c.save(); c.rotate(lr * 8f, ex + lr * spread * 0.6f, top)
                blob(c, ex + lr * spread * 0.6f, top - s * 0.3f, s * 0.11f, s * 0.32f, fur)
                if (!back) dot(c, ex + lr * spread * 0.6f, top - s * 0.28f, s * 0.05f, s * 0.24f, 0xFFFFB7CB.toInt())
                c.restore()
            }
            Species.KITTY, Species.FOX -> if (behind) for (lr in SIDES) {
                val inner = if (back) 0 else if (k == Species.FOX) dark else 0xFFFFB3B3.toInt()
                pointyEar(c, ex + lr * spread, top + s * 0.08f, s * 0.13f, s * 0.26f, lr * s * 0.04f, fur, inner)
            }
            Species.PANDA -> if (behind) for (lr in SIDES) blob(c, ex + lr * spread * 1.05f, top + s * 0.02f, s * 0.12f, s * 0.11f, dark)
            Species.PIGGY -> if (behind) {
                for (lr in SIDES) {
                    pointyEar(c, ex + lr * spread, top + s * 0.07f, s * 0.11f, s * 0.15f, lr * s * 0.07f, fur, if (back) 0 else dark)
                }
            }
            Species.PUPPY -> if (!behind) for (lr in SIDES) {
                // floppy ears hang over the sides of the head
                if (!back && abs(fx) > 0.75f && lr.toFloat() == sign(fx)) continue
                val x = hcx - fx * hrx * 0.25f + lr * hrx * (0.88f - abs(fx) * 0.25f)
                c.save(); c.rotate(lr * -14f, x, top)
                blob(c, x, hcy - hry * 0.15f, s * 0.12f, s * 0.24f, dark)
                c.restore()
            }
            Species.FROG -> if (behind) for (lr in SIDES) {
                val x = ex + lr * spread * 0.95f
                blob(c, x, top + s * 0.02f, s * 0.13f, s * 0.12f, fur)
            }
        }
    }

    /**
     * Each species has its own face: eye style, mouth and a signature detail or two, all in the
     * same cute style (big eyes, blush, outline). Below ~55 px the extra details drop out so the
     * pet still reads at HUD/leaderboard size. Expressions: blink (~0.3 Hz), happy (^ ^), dizzy (x x).
     */
    private fun face(c: Canvas, k: Int, fxc: Float, hcy: Float, hrx: Float, hry: Float, s: Float, fur: Int, dark: Int,
        fx: Float, side: Float, time: Float, mood: Int) {
        val small = s < 55f
        val eyeDx = hrx * 0.4f * (1f - side * 0.45f)
        val eyeY = if (k == Species.FROG) hcy - hry * 0.72f else hcy - hry * 0.02f
        val ink = 0xFF2B2B33.toInt()
        val mx = fxc + fx * hrx * 0.25f
        val my = hcy + hry * 0.3f
        fun visible(lr: Int) = !(side > 0.85f && lr.toFloat() != sign(fx))

        // ---- markings under the eyes
        when (k) {
            Species.FOX -> dot(c, fxc + fx * hrx * 0.1f, hcy + hry * 0.38f, hrx * (0.6f - side * 0.2f), hry * 0.42f, 0xFFFFFFFF.toInt())
            Species.PUPPY -> dot(c, fxc + fx * hrx * 0.12f, hcy + hry * 0.36f, hrx * 0.38f, hry * 0.3f, lighten(fur, 0.6f))
            Species.PANDA -> for (lr in SIDES) if (visible(lr)) {
                c.save(); c.rotate(lr * -20f, fxc + lr * eyeDx, eyeY)
                dot(c, fxc + lr * eyeDx, eyeY + s * 0.01f, s * 0.11f, s * 0.14f, dark)
                c.restore()
            }
            Species.FROG -> if (!small) for (lr in SIDES) if (visible(lr)) {
                // freckles
                for (f in 0..2) {
                    val fy = if (f == 1) 0.18f else 0.12f // middle freckle sits a little lower
                    dot(c, fxc + lr * (eyeDx * 1.05f + (f - 1) * s * 0.035f), hcy + hry * fy, s * 0.012f, s * 0.012f, shade(fur, 0.7f))
                }
            }
        }

        // ---- eyes
        val blink = ((time * 0.29f) % 1f) > 0.965f
        for (lr in SIDES) {
            if (!visible(lr)) continue
            val ex = fxc + lr * eyeDx + fx * s * 0.015f
            if (k == Species.FROG) { blob(c, ex, eyeY, s * 0.1f, s * 0.1f, fur); dot(c, ex, eyeY, s * 0.075f, s * 0.075f, 0xFFFFFFFF.toInt()) }
            line.color = ink; line.strokeWidth = s * 0.035f
            when {
                mood == Species.MOOD_DIZZY -> {
                    val d = s * 0.05f
                    c.drawLine(ex - d, eyeY - d, ex + d, eyeY + d, line); c.drawLine(ex - d, eyeY + d, ex + d, eyeY - d, line)
                }
                mood == Species.MOOD_HAPPY || (blink && k != Species.PANDA) -> {
                    r.set(ex - s * 0.065f, eyeY - s * 0.05f, ex + s * 0.065f, eyeY + s * 0.06f)
                    if (mood == Species.MOOD_HAPPY) c.drawArc(r, 200f, 140f, false, line)
                    else c.drawLine(ex - s * 0.06f, eyeY + s * 0.01f, ex + s * 0.06f, eyeY + s * 0.01f, line)
                }
                k == Species.BUNNY -> {           // big round sparkly
                    dot(c, ex, eyeY, s * 0.08f, s * 0.09f, ink)
                    sparkle(c, ex, eyeY, s, small, big = true)
                }
                k == Species.KITTY -> {           // wide green ovals with slit pupils
                    dot(c, ex, eyeY, s * 0.075f, s * 0.09f, 0xFF9AD66B.toInt())
                    dot(c, ex, eyeY, s * 0.022f, s * 0.075f, ink)
                    if (!small) dot(c, ex - s * 0.025f, eyeY - s * 0.04f, s * 0.018f, s * 0.018f, 0xFFFFFFFF.toInt())
                }
                k == Species.PUPPY -> {           // droopy puppy-dog eyes with worried brows
                    dot(c, ex, eyeY + s * 0.01f, s * 0.085f, s * 0.1f, ink)
                    sparkle(c, ex, eyeY + s * 0.01f, s, small, big = true)
                    if (!small) {
                        line.strokeWidth = s * 0.025f
                        c.drawLine(ex - lr * s * 0.07f, eyeY - s * 0.15f, ex + lr * s * 0.04f, eyeY - s * 0.12f, line)
                    }
                }
                k == Species.FOX -> {             // sly, narrow, pleased
                    line.strokeWidth = s * 0.04f
                    r.set(ex - s * 0.07f, eyeY - s * 0.03f, ex + s * 0.07f, eyeY + s * 0.07f)
                    c.drawArc(r, 200f, 140f, false, line)
                    if (!small) c.drawLine(ex + lr * s * 0.06f, eyeY + s * 0.0f, ex + lr * s * 0.095f, eyeY - s * 0.025f, line) // flick
                }
                k == Species.PANDA -> {           // sleepy, half-closed inside the patches
                    dot(c, ex, eyeY + s * 0.02f, s * 0.045f, s * 0.045f, 0xFFFFFFFF.toInt())
                    dot(c, ex, eyeY + s * 0.025f, s * 0.028f, s * 0.03f, ink)
                    r.set(ex - s * 0.06f, eyeY - s * 0.06f, ex + s * 0.06f, eyeY + s * 0.025f)
                    fill.color = dark
                    c.drawRect(r, fill) // heavy lid
                    line.color = 0xFFFFFFFF.toInt(); line.strokeWidth = s * 0.012f
                    c.drawLine(ex - s * 0.05f, eyeY + s * 0.022f, ex + s * 0.05f, eyeY + s * 0.022f, line)
                }
                k == Species.PIGGY -> {           // small eyes with lashes
                    dot(c, ex, eyeY + s * 0.01f, s * 0.045f, s * 0.055f, ink)
                    if (!small) {
                        dot(c, ex - s * 0.015f, eyeY - s * 0.01f, s * 0.013f, s * 0.013f, 0xFFFFFFFF.toInt())
                        line.strokeWidth = s * 0.015f
                        for (l in 0..2) {
                            val a = (-150f + l * 25f) * (PI.toFloat() / 180f)
                            val ax = ex + lr * cos(a) * s * 0.05f
                            c.drawLine(ex + lr * cos(a) * s * 0.035f, eyeY + sin(a) * s * 0.045f, ax + lr * cos(a) * s * 0.03f, eyeY + sin(a) * s * 0.08f, line)
                        }
                    }
                }
                k == Species.CHICK -> {           // little dot eyes
                    dot(c, ex, eyeY, s * 0.04f, s * 0.045f, ink)
                    if (!small) dot(c, ex - s * 0.012f, eyeY - s * 0.015f, s * 0.012f, s * 0.012f, 0xFFFFFFFF.toInt())
                }
                else -> {                         // frog: big pupils in the bulges
                    dot(c, ex, eyeY + s * 0.01f, s * 0.05f, s * 0.055f, ink)
                    sparkle(c, ex, eyeY + s * 0.01f, s, small, big = false)
                }
            }
        }

        if (mood == Species.MOOD_SAD) {
            line.color = ink; line.strokeWidth = s * 0.022f
            for (lr in SIDES) if (visible(lr)) {
                val ex = fxc + lr * eyeDx
                c.drawLine(ex - lr * s * 0.06f, eyeY - s * 0.15f, ex + lr * s * 0.04f, eyeY - s * 0.11f, line) // worried brows
            }
            if (!small) dot(c, fxc + eyeDx + s * 0.03f, eyeY + s * 0.1f, s * 0.02f, s * 0.03f, 0xFF8FD3FF.toInt()) // a tear
        }

        // ---- blush (panda's patches already carry the face)
        if (k != Species.PANDA) for (lr in SIDES) if (visible(lr)) {
            dot(c, fxc + lr * eyeDx * 1.3f, hcy + hry * 0.24f, s * 0.07f, s * 0.04f, if (k == Species.FROG) 0x55FF9A9A else 0x66FF7A9A)
        }

        // ---- nose / snout / beak
        when (k) {
            Species.PIGGY -> {
                blob(c, mx, my - s * 0.01f, s * 0.11f * (1f - side * 0.3f), s * 0.075f, dark)
                for (lr in SIDES) dot(c, mx + lr * s * 0.035f * (1f - side * 0.5f), my - s * 0.01f, s * 0.016f, s * 0.026f, 0xFFB04A63.toInt())
            }
            Species.CHICK -> {
                // open beak: top and bottom with a little gap
                fill.color = 0xFFFF9F1C.toInt()
                path.reset(); path.moveTo(mx - s * 0.06f, my - s * 0.045f); path.lineTo(mx + s * 0.06f, my - s * 0.045f)
                path.lineTo(mx + fx * s * 0.05f, my + s * 0.005f); path.close()
                c.drawPath(path, fill)
                fill.color = 0xFFE07B00.toInt()
                path.reset(); path.moveTo(mx - s * 0.045f, my + s * 0.02f); path.lineTo(mx + s * 0.045f, my + s * 0.02f)
                path.lineTo(mx + fx * s * 0.03f, my + s * 0.06f); path.close()
                c.drawPath(path, fill)
            }
            Species.FROG -> {}
            Species.BUNNY, Species.KITTY -> {
                fill.color = 0xFFFF8FA8.toInt()
                path.reset(); path.moveTo(mx - s * 0.035f, my - s * 0.055f); path.lineTo(mx + s * 0.035f, my - s * 0.055f)
                path.lineTo(mx, my - s * 0.02f); path.close()
                c.drawPath(path, fill)
            }
            else -> { // puppy, fox, panda: dark button nose with a highlight
                val puppy = k == Species.PUPPY
                dot(c, mx, my - s * 0.035f, s * (if (puppy) 0.05f else 0.035f), s * (if (puppy) 0.035f else 0.025f), 0xFF3A2E2E.toInt())
                if (!small) dot(c, mx - s * 0.012f, my - s * 0.045f, s * 0.012f, s * 0.008f, 0x99FFFFFF.toInt())
            }
        }

        // ---- mouth
        line.color = 0xFF5A3A3A.toInt(); line.strokeWidth = s * 0.025f
        when {
            mood == Species.MOOD_DIZZY || mood == Species.MOOD_SAD -> {
                r.set(mx - s * 0.04f, my + s * 0.01f, mx + s * 0.04f, my + s * 0.06f)
                c.drawArc(r, 200f, 140f, false, line) // frown
            }
            mood == Species.MOOD_HAPPY && k != Species.CHICK && k != Species.PIGGY -> {
                fill.color = 0xFFE5587A.toInt()
                r.set(mx - s * 0.05f, my - s * 0.02f, mx + s * 0.05f, my + s * 0.06f)
                c.drawArc(r, 0f, 180f, true, fill)
            }
            k == Species.BUNNY -> {
                wMouth(c, mx, my)
                // buck teeth
                if (!small) for (lr in SIDES) {
                    r.set(mx + (if (lr < 0) -s * 0.028f else s * 0.002f), my + s * 0.005f, mx + (if (lr < 0) -s * 0.002f else s * 0.028f), my + s * 0.05f)
                    fill.color = 0xFFFFFFFF.toInt(); c.drawRect(r, fill)
                    line.strokeWidth = s * 0.008f; c.drawRect(r, line)
                }
            }
            k == Species.KITTY -> {
                wMouth(c, mx, my)
                if (!small) {
                    line.color = 0x88553333.toInt(); line.strokeWidth = s * 0.012f
                    for (lr in SIDES) {
                        if (!visible(lr)) continue
                        for (w in -1..1) c.drawLine(mx + lr * s * 0.08f, my + w * s * 0.018f, mx + lr * s * 0.2f, my + w * s * 0.04f, line)
                    }
                }
            }
            k == Species.PUPPY -> {
                wMouth(c, mx, my)
                dot(c, mx + s * 0.008f, my + s * 0.045f, s * 0.03f, s * 0.04f, 0xFFFF7A9A.toInt()) // tongue out
            }
            k == Species.FOX -> {
                // lopsided smirk
                path.reset()
                path.moveTo(mx - s * 0.04f, my + s * 0.01f)
                path.quadTo(mx, my + s * 0.035f, mx + s * 0.05f, my - s * 0.01f)
                c.drawPath(path, line)
            }
            k == Species.PANDA -> {
                r.set(mx - s * 0.025f, my - s * 0.01f, mx + s * 0.025f, my + s * 0.025f)
                c.drawArc(r, 20f, 140f, false, line)
                if (!small) { // nibbling a bamboo leaf
                    fill.color = 0xFF7BC46A.toInt()
                    c.save(); c.rotate(-30f, mx + s * 0.07f, my + s * 0.02f)
                    r.set(mx + s * 0.03f, my, mx + s * 0.13f, my + s * 0.035f)
                    c.drawOval(r, fill)
                    c.restore()
                    line.color = 0xFF4E8F3E.toInt(); line.strokeWidth = s * 0.012f
                    c.drawLine(mx + s * 0.02f, my + s * 0.025f, mx + s * 0.06f, my + s * 0.015f, line)
                }
            }
            k == Species.PIGGY -> {
                r.set(mx - s * 0.05f, my + s * 0.02f, mx + s * 0.05f, my + s * 0.09f)
                c.drawArc(r, 20f, 140f, false, line) // snout smile
            }
            k == Species.FROG -> {
                r.set(mx - s * 0.17f, my - s * 0.13f, mx + s * 0.17f, my + s * 0.04f)
                c.drawArc(r, 20f, 140f, false, line) // wide grin
            }
            else -> {}
        }
    }

    /** Two big-and-small sparkles that make an eye look glossy. */
    private fun sparkle(c: Canvas, ex: Float, ey: Float, s: Float, small: Boolean, big: Boolean) {
        val r1 = s * (if (big) 0.03f else 0.022f)
        dot(c, ex - s * 0.025f, ey - s * 0.035f, r1, r1, 0xFFFFFFFF.toInt())
        if (!small) dot(c, ex + s * 0.025f, ey + s * 0.035f, s * 0.014f, s * 0.014f, 0xFFFFFFFF.toInt())
    }

    /** A little "w" mouth (cat-style). */
    private fun wMouth(c: Canvas, mx: Float, my: Float) {
        val s = line.strokeWidth / 0.025f
        r.set(mx - s * 0.04f, my - s * 0.03f, mx, my + s * 0.015f)
        c.drawArc(r, 20f, 140f, false, line)
        r.set(mx, my - s * 0.03f, mx + s * 0.04f, my + s * 0.015f)
        c.drawArc(r, 20f, 140f, false, line)
    }
}

/**
 * A live pet for menus: idles with a happy bounce and ear flicks, and [celebrate] plays a
 * jump + spin with a sparkle burst (when it's picked). Optionally sits on a round ID tag.
 */
class PetView(ctx: Context) : android.view.View(ctx) {
    private companion object { const val SHAKE_MS = 2000f }

    var kind = 0
        set(v) { field = v; accent = PET_COLORS[v.coerceIn(0, PET_COLORS.size - 1)]; invalidate() }
    var accent = PET_COLORS[0]
    var tag = 0
    var dance = false
    private val painter = PetPainter()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t0 = android.os.SystemClock.uptimeMillis()
    private var jumpStart = -1L
    private var shakeStart = -1L
    private val notes = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val cheek = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bootyPath = Path()
    private val cheekPath = Path()

    fun celebrate() { shakeStart = -1; jumpStart = android.os.SystemClock.uptimeMillis(); invalidate() }

    /** Turn around, shake that booty to a couple of music notes, and turn back (~2 s). */
    fun shakeBooty() {
        if (jumpStart > 0 || shakeStart > 0) return
        shakeStart = android.os.SystemClock.uptimeMillis()
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val now = android.os.SystemClock.uptimeMillis()
        val time = (now - t0) / 1000f
        var jump = -1f
        if (jumpStart > 0) { jump = (now - jumpStart) / 700f; if (jump > 1f) { jumpStart = -1; jump = -1f } }
        val w = width.toFloat()
        val h = height.toFloat()
        if (tag != 0) Look.drawRoundTag(c, w / 2, h / 2 + w * 0.05f, w / 2f * 0.84f, tag, fill)
        val sz = w * (if (tag != 0) 0.4f else 0.44f)
        val foot = h / 2 + sz * (if (tag != 0) 0.8f else 0.9f)
        var hx = 0.45f
        var hy = 0.9f
        c.save()
        if (shakeStart > 0) {
            val p = (now - shakeStart) / SHAKE_MS
            if (p >= 1f) {
                shakeStart = -1
            } else {
                // swing round to show the back, wiggle, swing back (turning ≤ 0.4 s each way)
                fun ease(v: Float) = v.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
                val turn = Math.PI.toFloat() * (ease(p / 0.18f) - ease((p - 0.82f) / 0.18f))
                val base = atan2(0.45f, 0.9f)
                hx = sin(base + turn)
                hy = cos(base + turn)
                // three hip wiggles (~2.3 Hz, inside the comfort guard), swelling in and out
                val q = ((p - 0.18f) / 0.64f).coerceIn(0f, 1f)
                val amp = (if (Comfort.reduce) 0.35f else 1f) * sin(q * Math.PI.toFloat())
                val wig = sin(q * Math.PI.toFloat() * 2 * 3) * amp
                c.rotate(wig * 11f, w / 2, foot)
                c.translate(wig * sz * 0.07f, 0f)
                c.scale(1f, 1f - abs(wig) * 0.05f, w / 2, foot)
                if (q > 0f && q < 1f) {
                    notes.textSize = sz * 0.32f
                    for (k in 0 until 2) {
                        val f = (q * 1.6f + k * 0.5f) % 1f
                        notes.alpha = (sin(f * Math.PI.toFloat()) * 255).toInt()
                        val side = if (k == 0) -1 else 1
                        c.drawText(if (k == 0) "🎵" else "🎶", w / 2 + side * sz * (0.7f + f * 0.2f), foot - sz * (1.3f + f * 0.6f), notes)
                    }
                }
            }
        }
        painter.draw(c, kind, w / 2, foot, sz, accent, hx, hy, 0f, 0f, time, shadow = true, jump = jump, dance = dance)
        if (shakeStart > 0 && hy < -0.2f) drawBooty(c, w / 2, foot, sz, (-hy - 0.2f) / 0.8f, now)
        c.restore()
        if (isShown) postInvalidateOnAnimation()
    }

    /**
     * The cartoon booty seen from behind: two round cheeks in the pet's fur that puff up as it
     * turns away ([back] 0..1) and jiggle in turn with the wiggle.
     */
    private fun drawBooty(c: Canvas, cx: Float, foot: Float, sz: Float, back: Float, now: Long) {
        val k = Math.floorMod(kind, Species.fur.size)
        val fur = Species.fur[k]
        val p = ((now - shakeStart) / SHAKE_MS - 0.18f) / 0.64f
        val swell = back * (1f + 0.35f * sin(p.coerceIn(0f, 1f) * Math.PI.toFloat())) // bigger mid-shake
        val jig = sin(p.coerceIn(0f, 1f) * Math.PI.toFloat() * 6) * 0.12f
        val r = sz * 0.2f * swell
        val y = foot - sz * 0.26f
        val f = if (fur == 0xFFFFFFFF.toInt() || fur == 0xFFFFF7FA.toInt()) 0.62f else 0.55f
        val ink = android.graphics.Color.rgb(
            (android.graphics.Color.red(fur) * f).toInt(), (android.graphics.Color.green(fur) * f).toInt(), (android.graphics.Color.blue(fur) * f).toInt(),
        )
        // both cheeks as one shape, so the outline runs round the outside only
        bootyPath.reset()
        for (side in intArrayOf(-1, 1)) {
            cheekPath.reset()
            cheekPath.addCircle(cx + side * r * 0.78f, y, r * (1f + side * jig), Path.Direction.CW)
            bootyPath.op(cheekPath, Path.Op.UNION)
        }
        cheek.style = Paint.Style.FILL
        cheek.color = fur
        c.drawPath(bootyPath, cheek)
        cheek.color = 0x55FFFFFF // a little shine on each cheek
        for (side in intArrayOf(-1, 1)) {
            val rr = r * (1f + side * jig)
            c.drawCircle(cx + side * r * 0.78f - rr * 0.3f, y - rr * 0.35f, rr * 0.28f, cheek)
        }
        cheek.style = Paint.Style.STROKE
        cheek.strokeWidth = sz * 0.035f
        cheek.strokeCap = Paint.Cap.ROUND
        cheek.color = ink
        c.drawPath(bootyPath, cheek)
        c.drawLine(cx, y - r * 0.45f, cx, y + r * 0.7f, cheek) // the crease
        cheek.style = Paint.Style.FILL
    }
}
