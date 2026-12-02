package com.turfraiders.game

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import kotlin.random.Random

/**
 * The Pawland look: enamel pet ID tags. Bone-shaped and round tags in bright
 * enamel colours with engraved lettering, hanging on a teal ground scattered
 * with paw prints. Shadows are hard offsets, never blurred.
 */
object Look {
    const val TEAL = 0xFF136F63.toInt()
    const val DEEP = 0xFF0B4A42.toInt()   // shadows and engraving
    const val CREAM = 0xFFFFF8E7.toInt()
    const val SUN = 0xFFFFD166.toInt()     // primary enamel
    const val GUM = 0xFFFF7AA8.toInt()
    const val SKY = 0xFF8FD3FF.toInt()
    const val MINT = 0xFFB8F2C9.toInt()
    const val STEEL = 0xFFD9E2E1.toInt()

    val engrave: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    val script: Typeface = Typeface.create("cursive", Typeface.BOLD)

    /** Paw print in a unit box roughly [-0.5, 0.5] (same footprint as an emoji glyph). */
    val paw: Path = Path().apply {
        addOval(RectF(-0.27f, -0.06f, 0.27f, 0.36f), Path.Direction.CW)
        addCircle(-0.34f, -0.13f, 0.11f, Path.Direction.CW)
        addCircle(-0.13f, -0.33f, 0.12f, Path.Direction.CW)
        addCircle(0.13f, -0.33f, 0.12f, Path.Direction.CW)
        addCircle(0.34f, -0.13f, 0.11f, Path.Direction.CW)
    }

    /** Bone outline filling the rect l..r, t..b. */
    fun bone(p: Path, l: Float, t: Float, r: Float, b: Float) {
        p.reset()
        val h = b - t
        val k = h * 0.26f
        val cy = (t + b) / 2
        p.addRect(l + k, cy - h * 0.34f, r - k, cy + h * 0.34f, Path.Direction.CW)
        for (x in floatArrayOf(l + k, r - k)) {
            p.addCircle(x, cy - h * 0.24f, k, Path.Direction.CW)
            p.addCircle(x, cy + h * 0.24f, k, Path.Direction.CW)
        }
    }

    /**
     * A bone-shaped enamel tag with a hard shadow and engraved, centred [lines].
     * [rot] in degrees around the tag centre.
     */
    fun drawBoneTag(
        c: Canvas, l: Float, t: Float, r: Float, b: Float, color: Int, lines: List<String>, textSize: Float,
        fill: Paint, path: Path, rot: Float = 0f, drop: Float = (b - t) * 0.07f, ink: Int = DEEP,
    ) {
        c.save()
        c.rotate(rot, (l + r) / 2, (t + b) / 2)
        fill.style = Paint.Style.FILL
        fill.color = DEEP
        bone(path, l, t + drop, r, b + drop)
        c.drawPath(path, fill)
        fill.color = color
        bone(path, l, t, r, b)
        c.drawPath(path, fill)
        engraveLines(c, (l + r) / 2, (t + b) / 2, lines, textSize, ink, fill)
        c.restore()
    }

    /** A round tag with the little ring hole at the top. */
    fun drawRoundTag(c: Canvas, cx: Float, cy: Float, rad: Float, color: Int, fill: Paint, rot: Float = 0f, drop: Float = rad * 0.08f) {
        c.save()
        c.rotate(rot, cx, cy - rad * 1.12f)
        fill.style = Paint.Style.FILL
        // ring
        fill.color = STEEL
        c.drawCircle(cx, cy - rad * 1.12f, rad * 0.2f, fill)
        fill.color = DEEP
        c.drawCircle(cx, cy + drop, rad, fill)
        fill.color = color
        c.drawCircle(cx, cy, rad, fill)
        fill.color = DEEP
        c.drawCircle(cx, cy - rad * 0.8f, rad * 0.09f, fill)
        fill.style = Paint.Style.STROKE
        fill.strokeWidth = rad * 0.05f
        fill.color = 0x33000000
        c.drawCircle(cx, cy, rad * 0.88f, fill)
        fill.style = Paint.Style.FILL
        c.restore()
    }

