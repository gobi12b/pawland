package com.turfraiders.game

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.CornerPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.view.View
import android.widget.FrameLayout
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random

/**
 * The home screen's look: a bright, glowing sky with your pet standing on a floating
 * chunk of its next area, chunky glossy buttons, outlined lettering and navy pills.
 */
object Home {
    const val SKY_TOP = 0xFF2F86E8.toInt()
    const val SKY_MID = 0xFF59C4F4.toInt()
    const val GLOW = 0xFF8EF0EC.toInt()
    const val NAVY = 0xFF1B3F9E.toInt()
    const val INK = 0xFF16307A.toInt()
    const val BAR = 0xFF2453C4.toInt()
    const val LEAF = 0xFF8BE36A.toInt()
    const val LEAF_DARK = 0xFF3FA83A.toInt()
    const val ICE = 0xFFB9E3FF.toInt()
    const val ICE_DARK = 0xFF5E9FD8.toInt()
    const val GOLD = 0xFFFFD23A.toInt()

    val chunky: Typeface = Typeface.create("sans-serif-black", Typeface.BOLD)

    /** Sky gradient, a soft glow behind the island, and huge faint paw prints drifting about. */
    class Backdrop : Drawable() {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val m = android.graphics.Matrix()
        private val p = Path()

        override fun draw(c: Canvas) {
            val w = bounds.width().toFloat()
            val h = bounds.height().toFloat()
            fill.color = 0xFFFFFFFF.toInt() // a shader still takes the paint's alpha
            fill.shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(SKY_TOP, SKY_MID, SKY_MID, SKY_TOP), floatArrayOf(0f, 0.45f, 0.7f, 1f), Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w, h, fill)
            fill.shader = RadialGradient(w / 2, h * 0.5f, w * 0.75f, intArrayOf(GLOW, 0x008EF0EC), null, Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w, h, fill)
            fill.shader = null
            // giant, barely-there paws like continents on a map
            val rnd = Random(11)
            fill.color = 0x14FFFFFF
            for (k in 0 until 7) {
                val s = w * (0.35f + rnd.nextFloat() * 0.35f)
                m.reset()
                m.postScale(s, s)
                m.postRotate(rnd.nextFloat() * 360f)
                m.postTranslate(rnd.nextFloat() * w, (k + rnd.nextFloat()) / 7f * h)
                Look.paw.transform(m, p)
                c.drawPath(p, fill)
            }
        }
        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(cf: ColorFilter?) = Unit
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.OPAQUE
    }

    /** The big round glossy Play button. */
    class PlayBall(private val dp: Float) : Drawable() {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val tri = Path()
        var pressed = false
            set(v) { field = v; invalidateSelf() }

        override fun draw(c: Canvas) {
            val b = bounds
            val drop = 7 * dp
            val r = (b.width().coerceAtMost(b.height()) - drop) / 2f - 3 * dp
            val cx = b.exactCenterX()
            val cy = b.top + 3 * dp + r + (if (pressed) drop * 0.7f else 0f)
            fill.shader = null
            fill.color = 0xFFC98400.toInt()
            c.drawCircle(cx, b.top + 3 * dp + r + drop, r + 3 * dp, fill)
            fill.color = 0xFFFFFFFF.toInt()
            c.drawCircle(cx, cy, r + 3 * dp, fill)
            fill.shader = RadialGradient(cx - r * 0.3f, cy - r * 0.35f, r * 1.4f,
                intArrayOf(0xFFFFF7A8.toInt(), 0xFFFFE04A.toInt(), 0xFFF6B800.toInt()), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r, fill)
            fill.shader = null
            // glossy highlights
            fill.color = 0xAAFFFFFF.toInt()
            c.drawOval(cx - r * 0.62f, cy - r * 0.78f, cx - r * 0.18f, cy - r * 0.42f, fill)
            fill.color = 0x66FFFFFF
            c.drawCircle(cx + r * 0.05f, cy - r * 0.72f, r * 0.08f, fill)
            // play triangle with a soft shade beneath
            val t = r * 0.42f
            fun triangle(dx: Float, dy: Float) {
                tri.reset()
                tri.moveTo(cx - t * 0.6f + dx, cy - t + dy)
                tri.lineTo(cx + t * 1.0f + dx, cy + dy)
                tri.lineTo(cx - t * 0.6f + dx, cy + t + dy)
                tri.close()
            }
            fill.pathEffect = CornerPathEffect(t * 0.3f)
            fill.color = 0x55B07A00
            triangle(0f, 4 * dp); c.drawPath(tri, fill)
            fill.color = 0xFFFFFFFF.toInt()
            triangle(0f, 0f); c.drawPath(tri, fill)
            fill.color = 0xFF3B5BD6.toInt()
            fill.style = Paint.Style.STROKE
            fill.strokeWidth = 3 * dp
            c.drawPath(tri, fill)
            fill.style = Paint.Style.FILL
            fill.pathEffect = null
        }
        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(cf: ColorFilter?) = Unit
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    /**
     * A chunky side panel that runs off the screen edge, with a slanted inner side
     * pointing at the Play button. [leftSide] decides which edge it hangs from.
     */
    class SidePanel(private val dp: Float, private val top: Int, private val bottom: Int, private val shade: Int, private val leftSide: Boolean) : Drawable() {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val p = Path()
        var pressed = false
            set(v) { field = v; invalidateSelf() }

        private fun shape(off: Float, h: Float) {
            val w = bounds.width().toFloat()
            val l = bounds.left.toFloat()
            val t = bounds.top.toFloat() + off
            val ext = 40 * dp
            p.reset()
            if (leftSide) {
                p.moveTo(l - ext, t + 10 * dp); p.lineTo(l + w * 0.72f, t); p.lineTo(l + w, t + h * 0.55f)
                p.lineTo(l + w * 0.86f, t + h); p.lineTo(l - ext, t + h)
            } else {
                p.moveTo(l + w + ext, t + 10 * dp); p.lineTo(l + w * 0.28f, t); p.lineTo(l, t + h * 0.55f)
                p.lineTo(l + w * 0.14f, t + h); p.lineTo(l + w + ext, t + h)
            }
            p.close()
        }

        override fun draw(c: Canvas) {
            val drop = 6 * dp
            val h = bounds.height() - drop
            fill.pathEffect = CornerPathEffect(18 * dp)
            fill.shader = null
            fill.color = shade
            shape(drop, h); c.drawPath(p, fill)
            shape(if (pressed) drop * 0.7f else 0f, h)
            fill.shader = LinearGradient(0f, bounds.top.toFloat(), 0f, bounds.bottom.toFloat(), top, bottom, Shader.TileMode.CLAMP)
            c.drawPath(p, fill)
            fill.shader = null
            fill.style = Paint.Style.STROKE
            fill.strokeWidth = 3 * dp
            fill.color = 0xFFFFFFFF.toInt()
            c.drawPath(p, fill)
            fill.style = Paint.Style.FILL
        }
        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(cf: ColorFilter?) = Unit
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    /** Bold lettering with a thick outline, like a sticker. */
    class Outlined(ctx: Context, var text: String, private val sizeSp: Float, private val color: Int = 0xFFFFFFFF.toInt(), private val outline: Int = INK) : View(ctx) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = chunky
            textAlign = Paint.Align.CENTER
            textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, sizeSp, ctx.resources.displayMetrics)
            strokeJoin = Paint.Join.ROUND
        }

        fun set(s: String) { text = s; contentDescription = s; requestLayout(); invalidate() }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val pad = paint.textSize * 0.2f
            val w = paint.measureText(text) + pad * 2
            val h = paint.fontMetrics.let { it.descent - it.ascent } + pad
            setMeasuredDimension(resolveSize(w.toInt(), widthMeasureSpec), resolveSize(h.toInt(), heightMeasureSpec))
        }

        override fun onDraw(c: Canvas) {
            val fm = paint.fontMetrics
            val y = height / 2f - (fm.ascent + fm.descent) / 2f
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = paint.textSize * 0.2f
            paint.color = outline
            c.drawText(text, width / 2f, y + paint.textSize * 0.06f, paint)
            c.drawText(text, width / 2f, y, paint)
            paint.style = Paint.Style.FILL
            paint.color = color
            c.drawText(text, width / 2f, y, paint)
        }
    }

    /**
     * Speech-bubble progress tag over the island: area name, a bar for how far through the
     * Pet World you are, and the area's emoji on a little badge at the end of the bar.
     */
    class AreaBubble(ctx: Context) : View(ctx) {
        private val dp = ctx.resources.displayMetrics.density
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = chunky; textAlign = Paint.Align.CENTER; strokeJoin = Paint.Join.ROUND }
        private val r = RectF()
        private val p = Path()
        var title = ""
        var progress = 0f
        var barText = ""
        var badge = ""

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
            setMeasuredDimension((250 * dp).toInt(), (96 * dp).toInt())

        private fun outlined(c: Canvas, s: String, x: Float, y: Float, size: Float) {
            text.textSize = size
            text.style = Paint.Style.STROKE; text.strokeWidth = size * 0.2f; text.color = INK
            c.drawText(s, x, y + size * 0.05f, text)
            c.drawText(s, x, y, text)
            text.style = Paint.Style.FILL; text.color = 0xFFFFFFFF.toInt()
            c.drawText(s, x, y, text)
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val cx = w / 2
            outlined(c, title, cx, 26 * dp, 24 * dp)
            // the bubble: white frame + pointer
            val top = 36 * dp
            val bh = 40 * dp
            val left = 10 * dp
            val right = w - 34 * dp
            fill.color = 0x33102A70
            r.set(left, top + 4 * dp, right, top + bh + 4 * dp); c.drawRoundRect(r, bh / 2, bh / 2, fill)
            fill.color = 0xFFFFFFFF.toInt()
            r.set(left, top, right, top + bh); c.drawRoundRect(r, bh / 2, bh / 2, fill)
            p.reset()
            p.moveTo(cx - 10 * dp, top + bh - 2 * dp); p.lineTo(cx, top + bh + 12 * dp); p.lineTo(cx + 10 * dp, top + bh - 2 * dp); p.close()
            c.drawPath(p, fill)
            // the bar
            val ins = 5 * dp
            r.set(left + ins, top + ins, right - ins, top + bh - ins)
            val rad = r.height() / 2
            fill.color = BAR
            c.drawRoundRect(r, rad, rad, fill)
            val full = r.right
            r.right = r.left + max(r.height(), r.width() * progress.coerceIn(0f, 1f))
            if (progress > 0f) {
                fill.color = 0xFF7DF0C8.toInt()
                c.drawRoundRect(r, rad, rad, fill)
                fill.color = 0x55FFFFFF
                val rnd = Random(3)
                c.save(); c.clipRect(r)
                for (k in 0 until 10) c.drawCircle(r.left + rnd.nextFloat() * r.width(), r.top + rnd.nextFloat() * r.height(), (2 + rnd.nextFloat() * 3) * dp, fill)
                c.restore()
            }
            outlined(c, barText, (left + full) / 2, top + bh / 2 + 7 * dp, 19 * dp)
            // badge on the end
            val bx = w - 30 * dp
            val by = top + bh / 2
            fill.color = 0xFFFFFFFF.toInt(); c.drawCircle(bx, by, 22 * dp, fill)
            fill.color = GOLD; c.drawCircle(bx, by, 18 * dp, fill)
            text.style = Paint.Style.FILL; text.textSize = 20 * dp; text.color = 0xFF000000.toInt()
            c.drawText(badge, bx, by + 7 * dp, text)
        }
    }

    /**
     * A floating chunk of the next area, cut from its real map shape and seen at a slant,
     * with its own ground colours and a few of its decorations. Children (your pet) sit on top.
     */
    class Island(ctx: Context) : FrameLayout(ctx) {
        private val dp = ctx.resources.displayMetrics.density
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val p = Path()
        private val emoji = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
        var level: Level = Levels.all[0]
            set(v) { field = v; invalidate() }

        init { setWillNotDraw(false); clipChildren = false; clipToPadding = false }

        /** Outer silhouette of the area shape: march each ray out from the middle. */
        private fun outline(cx: Float, cy: Float, rx: Float, ry: Float) {
            p.reset()
            val n = 72
            for (k in 0 until n) {
                val a = k * (Math.PI * 2 / n)
                val du = cos(a).toFloat()
                val dv = sin(a).toFloat()
                var last = 0.35f
                var t = 0.02f
                while (t < 1.42f) {
                    if (level.shape(du * t, dv * t)) last = t
                    t += 0.02f
                }
                val x = cx + du * last / 1.2f * rx
                val y = cy + dv * last / 1.2f * ry
                if (k == 0) p.moveTo(x, y) else p.lineTo(x, y)
            }
            p.close()
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val cx = w / 2
            val cy = h * 0.62f
            val rx = w * 0.46f
            val ry = h * 0.3f
            val depth = 18 * dp
            fill.pathEffect = CornerPathEffect(14 * dp)
            fill.color = 0x22000040
            outline(cx, cy + depth + 16 * dp, rx * 0.95f, ry * 0.8f); c.drawPath(p, fill)
            fill.color = level.cliff
            for (k in 6 downTo 1) { outline(cx, cy + depth * k / 6f, rx, ry); c.drawPath(p, fill) }
            outline(cx, cy, rx, ry)
            fill.color = level.ground; c.drawPath(p, fill)
            fill.style = Paint.Style.STROKE; fill.strokeWidth = 3 * dp; fill.color = 0x55FFFFFF
            c.drawPath(p, fill)
            fill.style = Paint.Style.FILL
            fill.pathEffect = null
            // a few speckles and the area's own props
            val rnd = Random(level.id * 31 + 5)
            fill.color = level.groundDeco
            for (k in 0 until 14) {
                val a = rnd.nextFloat() * 6.283f
                val d = 0.2f + rnd.nextFloat() * 0.6f
                c.drawCircle(cx + cos(a) * d * rx * 0.8f, cy + sin(a) * d * ry * 0.8f, (2 + rnd.nextFloat() * 3) * dp, fill)
            }
            if (level.deco.isNotEmpty()) {
                emoji.textSize = 26 * dp
                for (k in 0 until 4) {
                    val a = (k / 4f + 0.13f) * 6.283f
                    c.drawText(level.deco[k % level.deco.size], cx + cos(a) * rx * 0.62f, cy + sin(a) * ry * 0.55f + 9 * dp, emoji)
                }
            }
        }
    }
}
