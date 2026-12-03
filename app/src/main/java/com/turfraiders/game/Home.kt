package com.turfraiders.game

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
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
import android.os.SystemClock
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
            val sky = intArrayOf(SKY_TOP, SKY_MID, SKY_MID, SKY_TOP)
            fill.shader = LinearGradient(0f, 0f, 0f, h, sky, floatArrayOf(0f, 0.45f, 0.7f, 1f), Shader.TileMode.CLAMP)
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
    class Outlined(
        ctx: Context,
        var text: String,
        private val sizeSp: Float,
        private val color: Int = 0xFFFFFFFF.toInt(),
        private val outline: Int = INK,
    ) : View(ctx) {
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
            set(v) { field = v; invalidate() }
        var progress = 0f
            set(v) { field = v; invalidate() }
        var barText = ""
            set(v) { field = v; invalidate() }
        var badge = ""
            set(v) { field = v; invalidate() }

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
                for (k in 0 until 10) {
                    c.drawCircle(r.left + rnd.nextFloat() * r.width(), r.top + rnd.nextFloat() * r.height(), (2 + rnd.nextFloat() * 3) * dp, fill)
                }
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
     * A floating chunk of an area, cut from its real map shape and seen at a slant, with its
     * own ground colours and props. It bobs in the sky over drifting clouds, its props sway and
     * little stars twinkle. A locked area is drained of colour under a padlock; [unlock] shakes
     * the lock off and floods the colour back in. Children (your pet) sit on top and bob along.
     */
    class Island(ctx: Context) : FrameLayout(ctx) {
        private val dp = ctx.resources.displayMetrics.density
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val p = Path()
        private val emoji = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
        private val radii = FloatArray(RAYS)
        private val t0 = SystemClock.uptimeMillis()
        private var shakeStart = -1L
        private var unlockStart = -1L
        private var onUnlocked: (() -> Unit)? = null
        private val grey = ColorMatrix()

        var level: Level = Levels.all[0]
            set(v) { field = v; measureShape(); invalidate() }
        /** 1 = locked (grey, padlock), 0 = open. */
        var locked = 0f
            set(v) { field = v; invalidate() }
        /** Static when the player asked for reduced motion. */
        var calm = false

        init { setWillNotDraw(false); clipChildren = false; clipToPadding = false; measureShape() }

        /** Outer silhouette of the area shape: march each ray out from the middle, once per area. */
        private fun measureShape() {
            for (k in 0 until RAYS) {
                val a = k * (Math.PI * 2 / RAYS)
                val du = cos(a).toFloat()
                val dv = sin(a).toFloat()
                var last = 0.35f
                var t = 0.02f
                while (t < 1.42f) {
                    if (level.shape(du * t, dv * t)) last = t
                    t += 0.02f
                }
                radii[k] = last / 1.2f
            }
        }

        private fun outline(cx: Float, cy: Float, rx: Float, ry: Float) {
            p.reset()
            for (k in 0 until RAYS) {
                val a = k * (Math.PI * 2 / RAYS)
                val x = cx + cos(a).toFloat() * radii[k] * rx
                val y = cy + sin(a).toFloat() * radii[k] * ry
                if (k == 0) p.moveTo(x, y) else p.lineTo(x, y)
            }
            p.close()
        }

        /** Wobble the padlock: "not yet!" */
        fun shakeLock() { shakeStart = SystemClock.uptimeMillis(); invalidate() }

        /** Shake the lock loose, fling it away with a burst of sparkles and pour the colour back in. */
        fun unlock(done: () -> Unit) {
            onUnlocked = done
            unlockStart = SystemClock.uptimeMillis()
            invalidate()
        }

        private val time get() = if (calm) 0f else (SystemClock.uptimeMillis() - t0) / 1000f
        private val bob get() = sin(time * 1.7f) * 5 * dp

        override fun draw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val time = time
            // clouds drift beneath, in front of the sky but behind the island
            fill.colorFilter = null
            fill.color = 0xB3FFFFFF.toInt()
            for (k in 0 until 2) {
                val speed = 14f + k * 9f
                val span = w + 160 * dp
                val x = ((time * speed * dp + k * span * 0.55f) % span) - 80 * dp
                val y = h * (0.84f + k * 0.1f)
                val s = (1f - k * 0.3f) * dp
                c.drawCircle(x, y, 20 * s, fill); c.drawCircle(x + 24 * s, y - 8 * s, 24 * s, fill)
                c.drawCircle(x + 50 * s, y, 18 * s, fill); c.drawRect(x, y, x + 50 * s, y + 18 * s, fill)
            }
            // a soft shadow that tightens as the island rises
            val lift = (bob + 5 * dp) / (10 * dp)
            fill.color = 0x22000040
            c.drawOval(w * (0.16f + lift * 0.03f), h * 0.86f, w * (0.84f - lift * 0.03f), h * 0.97f, fill)
            c.save()
            c.translate(0f, bob)
            super.draw(c)
            c.restore()
            if (!calm || unlockStart > 0 || shakeStart > 0) postInvalidateOnAnimation()
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val cx = w / 2
            val cy = h * 0.62f
            val rx = w * 0.46f
            val ry = h * 0.3f
            val depth = 18 * dp
            val time = time
            val now = SystemClock.uptimeMillis()

            // unlock timeline: 0..0.3 shake, 0.3..1 lock flies off while the colour returns
            var u = -1f
            if (unlockStart > 0) {
                u = (now - unlockStart) / 1700f
                if (u >= 1f) {
                    unlockStart = -1; u = -1f; locked = 0f
                    onUnlocked?.let { onUnlocked = null; post(it) }
                }
            }
            val drain = if (u >= 0f) (1f - ((u - 0.3f) / 0.5f).coerceIn(0f, 1f)) else locked
            grey.setSaturation(1f - drain * 0.85f)
            val filter = if (drain > 0f) ColorMatrixColorFilter(grey) else null
            fill.colorFilter = filter
            emoji.colorFilter = filter

            fill.pathEffect = CornerPathEffect(14 * dp)
            fill.color = level.cliff
            for (k in 6 downTo 1) { outline(cx, cy + depth * k / 6f, rx, ry); c.drawPath(p, fill) }
            outline(cx, cy, rx, ry)
            fill.color = level.ground; c.drawPath(p, fill)
            fill.style = Paint.Style.STROKE; fill.strokeWidth = 3 * dp; fill.color = 0x55FFFFFF
            c.drawPath(p, fill)
            fill.style = Paint.Style.FILL
            fill.pathEffect = null
            // speckles and the area's own props, each swaying on its own beat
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
                    val x = cx + cos(a) * rx * 0.62f
                    val y = cy + sin(a) * ry * 0.55f + 9 * dp
                    c.save()
                    c.translate(x, y - abs(sin(time * 2.2f + k * 1.3f)) * 4 * dp)
                    c.rotate(sin(time * 1.6f + k) * 7f)
                    c.drawText(level.deco[k % level.deco.size], 0f, 0f, emoji)
                    c.restore()
                }
            }
            fill.colorFilter = null
            emoji.colorFilter = null
            // twinkles over an open island
            if (drain < 1f && !calm) {
                val tw = Random(level.id + 77)
                for (k in 0 until 5) {
                    val a = (sin(time * 2.4f + k * 2.1f) + 1f) / 2f
                    sparkle(c, w * (0.12f + tw.nextFloat() * 0.76f), h * (0.08f + tw.nextFloat() * 0.4f), (3 + a * 5) * dp, (a * 200 * (1f - drain)).toInt())
                }
            }
            if (drain > 0f || u >= 0f) drawLock(c, cx, cy - 26 * dp, now, u)
        }

        private fun sparkle(c: Canvas, x: Float, y: Float, r: Float, alpha: Int) {
            if (alpha <= 0) return
            fill.color = (alpha.coerceIn(0, 255) shl 24) or 0xFFFFFF
            p.reset()
            p.moveTo(x, y - r); p.quadTo(x, y, x + r, y); p.quadTo(x, y, x, y + r); p.quadTo(x, y, x - r, y); p.quadTo(x, y, x, y - r)
            c.drawPath(p, fill)
        }

        private fun drawLock(c: Canvas, x: Float, y0: Float, now: Long, u: Float) {
            var rot = 0f
            var y = y0 + sin(time * 2f) * 3 * dp
            var scale = 1f
            var alpha = 255
            var shackleUp = 0f
            if (shakeStart > 0) {
                val s = (now - shakeStart) / 500f
                if (s >= 1f) shakeStart = -1 else rot = sin(s * 25f) * 14f * (1f - s)
            }
            if (u >= 0f) {
                if (u < 0.3f) {
                    rot = sin(u * 80f) * 12f * (u / 0.3f)
                } else {
                    val f = (u - 0.3f) / 0.7f
                    shackleUp = (f * 4f).coerceAtMost(1f)
                    y -= f * f * 140 * dp
                    scale = 1f + f * 0.6f
                    alpha = ((1f - f) * 255).toInt()
                    rot = f * 40f
                    burst(c, x, y0, f)
                }
            }
            c.save()
            c.translate(x, y)
            c.rotate(rot)
            c.scale(scale, scale)
            val a = alpha.coerceIn(0, 255)
            fill.color = (a shl 24) or 0x16307A
            fill.style = Paint.Style.STROKE; fill.strokeWidth = 9 * dp; fill.strokeCap = Paint.Cap.ROUND
            val rise = shackleUp * 12 * dp
            c.drawArc(-17 * dp, -42 * dp - rise, 17 * dp, -6 * dp - rise, 180f, 180f, false, fill)
            c.drawLine(17 * dp, -24 * dp - rise, 17 * dp, -6 * dp - rise * 0.2f, fill)
            if (shackleUp < 0.5f) c.drawLine(-17 * dp, -24 * dp - rise, -17 * dp, -6 * dp, fill)
            fill.strokeWidth = 5 * dp; fill.color = (a shl 24) or 0xD9E2E1
            c.drawArc(-17 * dp, -42 * dp - rise, 17 * dp, -6 * dp - rise, 180f, 180f, false, fill)
            fill.style = Paint.Style.FILL
            fill.color = (a shl 24) or 0x16307A
            c.drawRoundRect(-30 * dp, -14 * dp, 30 * dp, 32 * dp, 10 * dp, 10 * dp, fill)
            fill.color = (a shl 24) or 0xFFD23A
            c.drawRoundRect(-26 * dp, -10 * dp, 26 * dp, 28 * dp, 8 * dp, 8 * dp, fill)
            fill.color = (a / 2 shl 24) or 0xFFFFFF
            c.drawRoundRect(-22 * dp, -7 * dp, -8 * dp, 0f, 4 * dp, 4 * dp, fill)
            fill.color = (a shl 24) or 0x16307A
            c.drawCircle(0f, 6 * dp, 5 * dp, fill)
            c.drawRect(-2 * dp, 6 * dp, 2 * dp, 18 * dp, fill)
            c.restore()
        }

        private fun burst(c: Canvas, x: Float, y: Float, f: Float) {
            val n = 14
            for (k in 0 until n) {
                val a = k * 6.283f / n
                val d = (20 + f * 130) * dp
                sparkle(c, x + cos(a) * d, y + sin(a) * d * 0.7f, (9 - f * 6) * dp, ((1f - f) * 255).toInt())
            }
        }

        private companion object { const val RAYS = 72 }
    }

    /**
     * The road through the Pet World: one stop per area, joined by a path that is solid where
     * it's open and dashed past the last unlocked stop. The chosen stop is ringed; tap to pick.
     */
    class Trail(ctx: Context) : View(ctx) {
        private val dp = ctx.resources.displayMetrics.density
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val emoji = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
        private val dash = android.graphics.DashPathEffect(floatArrayOf(6f, 6f), 0f)
        private var popId = -1
        private var popStart = 0L

        /** Areas you can play: everything up to and including this one. */
        var open = 0
            set(v) { field = v; invalidate() }
        var selected = 0
            set(v) { field = v; invalidate() }
        var stars: (Int) -> Int = { 0 }
        var onPick: (Int) -> Unit = {}

        /** A little bounce on a stop (it just opened). */
        fun pop(id: Int) { popId = id; popStart = SystemClock.uptimeMillis(); invalidate() }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), (58 * dp).toInt())

        private fun xOf(id: Int): Float {
            val n = Levels.all.size
            val pad = 26 * dp
            return pad + (width - pad * 2) * id / (n - 1f)
        }

        @android.annotation.SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
            if (e.actionMasked == android.view.MotionEvent.ACTION_UP) {
                val id = Levels.all.indices.minByOrNull { abs(xOf(it) - e.x) } ?: return true
                onPick(id)
            }
            return true
        }

        override fun onDraw(c: Canvas) {
            val n = Levels.all.size
            val y = height / 2f
            fill.strokeWidth = 4 * dp
            fill.style = Paint.Style.STROKE
            for (k in 0 until n - 1) {
                val on = k + 1 <= open
                fill.color = if (on) 0xFFFFFFFF.toInt() else 0x88FFFFFF.toInt()
                fill.pathEffect = if (on) null else dash
                c.drawLine(xOf(k), y, xOf(k + 1), y, fill)
            }
            fill.pathEffect = null
            fill.style = Paint.Style.FILL
            val now = SystemClock.uptimeMillis()
            for (k in 0 until n) {
                val x = xOf(k)
                var r = (if (k == selected) 20 else 15) * dp
                if (k == popId) {
                    val f = (now - popStart) / 600f
                    if (f >= 1f) popId = -1 else { r *= 1f + sin(f * Math.PI.toFloat()) * 0.45f; postInvalidateOnAnimation() }
                }
                val isOpen = k <= open
                if (k == selected) {
                    fill.color = INK
                    c.drawCircle(x, y + 2 * dp, r + 4 * dp, fill)
                    fill.color = 0xFFFFFFFF.toInt()
                    c.drawCircle(x, y, r + 4 * dp, fill)
                }
                fill.color = when {
                    !isOpen -> 0xFF8DA6C9.toInt()
                    stars(k) > 0 -> GOLD
                    else -> 0xFF7DF0C8.toInt()
                }
                c.drawCircle(x, y, r, fill)
                emoji.textSize = r * 1.05f
                c.drawText(if (isOpen) Levels.all[k].emoji else "🔒", x, y + r * 0.38f, emoji)
            }
        }
    }

    private fun abs(v: Float) = kotlin.math.abs(v)
}