    fun engraveLines(c: Canvas, cx: Float, cy: Float, lines: List<String>, size: Float, ink: Int, fill: Paint) {
        if (lines.isEmpty()) return
        val oldTf = fill.typeface
        val oldAlign = fill.textAlign
        fill.typeface = engrave
        fill.textAlign = Paint.Align.CENTER
        fill.textSize = size
        val lh = size * 1.05f
        val y0 = cy - (lines.size - 1) * lh / 2f + size * 0.35f
        lines.forEachIndexed { k, s ->
            // a 1px light lip under the cut makes it read as engraved
            fill.color = 0x66FFFFFF
            c.drawText(s, cx, y0 + k * lh + size * 0.06f, fill)
            fill.color = ink
            c.drawText(s, cx, y0 + k * lh, fill)
        }
        fill.typeface = oldTf
        fill.textAlign = oldAlign
    }

    /** Page background: teal with a meandering track of paw prints. */
    class Backdrop(private val dp: Float, private val seed: Int = 7) : Drawable() {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun draw(c: Canvas) {
            val b = bounds
            c.drawColor(TEAL)
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            val rnd = Random(seed)
            fill.color = 0x1FFFFFFF
            // two wandering tracks, like a pet crossed the screen
            for (track in 0..1) {
                var x = if (track == 0) w * 0.12f else w * 0.86f
                var y = h + 20 * dp
                var a = -Math.PI.toFloat() / 2 + (if (track == 0) 0.25f else -0.25f)
                var step = 0
                while (y > -40 * dp) {
                    a += (rnd.nextFloat() - 0.5f) * 0.35f
                    val side = if (step % 2 == 0) 1f else -1f
                    val nx = -kotlin.math.sin(a) * 9 * dp * side
                    val ny = kotlin.math.cos(a) * 9 * dp * side
                    c.save()
                    c.translate(x + nx, y + ny)
                    c.rotate(Math.toDegrees(a.toDouble()).toFloat() + 90f)
                    c.scale(26 * dp, 26 * dp)
                    c.drawPath(paw, fill)
                    c.restore()
                    x += kotlin.math.cos(a) * 30 * dp
                    y += kotlin.math.sin(a) * 30 * dp
                    x = x.coerceIn(10 * dp, w - 10 * dp)
                    step++
                }
            }
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.OPAQUE
    }

    /** Round pet tag as a view background (character portrait). */
    class RoundTagBg(private val color: Int) : Drawable() {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun draw(c: Canvas) {
            val b = bounds
            val rad = b.width() / 2f * 0.84f
            drawRoundTag(c, b.exactCenterX(), b.exactCenterY() + rad * 0.12f, rad, color, fill)
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    /** Bone-shaped tag as a view background (the hero Play button). */
    class BoneBg(private val color: Int) : Drawable() {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        var pressed = false
            set(v) { field = v; invalidateSelf() }
        override fun draw(c: Canvas) {
            val b = bounds
            val drop = b.height() * 0.08f
            val off = if (pressed) drop else 0f
            fill.color = DEEP
            bone(path, b.left.toFloat(), b.top + drop, b.right.toFloat(), b.bottom.toFloat())
            c.drawPath(path, fill)
            fill.color = color
            bone(path, b.left.toFloat(), b.top + off, b.right.toFloat(), b.bottom - drop + off)
            c.drawPath(path, fill)
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    /** Flat enamel slab with a hard offset shadow; translucent colours get no shadow. */
    class Slab(private val color: Int, private val radius: Float, private val drop: Float) : Drawable() {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()
        var pressed = false
            set(v) { field = v; invalidateSelf() }
        override fun draw(c: Canvas) {
            val b = bounds
            val solid = Color.alpha(color) == 255
            if (!solid) {
                fill.color = color
                r.set(b)
                c.drawRoundRect(r, radius, radius, fill)
                return
            }
            val off = if (pressed) drop else 0f
            fill.color = DEEP
            r.set(b.left.toFloat(), b.top + drop, b.right.toFloat(), b.bottom.toFloat())
            c.drawRoundRect(r, radius, radius, fill)
            fill.color = color
            r.set(b.left.toFloat(), b.top + off, b.right.toFloat(), b.bottom - drop + off)
            c.drawRoundRect(r, radius, radius, fill)
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    fun isLight(c: Int) = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000 > 165
}
