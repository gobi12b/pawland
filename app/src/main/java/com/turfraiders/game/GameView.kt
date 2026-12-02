package com.turfraiders.game

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowInsets
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

@SuppressLint("ViewConstructor")
class GameView(ctx: Context, val session: GameSession, private val listener: Listener) :
    SurfaceView(ctx), SurfaceHolder.Callback {

    interface Listener {
        /** "retry", "next", "menu", "rematch", "lobby" */
        fun onAction(action: String)
    }

    @Volatile private var running = false
    private val dp = resources.displayMetrics.density
    private val level = session.engine.level
    private val smoothRemote = session is ClientSession
    private val local = session is LocalSession
    private val prefs = ctx.getSharedPreferences("heartland", Context.MODE_PRIVATE)
    @Volatile private var safeTop = 24f * resources.displayMetrics.density

    // 45-degree view: the ground is drawn through a fixed perspective matrix; pets,
    // names and effects are projected to a screen point and drawn upright (billboards).
    private val tilt = prefs.getBoolean("view3d", true)
    private val tiltM = android.graphics.Matrix()
    private val tiltInv = android.graphics.Matrix()
    private var projL = 1f
    private var projCy = 0f
    private var pX = 0f      // last projected point
    private var pY = 0f
    private var pK = 1f      // depth scale there (1 = same as flat view)
    private var viewL = 0f
    private var viewR = 0f
    private var viewT = 0f
    private var viewB = 0f
    private val quad = FloatArray(8)
    private val quadDst = FloatArray(8)
    private var frameDt = 0.016f
    private var lastPillKey = Int.MIN_VALUE
    private var pillLabel = ""
    private var rankTimer = 0f
    private var myRank = 1
    private var rankCount = 1
    private var rankLabel = ""
    private val rankRows = ArrayList<Player>()
    @Volatile private var lbExpanded = false

    // Pause: solo really stops the world; party only shows the card (the host keeps going)
    @Volatile private var paused = false
    @Volatile private var resumeReq = false
    @Volatile private var pauseReq = false
    private var hasRun = false
    private var pauseT = 0f
    private val pauseBtn = RectF()
    private val lbRect = RectF()
    private var hudBottom = 0f
    private var survived = 0f
    private var koFollow = 0
    private var topDist = 10f      // world distance from camera centre to the top of the screen
    private val capT = FloatArray(Rules.MAX_PLAYER_ID + 1) { -9f }
    private var frameMs = 0f
    private var frameN = 0
    private var frameLogT = 0f

    // Camera
    private var camX = 0f
    private var camY = 0f
    private var u = 60f // pixels per world unit
    private var zoom = 1f
    private var camInit = false
    private var lookX = 0f
    private var lookY = 0f
    private var shakeT = 9f
    private val camSX = Spring()
    private val camSY = Spring()
    private val zoomSpring = Spring(1f)
    private val lookSX = Spring()
    private val lookSY = Spring()
    private val koPan = LimitedPan()
    private var koCut = 0f
    private var koCutDone = true
    private val dangerGuard = FlashGuard()
    private val dimGuard = FlashGuard()
    private val cutGuard = FlashGuard()
    private var threatShown = false
    private var threatShownT = 0f
    private val amberT = FloatArray(Rules.MAX_PLAYER_ID + 1) { -9f }
    private var lastBarFlash = -9f
    private val fadeTerr = arrayOfNulls<Path>(Rules.MAX_PLAYER_ID + 1)
    private val fadeT = FloatArray(Rules.MAX_PLAYER_ID + 1) { 9f }
    private var vw = 1f
    private var vh = 1f
    private var clock = 0f
    private val rnd = Random(1)

    // Colors per player id
    private val base = IntArray(Rules.MAX_PLAYER_ID + 1)
    private val dark = IntArray(Rules.MAX_PLAYER_ID + 1)
    private val light = IntArray(Rules.MAX_PLAYER_ID + 1)

    // Paints
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val dashed = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val boldFace: Typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = boldFace }
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; color = 0xCC3A1F3A.toInt()
    }
    private val emoji = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val skyPaint = Paint()
    private val vignette = Paint()
    private val danger = Paint()
    private var shaderW = 0f
    private var shaderH = 0f
    private val tmp = RectF()
    private val path = Path()
    private val clip = Path()

    // Territory paths (marching squares), rebuilt only when an owner's land changes
    private val terr = arrayOfNulls<Path>(Rules.MAX_PLAYER_ID + 1)
    private val terrVer = IntArray(Rules.MAX_PLAYER_ID + 1) { -1 }
    private var maskPath: Path? = null

    // Capture reveal: the old shape stays while the new one wipes in from the centroid
    private val oldTerr = arrayOfNulls<Path>(Rules.MAX_PLAYER_ID + 1)
    private val revT = FloatArray(Rules.MAX_PLAYER_ID + 1) { 9f }
    private val revX = FloatArray(Rules.MAX_PLAYER_ID + 1)
    private val revY = FloatArray(Rules.MAX_PLAYER_ID + 1)
    private val revR = FloatArray(Rules.MAX_PLAYER_ID + 1)
    private var bounceT = 9f
    private var bounceX = 0f
    private var bounceY = 0f

    // Smooth trail polylines (render side)
    private val trails = HashMap<Int, FloatList>()
    private val sparkT = FloatArray(Rules.MAX_PLAYER_ID + 1)

    // Particles
    private val maxP = 600
    private val px = FloatArray(maxP); private val py = FloatArray(maxP)
    private val pvx = FloatArray(maxP); private val pvy = FloatArray(maxP)
    private val plife = FloatArray(maxP); private val pmax = FloatArray(maxP)
    private val psize = FloatArray(maxP); private val pcol = IntArray(maxP)
    private val ptype = IntArray(maxP); private val prot = FloatArray(maxP)
    private val pgrav = FloatArray(maxP)
    private var pcount = 0

    private class FloatText(var x: Float, var y: Float, val s: String, val color: Int, val size: Float, var age: Float = 0f)
    private val texts = ArrayList<FloatText>()

    // Sky decorations
    private class Deco(val x: Float, val y: Float, val s: String, val size: Float, val speed: Float, val depth: Float)
    private val decos = ArrayList<Deco>()

    // Minimap
    private var mini: Bitmap? = null
    private var miniPixels = IntArray(0)
    private var miniTimer = 0f

    // Input
    private var steerId = -1
    private var ax = 0f
    private var ay = 0f
    private var kx = 0f
    private var ky = 0f
    private var steerAngle = Float.NaN
    private val keys = HashSet<Int>()
    private val buttons = ArrayList<Pair<RectF, String>>()
    @Volatile private var cardOpen = false
    @Volatile private var cardShown = false // a card is actually on screen (the world freezes behind it)
    private var lastFx = -1
    private var endSoundPlayed = false
    private var watching = false

    // Countdown
    private var lastTick = -1
    private var goT = 0f

    // Tutorial (first play of area 1): 0 steer, 1 loop, 2 warning, -1 none
    private var tutStep = -1
    private var tutT = 0f
    private var tutSteer = 0f
    private var homeX = 0f
    private var homeY = 0f

    // Threat telegraph / near miss
    private var threatD = 99f
    private var dangerT = 0f
    private var inDanger = false
    private var nearMissT = -99f
    private var wasTrailing = false

    // Capture / KO juice
    private var combo = 0
    private var lastCapT = -99f
    private var hitStop = 0f
    private var slowMo = 0f
    private var koZoomT = 0f
    private var koX = 0f
    private var koY = 0f
    private var streak = 0
    private var lastMyKoT = -99f
    private var banner = ""
    private var bannerT = 0f
    private var killerId = 0

    // HUD progress bar animation
    private var barFrom = 0f
    private var barTo = 0f
    private var barT = 1f
    private var barFlash = 0f


    // Results
    private var cardWait = -1f
    private var cardT = 0f
    private var resultSaved = false
    private var stars = 0
    private var starsPlayed = 0
    private var prevBest = 0f
    private var thisBest = 0f
    private val tip = TIPS[Random.nextInt(TIPS.size)]

    class FloatList {
        var d = FloatArray(256)
        var n = 0
        fun add(x: Float, y: Float) {
            if (n + 2 > d.size) d = d.copyOf(d.size * 2)
            d[n++] = x; d[n++] = y
        }
        fun clear() { n = 0 }
    }

    init {
        holder.addCallback(this)
        isFocusable = true
        isFocusableInTouchMode = true
        val r = Random(level.id * 31 + 5)
        repeat(13) {
            decos.add(Deco(r.nextFloat() * 3000f, r.nextFloat() * 3000f, level.deco[r.nextInt(level.deco.size)],
                18f + r.nextFloat() * 26f, 4f + r.nextFloat() * 10f, 0.2f + r.nextFloat() * 0.5f))
        }
        session.me()?.let { homeX = it.x; homeY = it.y }
        if (local && level.id == 0 && !prefs.getBoolean("tutorialDone", false)) {
            tutStep = 0
            session.engine.freezeBots = true
        }
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        val top = when {
            Build.VERSION.SDK_INT >= 30 ->
                insets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()).top
            Build.VERSION.SDK_INT >= 28 -> insets.displayCutout?.safeInsetTop ?: 0
            else -> 0
        }
        safeTop = max(top.toFloat(), 12 * dp)
        return super.onApplyWindowInsets(insets)
    }

    // ---------------------------------------------------------------- loop

    override fun surfaceCreated(h: SurfaceHolder) { resume() }
    override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, ht: Int) {}
    override fun surfaceDestroyed(h: SurfaceHolder) { pause() }

    fun resume() {
        if (running || !holder.surface.isValid) return
        // coming back from the background: show the pause card instead of dropping you into the action
        if (hasRun && !session.engine.over) paused = true
        hasRun = true
        running = true
        applyFrameRate()
        val ht = android.os.HandlerThread("game-loop", android.os.Process.THREAD_PRIORITY_DISPLAY).also { it.start() }
        loopThread = ht
        android.os.Handler(ht.looper).post {
            lastVsync = 0L
            android.view.Choreographer.getInstance().postFrameCallback(frameCb)
        }
        requestFocus()
    }

    /** Ask the screen to run at 120 Hz ("Smooth 120 Hz") or 60 Hz to save battery. */
    private fun applyFrameRate() {
        val hz = if (prefs.getBoolean("hz120", true)) 120f else 60f
        try {
            when {
                Build.VERSION.SDK_INT >= 31 -> holder.surface.setFrameRate(hz, android.view.Surface.FRAME_RATE_COMPATIBILITY_DEFAULT,
                    android.view.Surface.CHANGE_FRAME_RATE_ALWAYS)
                Build.VERSION.SDK_INT >= 30 -> holder.surface.setFrameRate(hz, android.view.Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
            }
        } catch (_: Exception) {}
    }

    /** Back button: open the pause card (or close it). */
    fun togglePause() { if (paused) resumeReq = true else pauseReq = true }

    fun pause() {
        running = false
        val ht = loopThread
        loopThread = null
        if (ht != null) {
            ht.quitSafely()
            if (ht !== Thread.currentThread()) try { ht.join(500) } catch (_: InterruptedException) {}
        }
    }

    // ---- frame loop: driven by vsync; the world advances in fixed 120 Hz steps and
    // positions are interpolated between steps, so motion is even whatever the frame timing.
    private var loopThread: android.os.HandlerThread? = null
    private var lastVsync = 0L
    private var dtSmooth = 1f / 60f
    private var acc = 0f
    private var alpha = 1f
    private val prevX = FloatArray(Rules.MAX_PLAYER_ID + 1)
    private val prevY = FloatArray(Rules.MAX_PLAYER_ID + 1)
    private val frameCb = android.view.Choreographer.FrameCallback { t -> tick(t) }

    private fun tick(frameNanos: Long) {
        if (!running) return
        android.view.Choreographer.getInstance().postFrameCallback(frameCb)
        if (lastVsync == 0L) lastVsync = frameNanos - 16_666_667L
        val raw = (frameNanos - lastVsync) / 1e9f
        lastVsync = frameNanos
        recordInterval(raw * 1000f)
        // clamp, then low-pass the jitter out of the frame time
        dtSmooth += (raw.coerceIn(1f / 120f, 1f / 30f) - dtSmooth) * 0.2f
        val dt = dtSmooth
        // Hit-stop and slow-mo only bend time in solo play; party clocks stay in sync.
        val scale = when {
            !local -> 1f
            hitStop > 0f -> 0.15f
            slowMo > 0f -> 0.3f
            else -> 1f
        }
        hitStop -= dt
        slowMo -= dt
        if (!((paused || cardShown) && session.canPause)) {
            acc += dt * scale
            var n = 0
            while (acc >= STEP && n < 8) {
                synchronized(session.lock) { for (p in session.engine.players) { prevX[p.id] = p.x; prevY[p.id] = p.y } }
                try { session.update(STEP) } catch (e: Exception) { e.printStackTrace() }
                acc -= STEP
                n++
            }
            if (n == 8) acc = 0f
        }
        alpha = (acc / STEP).coerceIn(0f, 1f)
        val c: Canvas = try { holder.lockHardwareCanvas() } catch (_: Exception) { null }
            ?: try { holder.lockCanvas() } catch (_: Exception) { null } ?: return
        val t0 = System.nanoTime()
        try {
            synchronized(session.lock) { drawFrame(c, dt) }
            frameMs += (System.nanoTime() - t0) / 1e6f
            frameN++
            frameLogT += dt
            if (frameLogT >= 10f) {
                logFrames()
                frameMs = 0f; frameN = 0; frameLogT = 0f
            }
        } catch (e: Exception) {
            e.printStackTrace()
        } finally {
            try { holder.unlockCanvasAndPost(c) } catch (_: Exception) {}
        }
    }

    // frame-interval stats (vsync to vsync), logged every 10 s: p50/p95/p99 and frames over 20 ms
    private val intervals = FloatArray(1200)
    private var intervalN = 0
    private fun recordInterval(ms: Float) { if (intervalN < intervals.size) intervals[intervalN++] = ms }
    private fun logFrames() {
        if (intervalN < 10) return
        val a = intervals.copyOf(intervalN); a.sort()
        fun pct(q: Float) = a[((a.size - 1) * q).toInt()]
        val slow = a.count { it > 20f }
        val period = pct(0.5f)
        val missed = a.count { it > period * 1.5f } // frames that took longer than one refresh
        android.util.Log.w("Pawland", "frames n=%d ~%.0f Hz p50=%.1f p95=%.1f p99=%.1f max=%.1f >20ms=%d missed=%d | draw avg %.2f ms (3D %s)"
            .format(a.size, 1000f / period, pct(0.5f), pct(0.95f), pct(0.99f), a.last(), slow, missed, frameMs / max(1, frameN), tilt))
        intervalN = 0
    }

    private fun haptic(kind: Int) { post { performHapticFeedback(kind) } }
    private val confirmHaptic = if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY

    // ---------------------------------------------------------------- frame

    private fun sx(gx: Float) = (gx - camX) * u + vw / 2f
    private fun sy(gy: Float) = (gy - camY) * u + vh / 2f
    private fun onScreen(x: Float, y: Float, m: Float = 3f) =
        x > viewL - m && x < viewR + m && y > viewT - m && y < viewB + m

    /** Flat-view screen point -> tilted screen point (camera pitched 45 degrees). */
    private fun tiltPoint(fx: Float, fy: Float, out: FloatArray, at: Int) {
        val z = vh / 2 - fy                       // distance "into" the screen
        val k = projL / (projL + TILT_S * z)
        out[at] = vw / 2 + (fx - vw / 2) * k
        out[at + 1] = projCy - TILT_S * z * k
    }

    /** Rebuilds the ground matrix and the visible world bounds for this frame. */
    private fun updateProjection() {
        if (!tilt) {
            viewL = camX - vw / 2 / u; viewR = camX + vw / 2 / u
            viewT = camY - vh / 2 / u; viewB = camY + vh / 2 / u
            return
        }
        projL = vh * 3.5f
        projCy = vh * 0.58f
        quad[0] = 0f; quad[1] = 0f; quad[2] = vw; quad[3] = 0f
        quad[4] = vw; quad[5] = vh; quad[6] = 0f; quad[7] = vh
        for (k in 0 until 4) tiltPoint(quad[2 * k], quad[2 * k + 1], quadDst, 2 * k)
        tiltM.setPolyToPoly(quad, 0, quadDst, 0, 4)
        tiltM.invert(tiltInv)
        quad[0] = 0f; quad[1] = 0f; quad[2] = vw; quad[3] = 0f
        quad[4] = vw; quad[5] = vh; quad[6] = 0f; quad[7] = vh
        tiltInv.mapPoints(quad)
        viewL = (min(min(quad[0], quad[2]), min(quad[4], quad[6])) - vw / 2) / u + camX
        viewR = (max(max(quad[0], quad[2]), max(quad[4], quad[6])) - vw / 2) / u + camX
        viewT = (min(min(quad[1], quad[3]), min(quad[5], quad[7])) - vh / 2) / u + camY
        viewB = (max(max(quad[1], quad[3]), max(quad[5], quad[7])) - vh / 2) / u + camY
        topDist = camY - viewT
    }

    /** Projects world point (x, y) on the ground into pX, pY with depth scale pK. */
    private fun project(x: Float, y: Float) {
        val fx = sx(x)
        val fy = sy(y)
        if (!tilt) { pX = fx; pY = fy; pK = 1f; return }
        val z = vh / 2 - fy
        pK = projL / (projL + TILT_S * z)
        pX = vw / 2 + (fx - vw / 2) * pK
        pY = projCy - TILT_S * z * pK
    }

    /** Lift so that (ground y - standUp(r) - r) is the top of a pet figure; r = HEAD_R*u*k. */
    private fun standUp(r: Float) = if (tilt) r * 1.2f else r * 0.4f

    /** Screen drag direction -> world heading, through the camera at your pet. */
    private fun screenToWorld(dx: Float, dy: Float): Float {
        val me = session.me()
        if (!tilt || me == null) return atan2(dy, dx)
        project(me.rx, me.ry); val x0 = pX; val y0 = pY
        project(me.rx + 1f, me.ry); val ax = pX - x0; val ay = pY - y0
        project(me.rx, me.ry + 1f); val bx = pX - x0; val by = pY - y0
        val det = ax * by - ay * bx
        if (abs(det) < 1e-6f) return atan2(dy, dx)
        val a = (dx * by - dy * bx) / det
        val b = (ax * dy - ay * dx) / det
        return atan2(b, a)
    }

    private fun drawFrame(c: Canvas, realDt: Float) {
        val e = session.engine
        // behind a card or the pause screen the world stands completely still; only the card animates
        val dt = if ((cardShown || paused) && session.canPause) 0f else realDt
        clock += dt
        frameDt = dt
        vw = c.width.toFloat()
        vh = c.height.toFloat()
        val me = session.me()
        if (pauseReq) { pauseReq = false; if (!e.over) { paused = true; pauseT = 0f } }
        if (resumeReq) {
            resumeReq = false
            paused = false
            if (session.canPause && !e.over) {
                // 3-2-1 again, then the world waits for your touch
                e.startDelay = Rules.COUNTDOWN
                lastTick = -1
                me?.let { it.started = false; it.target = Float.NaN; it.touching = false }
                steerId = -1
            }
        }
        if (paused) pauseT += realDt
        if (me != null && me.alive) surroundedMe = false
        if (me != null && me.alive && me.started && !e.over && !(paused && session.canPause)) survived += dt

        for (p in e.players) {
            base[p.id] = p.color
            dark[p.id] = shade(p.color, 0.75f)
            light[p.id] = mix(p.color, Color.WHITE, 0.25f) // opaque trail colour
            revT[p.id] += dt
            if (smoothRemote) {
                (session as ClientSession).interpolate(p, System.nanoTime())
            } else {
                val px0 = prevX[p.id]
                val py0 = prevY[p.id]
                if (!p.renderInit || abs(p.x - px0) + abs(p.y - py0) > 2f) { p.rx = p.x; p.ry = p.y; p.renderInit = true }
                else { p.rx = px0 + (p.x - px0) * alpha; p.ry = py0 + (p.y - py0) * alpha }
            }
        }
        bounceT += dt
        koZoomT -= dt
        bannerT -= dt

        processFx(e, me)
        updateCountdown(e)
        updateTutorial(e, me, dt)
        if (me != null) {
            if (me.alive && me.trailing != wasTrailing && e.startDelay <= 0f) {
                if (me.trailing) Audio.play(Sfx.LEAVE_HOME, 0.7f)
                haptic(HapticFeedbackConstants.CLOCK_TICK) // a gentle tick leaving / re-entering your yard
            }
            wasTrailing = me.alive && me.trailing
        }

        // Camera
        val trailLen = if (me != null && me.alive && me.trailing) (trails[me.id]?.n ?: 0) / 2 * 0.18f else 0f
        val reduce = Comfort.reduce
        val targetZoom = when {
            koZoomT > 0f -> if (reduce) 1f else 1.1f
            else -> 1f - ((trailLen - 10f) / 60f).coerceIn(0f, if (reduce) 0.1f else 0.18f) // long trail: see more around you
        }
        zoom = zoomSpring.update(targetZoom, 0.6f, dt)
        u = min(vw, vh) / 14f * zoom * (if (tilt) TILT_ZOOM else 1f)
        val focus = when {
            me != null && me.alive -> me
            me != null && me.out && koZoomT <= 0f && cardWait < 0f -> e.ranking().firstOrNull { it.alive }
            else -> null
        }
        val kf = e.player(koFollow)?.takeIf { it.alive }
        if (koZoomT > 0f && koHold > 0f) {
            // stay on the spot where you were caught while your pet's caught animation plays
            koHold -= realDt
            koPan.update(koX, koY, 360 * dp / u, 1000 * dp / u, realDt)
            camX = koPan.x; camY = koPan.y
            camSX.snap(camX); camSY.snap(camY)
        } else if (koZoomT > 0f && !reduce) {
            // then pan to whoever caught you, limited to 360 dp/s and 1000 dp/s² so it eases in
            koPan.update(kf?.rx ?: koX, kf?.ry ?: koY, 360 * dp / u, 1000 * dp / u, dt)
            camX = koPan.x; camY = koPan.y
            camSX.snap(camX); camSY.snap(camY)
        } else if (koZoomT > 0f) {
            // reduced motion: a short soft cut instead of a pan
            koCut -= dt
            if (koCut <= 0.15f && !koCutDone) { koCutDone = true; camSX.snap(kf?.rx ?: koX); camSY.snap(kf?.ry ?: koY) }
            camX = camSX.value; camY = camSY.value
        } else if (focus != null) {
            val look = if (reduce) 0.6f else 1.3f
            lookX = lookSX.update(cos(focus.angle) * look, 0.7f, dt)
            lookY = lookSY.update(sin(focus.angle) * look, 0.7f, dt)
            val tx = focus.rx + lookX
            // in 3D, don't look so far past the island's far edge that the screen fills with sky
            val ty = if (tilt) max(focus.ry + lookY, topDist - 1.5f) else focus.ry + lookY
            if (!camInit) { camSX.snap(tx); camSY.snap(ty); camInit = true }
            camX = camSX.update(tx, 0.45f, dt) // critically damped: eases in and out, never overshoots
            camY = camSY.update(ty, 0.45f, dt)
        }
        // one gentle horizontal wobble when you're caught (<=8 Hz, <=3 dp, 0.25 s); none with reduced motion
        shakeT += dt
        val shX = if (!reduce && shakeT < 0.25f) 3 * dp * sin(2f * PI.toFloat() * 8f * shakeT) * (1f - shakeT / 0.25f) / u else 0f
        val shY = 0f
        camX += shX

        updateProjection()
        drawSky(c)
        drawIsland(c, e)
        drawTerritory(c, e)
        updateThreat(e, me, dt)
        drawTrails(c, e, dt)
        drawTutorialWorld(c)
        drawBlasts(c, e)
        drawGroundMarks(c, e, me)
        drawBalls(c, e)
        drawYarns(c, e)
        drawPlayers(c, e, me)
        drawCaught(c, realDt) // real time: not slowed by slow-mo nor frozen by cards
        updateParticles(dt)
        drawParticles(c)
        drawNames(c, e, me)
        drawThreatMarks(c, e, me)
        drawTexts(c, dt)
        camX -= shX
        c.drawRect(0f, 0f, vw, vh, vignette)
        // danger tint, slew-limited so it can never flash; reduced motion gets a quiet static border instead
        val tint = if (reduce || !threatShown) 0f else ((4f - threatD) / 2.5f).coerceIn(0f, 1f) * (0x50 / 255f)
        val tv = dangerGuard.update(tint, dt)
        if (tv > 0.003f) { danger.alpha = (tv * 255).toInt(); c.drawRect(0f, 0f, vw, vh, danger) }
        if (reduce && threatShown) {
            stroke.color = 0x40FF4D6D
            stroke.strokeWidth = 6 * dp
            c.drawRect(3 * dp, 3 * dp, vw - 3 * dp, vh - 3 * dp, stroke)
        }
        // reduced-motion camera cut: a soft dim that never exceeds the flash limits
        val cv = cutGuard.update(if (koHold <= 0f && koZoomT > 0f && koCut > 0.15f) 0.25f else 0f, dt)
        if (cv > 0.003f) { fill.color = ((cv * 255).toInt() shl 24) or (Look.DEEP and 0xFFFFFF); c.drawRect(0f, 0f, vw, vh, fill) }
        drawHud(c, e, me, realDt)
    }

    // ---------------------------------------------------------------- countdown & tutorial

    private fun updateCountdown(e: Engine) {
        if (e.startDelay > 0f) {
            val n = ceil(e.startDelay / TICK).toInt()
            if (n != lastTick) { lastTick = n; Audio.play(Sfx.COUNTDOWN) }
        } else if (lastTick > 0) {
            lastTick = 0
            goT = 0.6f
            Audio.play(Sfx.GO)
            introducePower()
        }
    }

    /** The first time you play an area, a banner introduces the power-up it unlocks. */
    private fun introducePower() {
        if (session !is LocalSession) return
        val k = level.introduces
        if (k < 0 || prefs.getBoolean("introduced_${level.id}", false)) return
        prefs.edit().putBoolean("introduced_${level.id}", true).apply()
        if (k == Level.GOLDEN) powerBanner("New: 👑 Golden pet", "A rival wears a crown. Catch it for bonus land!")
        else powerBanner("New: " + Pickups.title[k].removeSuffix("!"), Pickups.hint[k])
    }

    private fun updateTutorial(e: Engine, me: Player?, dt: Float) {
        if (tutStep < 0 || e.startDelay > 0f || me == null) return
        tutT += dt
        when (tutStep) {
            0 -> {
                if (steerId >= 0 && hypot(kx - ax, ky - ay) > 6 * dp) tutSteer += dt
                if (tutSteer >= 1.2f) { tutStep = 1; tutT = 0f; Audio.play(Sfx.STAR, 0.6f) }
            }
            1 -> if (me.captures > 0) { tutStep = 2; tutT = 0f }
            2 -> if (tutT > 3f) { tutStep = 3; tutT = 0f; Audio.play(Sfx.STAR, 0.8f) }
            3 -> if (tutT > 1.8f) {
                // the quick demo is over: off to the main menu (bots never woke up)
                tutStep = -1
                prefs.edit().putBoolean("tutorialDone", true).apply()
                post { listener.onAction("menu") }
            }
        }
        if (e.over) { tutStep = -1; e.freezeBots = false }
    }

    private fun drawTutorialWorld(c: Canvas) {
        if (tutStep != 1) return
        // A dashed loop that starts and ends on your land.
        val a = atan2(level.size / 2f - homeY, level.size / 2f - homeX)
        val cx = homeX + cos(a) * (Rules.SPAWN_R + 1.4f)
        val cy = homeY + sin(a) * (Rules.SPAWN_R + 1.4f)
        worldTransform(c)
        dashed.color = 0xFFFF85C0.toInt()
        dashed.strokeWidth = 0.15f
        dashed.pathEffect = DashPathEffect(DASH, if (Comfort.reduce) 0f else -clock * 1.2f)
        c.drawCircle(cx, cy, 2.6f, dashed)
        c.restore()
        dashed.pathEffect = null
    }

    private fun drawTutorialHud(c: Canvas) {
        if (tutStep < 0 || session.engine.startDelay > 0f) return
        val msg = when (tutStep) {
            0 -> "Hold anywhere and drag to steer"
            1 -> "Leave your land…\nand come back to claim it!"
            2 -> "Careful! If anyone touches your\ntrail, you're caught 🐾"
            else -> "You're ready! 🎉"
        }
        if (tutStep == 0) drawGhostFinger(c)
        val lines = msg.split("\n")
        text.textSize = 17 * dp
        text.textAlign = Paint.Align.CENTER
        val w = lines.maxOf { text.measureText(it) } + 36 * dp
        val y0 = if (tutStep == 0) vh * 0.6f + 84 * dp else vh * 0.66f
        val h = lines.size * 24 * dp + 20 * dp
        val pop = min(1f, tutT / 0.25f)
        pill(c, vw / 2 - w / 2, y0, vw / 2 + w / 2, y0 + h, (((0xD0 * pop).toInt()) shl 24) or 0x0B4A42)
        text.color = ((255 * pop).toInt() shl 24) or 0xFFFFFF
        lines.forEachIndexed { k, s -> c.drawText(s, vw / 2, y0 + (28 + k * 24) * dp, text) }
    }

    private fun drawGhostFinger(c: Canvas) {
        val fx = vw / 2 + cos(clock * 2.4f) * 46 * dp
        val fy = vh * 0.6f + sin(clock * 2.4f) * 46 * dp
        stroke.color = 0x55FFFFFF
        stroke.strokeWidth = 3 * dp
        c.drawCircle(vw / 2, vh * 0.6f, 46 * dp, stroke)
        fill.color = 0x40FFFFFF
        c.drawCircle(fx, fy, 22 * dp, fill)
        emoji.textSize = 36 * dp
        c.drawText("👆", fx + 4 * dp, fy + 24 * dp, emoji)
    }

    /** Before your first touch nothing moves; say so gently. */
    private fun drawStartHint(c: Canvas, e: Engine, me: Player?) {
        if (me == null || !me.alive || me.started || e.startDelay > 0f || e.over || tutStep >= 0 || goT > 0f) return
        drawGhostFinger(c)
        text.textSize = 17 * dp
        text.textAlign = Paint.Align.CENTER
        val msg = "Touch & drag to start"
        val w = text.measureText(msg) + 36 * dp
        val y0 = vh * 0.6f + 84 * dp
        pill(c, vw / 2 - w / 2, y0, vw / 2 + w / 2, y0 + 44 * dp, 0xD00B4A42.toInt())
        text.color = Color.WHITE
        c.drawText(msg, vw / 2, y0 + 28 * dp, text)
    }

    // ---------------------------------------------------------------- world

    private fun drawSky(c: Canvas) {
        if (shaderW != vw || shaderH != vh) {
            shaderW = vw; shaderH = vh
            skyPaint.shader = LinearGradient(0f, 0f, 0f, vh, level.skyTop, level.skyBottom, Shader.TileMode.CLAMP)
            vignette.shader = RadialGradient(vw / 2, vh / 2, hypot(vw, vh) * 0.62f,
                intArrayOf(0x00000000, 0x00000000, 0x44000000), floatArrayOf(0f, 0.7f, 1f), Shader.TileMode.CLAMP)
            danger.shader = RadialGradient(vw / 2, vh / 2, hypot(vw, vh) * 0.55f,
                intArrayOf(0x00FF4D6D, 0x00FF4D6D, 0xFFFF4D6D.toInt()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, 0f, vw, vh, skyPaint)
        val span = 3000f
        for (d in decos) {
            val par = if (Comfort.reduce) 0.5f else 1f
            var x = (d.x - camX * u * d.depth * par + (if (Comfort.reduce) 0f else clock * d.speed)) % span
            var y = (d.y - camY * u * d.depth * par) % span
            if (x < 0) x += span
            if (y < 0) y += span
            x = x / span * (vw + 400) - 200
            y = y / span * (vh + 400) - 200
            emoji.textSize = d.size * dp
            emoji.alpha = 150
            c.drawText(d.s, x, y + (if (Comfort.reduce) 0f else sin(clock * 0.8f + d.x) * 6 * dp), emoji)
        }
        emoji.alpha = 255
    }

    /** Ground space in world units; in 3D the whole plane is tilted away from you. */
    private fun worldTransform(c: Canvas) {
        c.save()
        if (tilt) c.concat(tiltM)
        c.translate(vw / 2f - camX * u, vh / 2f - camY * u)
        c.scale(u, u)
    }

    private fun drawIsland(c: Canvas, e: Engine) {
        val mp = maskPath ?: Path().also { p ->
            // Sampled at twice the grid resolution and smoothed more, so the coast is soft.
            val n = e.gw * 2
            val m = level.buildMask(n)
            buildMarching(n, n, p, 0.5f, 3, 0.9f) { i -> m[i] }
            maskPath = p
        }
        worldTransform(c)
        c.scale(1f / e.res, 1f / e.res)
        val cliff = if (tilt) 1.7f else 1.1f
        fill.color = shade(level.cliff, 0.8f)
        c.save(); c.translate(0f, cliff * e.res); c.drawPath(mp, fill); c.restore()
        fill.color = level.cliff
        c.save(); c.translate(0f, cliff * 0.5f * e.res); c.drawPath(mp, fill); c.restore()
        fill.color = level.ground
        c.drawPath(mp, fill)
        stroke.color = shade(level.cliff, 0.65f)
        stroke.strokeWidth = 0.08f * e.res
        c.drawPath(mp, stroke)
        c.scale(e.res.toFloat(), e.res.toFloat())
        drawGlideLanes(c, e)
        // ground pattern: little paw prints
        val x0 = viewL.toInt() - 1
        val x1 = viewR.toInt() + 1
        val y0 = viewT.toInt() - 1
        val y1 = viewB.toInt() + 1
        for (gy in y0..y1) for (gx in x0..x1) {
            if (gy % 2 != 0 || (gx + gy) % 3 != 0) continue
            val wx = gx + 0.5f
            val wy = gy + 0.5f
            if (!e.insideMap(wx, wy)) continue
            drawPaw(c, wx, wy, 0.32f, level.groundDeco, 0f)
        }
        c.restore()
    }

    private var lanePath: Path? = null
    private val laneDash = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private var laneGlow = 0f
    private val lanePt = FloatArray(4)

    /**
     * The speed lanes along every edge and shore: a soft band with small evenly spaced paw dashes
     * (low contrast, static). While you glide, the lane just ahead of you softly fills in your colour.
     * Drawn in world units (the caller has the ground transform applied).
     */
    private fun drawGlideLanes(c: Canvas, e: Engine) {
        if (session is ClientSession) return // guests don't build rails
        val lp = lanePath ?: Path().also { p ->
            for (l in e.rails.loops) {
                p.moveTo(l.x[0], l.y[0])
                for (i in 1 until l.n) p.lineTo(l.x[i], l.y[i])
                p.close()
            }
            lanePath = p
            laneDash.pathEffect = DashPathEffect(floatArrayOf(0.12f, 0.68f), 0f)
        }
        stroke.color = mix(level.ground, level.cliff, 0.14f)
        stroke.strokeWidth = 0.6f
        c.drawPath(lp, stroke)
        laneDash.color = mix(level.ground, level.cliff, 0.3f)
        laneDash.strokeWidth = 0.12f
        c.drawPath(lp, laneDash)
        // your lane ahead brightens while you glide (eased in and out, no flashing)
        val me = session.me()
        val gliding = me != null && me.alive && me.railLoop >= 0
        laneGlow = smoothTo(laneGlow, if (gliding) 1f else 0f, if (Comfort.reduce) 3f else 6f, frameDt)
        if (laneGlow > 0.02f && me != null && me.railLoop >= 0) {
            path.reset()
            val s0 = me.railS
            for (k in 0..40) {
                e.rails.at(me.railLoop, s0 + me.railDir * k * 0.1f, lanePt)
                if (k == 0) path.moveTo(lanePt[0], lanePt[1]) else path.lineTo(lanePt[0], lanePt[1])
            }
            stroke.color = ((laneGlow * 0x60).toInt() shl 24) or (me.color and 0xFFFFFF)
            stroke.strokeWidth = 0.5f
            c.drawPath(path, stroke)
        }
    }

    private fun drawTerritory(c: Canvas, e: Engine) {
        val myId = session.myId
        worldTransform(c)
        c.scale(1f / e.res, 1f / e.res)
        for (p in e.players) {
            val id = p.id
            // land lost when someone is caught fades out over 0.6 s instead of vanishing in one frame
            val ft = fadeTerr[id]
            if (ft != null) {
                fadeT[id] += frameDt
                if (fadeT[id] >= 0.6f) fadeTerr[id] = null
                else {
                    c.saveLayerAlpha(null, ((1f - fadeT[id] / 0.6f) * 255).toInt())
                    drawLand(c, e, ft, id)
                    c.restore()
                }
            }
            if (p.cells == 0 && e.counts[id] == 0) continue
            var tp = terr[id]
            if (tp == null || terrVer[id] != e.ownerVersion[id]) {
                tp = tp ?: Path()
                val bid = id.toByte()
                buildMarching(e.gw, e.gh, tp, 1f, 2) { i -> e.owner[i] == bid }
                terr[id] = tp
                terrVer[id] = e.ownerVersion[id]
            }
            c.save()
            if (id == myId && bounceT < 0.2f && !Comfort.reduce) {
                val s = 1f + 0.03f * sin(PI.toFloat() * bounceT / 0.2f)
                c.scale(s, s, bounceX * e.res, bounceY * e.res)
            }
            val old = oldTerr[id]
            val reveal = if (Comfort.reduce) 0.45f else REVEAL
            if (old != null && revT[id] < reveal) {
                drawLand(c, e, old, id)
                val k = 1f - (1f - revT[id] / reveal).let { it * it * it }
                clip.reset()
                clip.addCircle(revX[id] * e.res, revY[id] * e.res, max(0.01f, revR[id] * k * e.res), Path.Direction.CW)
                c.save(); c.clipPath(clip); drawLand(c, e, tp, id); c.restore()
            } else {
                oldTerr[id] = null
                drawLand(c, e, tp, id)
            }
            if (id == myId) {
                // thin white inner border so your land reads as "yours"
                c.save(); c.clipPath(tp)
                stroke.color = 0xAAFFFFFF.toInt()
                stroke.strokeWidth = 0.16f * e.res
                c.drawPath(tp, stroke)
                c.restore()
            }
            c.restore()
        }
        c.restore()
    }

    private fun drawLand(c: Canvas, e: Engine, tp: Path, id: Int) {
        fill.color = dark[id]
        c.save(); c.translate(0f, (if (tilt) 0.45f else 0.28f) * e.res); c.drawPath(tp, fill); c.restore()
        fill.color = base[id]
        c.drawPath(tp, fill)
        // a soft, pet-themed pattern on the land (white at low alpha, so it tints with the colour)
        val kind = e.player(id)?.char ?: return
        patternPaint.shader = patternFor(kind, e.res)
        c.drawPath(tp, patternPaint)
    }

    private val patternPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val patterns = arrayOfNulls<BitmapShader>(8)

    /** One cached repeating tile per pet: two small motifs, staggered and tilted. */
    private fun patternFor(kind: Int, res: Int): BitmapShader {
        val k = kind.coerceIn(0, 7)
        patterns[k]?.let { return it }
        val px = 160
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        val pnt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x30FFFFFF }
        Motifs.draw(cv, k, px * 0.27f, px * 0.3f, px * 0.15f, -18f, pnt)
        Motifs.draw(cv, k, px * 0.77f, px * 0.78f, px * 0.15f, 22f, pnt)
        val sh = BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        val sc = PATTERN_TILE_U * res / px
        sh.setLocalMatrix(Matrix().apply { setScale(sc, sc) })
        patterns[k] = sh
        return sh
    }

    /**
     * Marching squares over cell centres; boundary segments are chained into closed
     * loops, simplified (Ramer–Douglas–Peucker), rounded (Chaikin) and drawn as smooth
     * quadratic curves (holes via even-odd). Output is in grid cells times [scale].
     */
    private var segA = IntArray(4096)
    private var segB = IntArray(4096)
    private val adj1 = HashMap<Int, Int>()
    private val adj2 = HashMap<Int, Int>()
    private var lx = FloatArray(1024)
    private var ly = FloatArray(1024)

    private fun buildMarching(w: Int, h: Int, out: Path, scale: Float, chaikin: Int, eps: Float = 0.375f, test: (Int) -> Boolean) {
        out.reset()
        out.fillType = Path.FillType.EVEN_ODD
        adj1.clear(); adj2.clear()
        var n = 0
        fun key(x: Int, y: Int) = x * 65536 + y
        fun addSeg(a: Int, b: Int) {
            if (n == segA.size) { segA = segA.copyOf(n * 2); segB = segB.copyOf(n * 2) }
            segA[n] = a; segB[n] = b
            if (adj1.containsKey(a)) adj2[a] = n else adj1[a] = n
            if (adj1.containsKey(b)) adj2[b] = n else adj1[b] = n
            n++
        }
        for (gy in 0 until h - 1) {
            val row = gy * w
            for (gx in 0 until w - 1) {
                val code = (if (test(row + gx)) 8 else 0) or (if (test(row + gx + 1)) 4 else 0) or
                    (if (test(row + w + gx + 1)) 2 else 0) or (if (test(row + w + gx)) 1 else 0)
                if (code == 0 || code == 15) continue
                val t = key(2 * gx + 1, 2 * gy)
                val r = key(2 * gx + 2, 2 * gy + 1)
                val b = key(2 * gx + 1, 2 * gy + 2)
                val l = key(2 * gx, 2 * gy + 1)
                when (code) {
                    1, 14 -> addSeg(l, b)
                    2, 13 -> addSeg(b, r)
                    3, 12 -> addSeg(l, r)
                    4, 11 -> addSeg(t, r)
                    6, 9 -> addSeg(t, b)
                    7, 8 -> addSeg(t, l)
                    5 -> { addSeg(t, r); addSeg(l, b) }
                    10 -> { addSeg(t, l); addSeg(b, r) }
                }
            }
        }
        val used = BooleanArray(n)
        val pts = IntList(256)
        for (s0 in 0 until n) {
            if (used[s0]) continue
            pts.clear()
            used[s0] = true
            pts.add(segA[s0])
            var cur = segB[s0]
            var seg = s0
            val startKey = segA[s0]
            var guard = 0
            while (cur != startKey && guard++ < 200000) {
                pts.add(cur)
                val c1 = adj1[cur] ?: break
                val c2 = adj2[cur] ?: break
                val next = if (c1 == seg) c2 else c1
                if (used[next]) break
                used[next] = true
                cur = if (segA[next] == cur) segB[next] else segA[next]
                seg = next
            }
            var m = pts.size
            if (m < 3) continue
            if (lx.size < m * 8) { lx = FloatArray(m * 8); ly = FloatArray(m * 8) }
            for (i in 0 until m) {
                lx[i] = (pts[i] shr 16) * 0.5f + 0.5f
                ly[i] = (pts[i] and 0xFFFF) * 0.5f + 0.5f
            }
            m = simplifyLoop(m, eps) // default 0.75 half-cells
            if (m < 3) continue
            repeat(chaikin) { m = chaikinLoop(m) }
            fun px(i: Int) = lx[i % m] * scale
            fun py(i: Int) = ly[i % m] * scale
            out.moveTo((px(0) + px(1)) / 2, (py(0) + py(1)) / 2)
            for (i in 1..m) out.quadTo(px(i), py(i), (px(i) + px(i + 1)) / 2, (py(i) + py(i + 1)) / 2)
            out.close()
        }
    }

    private var keepArr = BooleanArray(1024)
    private var stackA = IntArray(256)

    /** Ramer–Douglas–Peucker on the closed loop in lx/ly; returns the new point count. */
    private fun simplifyLoop(m: Int, eps: Float): Int {
        if (m < 5) return m
        if (keepArr.size < m + 1) keepArr = BooleanArray(m * 2)
        java.util.Arrays.fill(keepArr, 0, m + 1, false)
        // split the loop at point 0 and the point farthest from it
        var far = 0
        var fd = -1f
        for (i in 1 until m) {
            val d = hypot(lx[i] - lx[0], ly[i] - ly[0])
            if (d > fd) { fd = d; far = i }
        }
        lx[m] = lx[0]; ly[m] = ly[0] // closing point (lx has room: size >= 8m)
        keepArr[0] = true; keepArr[far] = true; keepArr[m] = true
        var sp = 0
        fun push(a: Int, b: Int) {
            if (sp + 2 > stackA.size) stackA = stackA.copyOf(stackA.size * 2)
            stackA[sp++] = a; stackA[sp++] = b
        }
        push(0, far); push(far, m)
        while (sp > 0) {
            val b = stackA[--sp]
            val a = stackA[--sp]
            if (b - a < 2) continue
            val dx = lx[b] - lx[a]
            val dy = ly[b] - ly[a]
            val len = max(1e-6f, hypot(dx, dy))
            var best = -1
            var bd = eps
            for (i in a + 1 until b) {
                val d = abs((lx[i] - lx[a]) * dy - (ly[i] - ly[a]) * dx) / len
                if (d > bd) { bd = d; best = i }
            }
            if (best >= 0) { keepArr[best] = true; push(a, best); push(best, b) }
        }
        var k = 0
        for (i in 0 until m) if (keepArr[i]) { lx[k] = lx[i]; ly[k] = ly[i]; k++ }
        return k
    }

    /** One Chaikin corner-cutting pass on the closed loop in lx/ly. */
    private fun chaikinLoop(m: Int): Int {
        if (lx.size < m * 2 + 2) { lx = lx.copyOf(m * 4); ly = ly.copyOf(m * 4) }
        val nx = FloatArray(m * 2)
        val ny = FloatArray(m * 2)
        for (i in 0 until m) {
            val j = (i + 1) % m
            nx[2 * i] = lx[i] * 0.75f + lx[j] * 0.25f
            ny[2 * i] = ly[i] * 0.75f + ly[j] * 0.25f
            nx[2 * i + 1] = lx[i] * 0.25f + lx[j] * 0.75f
            ny[2 * i + 1] = ly[i] * 0.25f + ly[j] * 0.75f
        }
        System.arraycopy(nx, 0, lx, 0, m * 2)
        System.arraycopy(ny, 0, ly, 0, m * 2)
        return m * 2
    }

    private fun drawTrails(c: Canvas, e: Engine, dt: Float) {
        for (p in e.players) {
            val tl = trails.getOrPut(p.id) { FloatList() }
            if (!p.alive || !p.trailing) { tl.clear(); continue }
            if (p.reversing) {
                // rewinding: the line shrinks back toward the yard instead of growing a second one
                while (tl.n >= 4) {
                    val lx = tl.d[tl.n - 2]; val ly = tl.d[tl.n - 1]
                    val bx = tl.d[tl.n - 4]; val by = tl.d[tl.n - 3]
                    if (hypot(p.rx - bx, p.ry - by) <= hypot(lx - bx, ly - by) + 0.02f) tl.n -= 2 else break
                }
            } else if (tl.n < 2 || hypot(tl.d[tl.n - 2] - p.rx, tl.d[tl.n - 1] - p.ry) > 0.18f) tl.add(p.rx, p.ry)
        }
        // trails are slightly see-through; one layer so overlapping strokes don't double up
        c.saveLayerAlpha(0f, 0f, vw, vh, 0xB3)
        worldTransform(c)
        for (p in e.players) {
            val tl = trails[p.id] ?: continue
            if (tl.n < 2) continue
            path.reset()
            path.moveTo(tl.d[0], tl.d[1])
            var k = 2
            while (k + 2 < tl.n) {
                val mx = (tl.d[k] + tl.d[k + 2]) / 2
                val my = (tl.d[k + 1] + tl.d[k + 3]) / 2
                path.quadTo(tl.d[k], tl.d[k + 1], mx, my)
                k += 2
            }
            path.lineTo(p.rx, p.ry)
            // a thin, steady line: dark edge, colour, soft centre highlight
            stroke.color = shade(p.color, 0.6f)
            stroke.strokeWidth = Rules.TRAIL_R * 1.5f
            c.drawPath(path, stroke)
            stroke.color = light[p.id]
            stroke.strokeWidth = Rules.TRAIL_R * 1.1f
            c.drawPath(path, stroke)
            stroke.color = mix(p.color, Color.WHITE, 0.5f)
            stroke.strokeWidth = Rules.TRAIL_R * 0.25f
            c.drawPath(path, stroke)
            // little paw prints every 0.8u
            var acc = 0.4f
            k = 2
            while (k < tl.n) {
                val x0 = tl.d[k - 2]; val y0 = tl.d[k - 1]
                val seg = hypot(tl.d[k] - x0, tl.d[k + 1] - y0)
                acc += seg
                if (acc >= 0.8f) {
                    acc -= 0.8f
                    val rot = Math.toDegrees(atan2(tl.d[k + 1] - y0, tl.d[k] - x0).toDouble()).toFloat() + 90f
                    drawPaw(c, tl.d[k], tl.d[k + 1], 0.22f, shade(p.color, 0.8f), rot)
                }
                k += 2
            }
        }
        c.restore()
        c.restore()
    }

    /** Things painted on the ground under each pet: heading paw and your steering arrow. */
    private fun drawGroundMarks(c: Canvas, e: Engine, me: Player?) {
        worldTransform(c)
        for (p in e.players) {
            if (!p.alive || !onScreen(p.rx, p.ry)) continue
            val dx = cos(p.angle)
            val dy = sin(p.angle)
            drawPaw(c, p.rx + dx * 0.72f, p.ry + dy * 0.72f, 0.37f, dark[p.id], Math.toDegrees(p.angle.toDouble()).toFloat() + 90f)
            if (p === me && !steerAngle.isNaN() && abs(wrapAngle(steerAngle - p.angle)) > 0.15f) {
                // faint arrow showing where you're steering to
                val tx = cos(steerAngle)
                val ty = sin(steerAngle)
                val d = Rules.HEAD_R + 0.6f
                path.reset()
                path.moveTo(p.rx + tx * (d + 0.3f), p.ry + ty * (d + 0.3f))
                path.lineTo(p.rx + tx * d - ty * 0.18f, p.ry + ty * d + tx * 0.18f)
                path.lineTo(p.rx + tx * d + ty * 0.18f, p.ry + ty * d - tx * 0.18f)
                path.close()
                fill.color = 0x80FFFFFF.toInt()
                c.drawPath(path, fill)
            }
        }
        c.restore()
    }

    private val ballDash = DashPathEffect(floatArrayOf(0.45f, 0.35f), 0f)

    /** Beach balls: a soft dashed ring on the ground shows what popping it claims; the ball bobs above. */
    private fun drawBalls(c: Canvas, e: Engine) {
        if (e.balls.isEmpty()) return
        worldTransform(c)
        dashed.color = 0x66FFFFFF
        dashed.strokeWidth = 0.09f
        dashed.pathEffect = ballDash
        for (b in e.balls) if (b.type == Pickups.BEACH && onScreen(b.x, b.y, Rules.BALL_R)) {
            c.drawCircle(b.x, b.y, Rules.BALL_R * min(1f, b.age / 0.4f), dashed)
        }
        dashed.pathEffect = null
        c.restore()
        for (b in e.balls) {
            if (!onScreen(b.x, b.y)) continue
            project(b.x, b.y)
            val grow = min(1f, b.age / 0.4f).let { 1f + 1.7f * (it - 1f) * (it - 1f) * (it - 1f) + 0.7f * (it - 1f) * (it - 1f) }
            val r = 0.75f * u * pK * grow
            val bob = sin(clock * 3.5f + b.x) * r * (if (Comfort.reduce) 0.05f else 0.15f)
            fill.color = 0x33000000
            tmp.set(pX - r * 0.9f, pY - r * 0.22f, pX + r * 0.9f, pY + r * 0.22f)
            c.drawOval(tmp, fill)
            val cx = pX
            val cy = pY - r * 1.15f - bob
            if (b.type != Pickups.BEACH) {
                // a soft badge with the power-up's icon
                fill.color = 0xF2FFF8E7.toInt()
                c.drawCircle(cx, cy, r, fill)
                stroke.color = PICK_RING[b.type]
                stroke.strokeWidth = r * 0.14f
                c.drawCircle(cx, cy, r, stroke)
                emoji.textSize = r * 1.15f
                c.drawText(Pickups.icon[b.type], cx, cy + r * 0.4f, emoji)
                continue
            }
            tmp.set(cx - r, cy - r, cx + r, cy + r)
            val spin = if (Comfort.reduce) 0f else clock * 50f
            for (k in 0 until 6) {
                fill.color = BALL_COLORS[k]
                c.drawArc(tmp, spin + k * 60f, 60f, true, fill)
            }
            fill.color = Color.WHITE
            c.drawCircle(cx, cy, r * 0.18f, fill)
            fill.color = 0x66FFFFFF
            c.drawCircle(cx - r * 0.35f, cy - r * 0.38f, r * 0.22f, fill)
            stroke.color = 0xFF2E3440.toInt()
            stroke.strokeWidth = r * 0.07f
            c.drawCircle(cx, cy, r, stroke)
        }
    }

    /** Yarn strands (the trail a rolling yarn ball laid) and the rolling balls themselves. */
    private fun drawYarns(c: Canvas, e: Engine) {
        if (e.yarns.isEmpty()) return
        worldTransform(c)
        for (y in e.yarns) {
            if (y.n < 4) continue
            path.reset()
            path.moveTo(y.pts[0], y.pts[1])
            var k = 2
            while (k < y.n) { path.lineTo(y.pts[k], y.pts[k + 1]); k += 2 }
            stroke.color = light[y.owner]
            stroke.strokeWidth = Rules.TRAIL_R * 2f
            c.drawPath(path, stroke)
            dashed.color = 0xCCFFFFFF.toInt()
            dashed.strokeWidth = 0.08f
            dashed.pathEffect = ballDash
            c.drawPath(path, dashed)
            dashed.pathEffect = null
        }
        c.restore()
        for (y in e.yarns) {
            if (!y.rolling || !onScreen(y.x, y.y)) continue
            project(y.x, y.y)
            val r = 0.45f * u * pK
            val cy = pY - r
            fill.color = 0xFFFF85C0.toInt()
            c.drawCircle(pX, cy, r, fill)
            stroke.color = 0xFFC2185B.toInt()
            stroke.strokeWidth = r * 0.1f
            val spin = if (Comfort.reduce) 0f else y.t * 400f
            for (k in 0 until 3) {
                tmp.set(pX - r * (0.9f - k * 0.25f), cy - r * 0.5f, pX + r * (0.9f - k * 0.25f), cy + r * 0.5f)
                c.save(); c.rotate(spin + k * 60f, pX, cy); c.drawOval(tmp, stroke); c.restore()
            }
            c.drawCircle(pX, cy, r, stroke)
        }
    }

    /** Bubble bath, golden glow and zoomies drawn around a pet. */
    private fun drawPowerFx(c: Canvas, p: Player, cx: Float, foot: Float, s: Float) {
        if (p.golden) {
            tmp.set(cx - s * 0.95f, foot - s * 0.33f, cx + s * 0.95f, foot + s * 0.33f)
            fill.color = 0x66FFD166
            c.drawOval(tmp, fill)
            emoji.textSize = s * 0.7f
            val bob = if (Comfort.reduce) 0f else sin(clock * 3f) * s * 0.05f
            c.drawText("👑", cx, foot - s * 1.9f + bob, emoji)
        }
        if (p.bubble > 0f) {
            val fade = min(1f, p.bubble / 0.6f)
            val wob = if (Comfort.reduce) 0f else sin(clock * 4f) * s * 0.03f
            fill.color = ((0x38 * fade).toInt() shl 24) or 0xBDE0FE
            c.drawCircle(cx, foot - s * 0.75f, s * 1.05f + wob, fill)
            stroke.color = ((0xC0 * fade).toInt() shl 24) or 0xFFFFFF
            stroke.strokeWidth = s * 0.05f
            c.drawCircle(cx, foot - s * 0.75f, s * 1.05f + wob, stroke)
            fill.color = ((0x99 * fade).toInt() shl 24) or 0xFFFFFF
            c.drawCircle(cx - s * 0.4f, foot - s * 1.25f, s * 0.16f, fill)
        }
        if (p.zoom > 0f && !Comfort.reduce && rnd.nextFloat() < 0.6f) {
            // speed lines streaming off behind
            spawn(1, p.x - cos(p.angle) * 0.4f, p.y - sin(p.angle) * 0.4f,
                -cos(p.angle) * 4f, -sin(p.angle) * 4f, 0.3f, 0.12f, 0xFFFFFFFF.toInt(), 0f)
        }
    }

    // power-up name banner: title + short hint, ~1.8 s
    private var pbTitle = ""
    private var pbHint = ""
    private var pbT = 99f

    private fun powerBanner(title: String, hint: String) { pbTitle = title; pbHint = hint; pbT = 0f }

    private fun drawPowerBanner(c: Canvas, top: Float, dt: Float) {
        if (pbT > BANNER_TIME) return
        pbT += dt
        val a = min(1f, min(pbT / 0.2f, (BANNER_TIME - pbT) / 0.35f)).coerceIn(0f, 1f)
        val pop = if (Comfort.reduce) 1f else min(1f, 0.85f + pbT / 0.2f * 0.15f)
        c.saveLayerAlpha(null, (a * 255).toInt())
        c.save(); c.scale(pop, pop, vw / 2, top)
        text.textSize = 22 * dp
        val tw = text.measureText(pbTitle)
        text.textSize = 13 * dp
        val hw = text.measureText(pbHint)
        val w = max(tw, hw) + 36 * dp
        pill(c, vw / 2 - w / 2, top - 8 * dp, vw / 2 + w / 2, top + 50 * dp, 0xE00B4A42.toInt())
        outlined(c, pbTitle, vw / 2, top + 18 * dp, 22 * dp, Look.SUN)
        text.textAlign = Paint.Align.CENTER
        text.textSize = 13 * dp
        text.color = Look.CREAM
        c.drawText(pbHint, vw / 2, top + 40 * dp, text)
        c.restore()
        c.restore()
    }

    private val drawOrder = ArrayList<Player>()

    private val pets = PetPainter()
    private val walk = FloatArray(Rules.MAX_PLAYER_ID + 1)
    private val walkX = FloatArray(Rules.MAX_PLAYER_ID + 1)
    private val walkY = FloatArray(Rules.MAX_PLAYER_ID + 1)
    private val moveAmt = FloatArray(Rules.MAX_PLAYER_ID + 1)
    private val faceA = FloatArray(Rules.MAX_PLAYER_ID + 1) { Math.PI.toFloat() / 2 }
    private val dustT = FloatArray(Rules.MAX_PLAYER_ID + 1)
    private var whooshT = 0f
    private var surroundedMe = false
    private var lastSurroundT = -9f

    /** Feet of a pet sit a little below its position in the flat view, right on it in 3D. */
    private fun footOffset(k: Float) = if (tilt) 0f else 0.4f * u * k

    /**
     * A caught pet's last moment (~1.2 s): a little hop up, a dizzy spin and tip-over with x-x eyes
     * under circling stars, then a soft puff of paws and it's gone.
     */
    private class CaughtAnim(val kind: Int, val color: Int, val x: Float, val y: Float, val face: Float, var t: Float = 0f, var puffed: Boolean = false)
    private val caughtAnims = ArrayList<CaughtAnim>()
    private var koHold = 0f

    private fun drawCaught(c: Canvas, dt: Float) {
        val it = caughtAnims.iterator()
        while (it.hasNext()) {
            val a = it.next()
            a.t += dt
            if (a.t > CAUGHT_ANIM) { it.remove(); continue }
            if (!a.puffed && a.t > 0.85f) {
                a.puffed = true
                burst(a.x, a.y - 0.5f, 12, 0xFFFFF8E7.toInt(), 3f, 0.3f, 0.6f) // soft puff
            }
            if (!onScreen(a.x, a.y)) continue
            project(a.x, a.y)
            val calm = Comfort.reduce
            val k = a.t / CAUGHT_ANIM
            val base = 0.9f * u * pK
            val hop = if (a.t < 0.3f) sin(PI.toFloat() * a.t / 0.3f) * base * (if (calm) 0.15f else 0.4f) else 0f
            val tipK = ((a.t - 0.25f) / 0.55f).coerceIn(0f, 1f)
            val tip = (if (calm) 35f else 90f) * tipK
            val spin = if (calm) 1f else cos(tipK * 2f * PI.toFloat()).let { if (abs(it) < 0.15f) 0.15f else it }
            val fade = if (a.t > 0.85f) 1f - (a.t - 0.85f) / (CAUGHT_ANIM - 0.85f) else 1f
            val s = base * (0.6f + 0.4f * fade)
            val foot = pY + (if (tilt) 0f else 0.4f * u * pK) - hop
            c.saveLayerAlpha(null, (fade.coerceIn(0f, 1f) * 255).toInt())
            c.save()
            c.rotate(if (cos(a.face) >= 0f) -tip else tip, pX, foot)
            c.scale(spin, 1f, pX, foot)
            pets.draw(c, a.kind, pX, foot, s, a.color, cos(a.face), 0.6f, 0f, 0f, clock, Species.MOOD_DIZZY, shadow = false)
            c.restore()
            // three little stars circling above (~1.4 rev/s; slower with reduced motion)
            for (i in 0 until 3) {
                val ang = clock * (if (calm) 3f else 9f) + i * 2.094f
                text.textAlign = Paint.Align.CENTER
                text.textSize = base * 0.35f
                text.color = 0xFFFFD166.toInt()
                c.drawText("★", pX + cos(ang) * base * 0.6f, foot - base * 1.5f + sin(ang) * base * 0.16f, text)
            }
            c.restore()
        }
    }

    private fun drawPlayers(c: Canvas, e: Engine, me: Player?) {
        // far pets first so nearer ones overlap them
        drawOrder.clear()
        for (p in e.players) if (p.alive && onScreen(p.rx, p.ry)) drawOrder.add(p)
        drawOrder.sortWith(BY_DEPTH)
        val dt = max(1e-3f, frameDt)
        for (p in drawOrder) {
            // walk cycle advances with distance actually travelled
            val id = p.id
            val mdx = p.rx - walkX[id]
            val mdy = p.ry - walkY[id]
            val d = hypot(mdx, mdy)
            walkX[id] = p.rx; walkY[id] = p.ry
            // face the way it's actually travelling (smoothly), e.g. along a wall while gliding
            if (d > 0.002f && d < 1f) faceA[id] += wrapAngle(atan2(mdy, mdx) - faceA[id]) * min(1f, dt * 14f)
            if (d < 1f) {
                walk[id] += d * 4f
                moveAmt[id] += ((d / dt / Rules.SPEED).coerceIn(0f, 1f) - moveAmt[id]) * 0.3f
            }
            project(p.rx, p.ry)
            val cx = pX
            val k = pK
            val foot = pY + footOffset(k)
            val s = 0.9f * u * k
            // which way it faces on screen
            project(p.rx + cos(faceA[id]) * 0.5f, p.ry + sin(faceA[id]) * 0.5f)
            val hx = pX - cx
            val hy = pY + footOffset(k) - foot
            if (p === me || p.protect > 0f) {
                // ring on the ground: white for you, soft halo while spawn-protected
                tmp.set(cx - s * 0.85f, foot - s * 0.3f, cx + s * 0.85f, foot + s * 0.3f)
                if (p.protect > 0f) { fill.color = 0x40FFFFFF; c.drawOval(tmp, fill) }
                if (p === me) { stroke.color = Color.WHITE; stroke.strokeWidth = s * 0.07f; c.drawOval(tmp, stroke) }
            }
            val sinceCap = clock - capT[id]
            val mood = if (sinceCap < 1.2f) Species.MOOD_HAPPY else Species.MOOD_NORMAL
            // a little cheer (jump) right after a capture
            pets.draw(c, p.char, cx, foot, s, p.color, hx, hy, walk[id], moveAmt[id], clock + id * 1.37f, mood,
                jump = if (sinceCap < 0.6f) sinceCap / 0.6f else -1f)
            drawPowerFx(c, p, cx, foot, s)
            // edge glide: a little soft dust behind (sparse, calm)
            if (p.glide > 1.3f) {
                dustT[id] -= dt
                if (dustT[id] <= 0f) {
                    dustT[id] = if (Comfort.reduce) 0.3f else 0.12f
                    spawn(1, p.rx - cos(faceA[id]) * 0.4f, p.ry - sin(faceA[id]) * 0.4f, -cos(faceA[id]) * 0.6f, -sin(faceA[id]) * 0.6f,
                        0.45f, 0.1f, 0x99FFFFFF.toInt(), 0f)
                }
                if (p === me) {
                    whooshT -= dt
                    if (whooshT <= 0f) { whooshT = 0.5f; Audio.play(Sfx.WHOOSH, 0.22f, (p.glide - 1f) * 5f) } // pitch rises with speed
                }
            }
        }
    }

    private fun drawBlasts(c: Canvas, e: Engine) {
        if (e.blasts.isEmpty()) return
        worldTransform(c)
        for (b in e.blasts) {
            val t = (b.age / 0.7f).coerceIn(0f, 1f)
            val r = b.radius * (0.4f + 0.8f * t)
            val a = ((1f - t) * 255).toInt()
            fill.color = ((a * 0.5f).toInt() shl 24) or 0xFF85C0
            c.drawCircle(b.x, b.y, r, fill)
            stroke.color = (a shl 24) or 0xFFFFFF
            stroke.strokeWidth = 0.18f * (1f - t)
            c.drawCircle(b.x, b.y, r, stroke)
            val pa = (1f - t / 0.4f).coerceIn(0f, 1f)
            if (pa > 0f) drawPaw(c, b.x, b.y, r * 1.2f, ((a * 0.8f * pa).toInt() shl 24) or 0xFF4D6D, 0f)
        }
        c.restore()
    }

    private fun drawNames(c: Canvas, e: Engine, me: Player?) {
        text.textSize = max(11f * dp, u * 0.34f)
        text.textAlign = Paint.Align.CENTER
        outline.textSize = text.textSize
        outline.textAlign = Paint.Align.CENTER
        outline.strokeWidth = text.textSize * 0.25f
        for (p in e.players) {
            if (!p.alive || !onScreen(p.rx, p.ry)) continue
            if (p !== me && (me == null || !me.alive || hypot(p.rx - me.rx, p.ry - me.ry) > 6f) && !(p === threatWho && threatShown)) continue
            project(p.rx, p.ry)
            val rr = Rules.HEAD_R * u * pK
            val cx = pX
            val cy = pY - standUp(rr) - rr - 0.55f * u * pK
            if (cy < hudBottom || lbRect.contains(cx, cy)) continue // don't draw labels under the HUD
            if (p === me) {
                // a bobbing marker instead of your own name
                val my = cy + sin(clock * 5f) * 3 * dp
                path.reset()
                path.moveTo(cx - 9 * dp, my - 8 * dp)
                path.lineTo(cx + 9 * dp, my - 8 * dp)
                path.lineTo(cx, my + 5 * dp)
                path.close()
                stroke.color = 0xCC3A1F3A.toInt()
                stroke.strokeWidth = 3 * dp
                c.drawPath(path, stroke)
                fill.color = Color.WHITE
                c.drawPath(path, fill)
                continue
            }
            c.drawText(p.name, cx, cy, outline)
            text.color = Color.WHITE
            c.drawText(p.name, cx, cy, text)
        }
    }

    private fun drawPaw(c: Canvas, x: Float, y: Float, size: Float, color: Int, rot: Float) {
        c.save()
        c.translate(x, y)
        if (rot != 0f) c.rotate(rot)
        c.scale(size, size)
        fill.color = color
        c.drawPath(Look.paw, fill)
        c.restore()
    }

    // ---------------------------------------------------------------- threat telegraph

    private var threatWho: Player? = null

    /** How close any rival head is to my trail (render-side polyline, so it works on clients too). */
    private fun updateThreat(e: Engine, me: Player?, dt: Float) {
        threatD = 99f
        threatWho = null
        if (me != null && me.alive && me.trailing && !e.over) {
            val tl = trails[me.id]
            if (tl != null && tl.n >= 4) {
                for (q in e.players) {
                    if (q === me || !q.alive || q.protect > 0f) continue
                    if (hypot(q.rx - me.rx, q.ry - me.ry) > 40f) continue
                    var d = 99f
                    var k = 0
                    while (k < tl.n - 2) { // skip the newest point (it's under my own head)
                        val dd = hypot(q.rx - tl.d[k], q.ry - tl.d[k + 1])
                        if (dd < d) d = dd
                        k += 4
                    }
                    if (d < 1f) nearMissT = clock
                    if (d < threatD) { threatD = d; threatWho = q }
                }
            }
        }
        dangerT -= dt
        threatShownT += dt
        if (!threatShown && threatD < 4f) { threatShown = true; threatShownT = 0f }
        else if (threatShown && threatD > 4.6f && threatShownT > 0.5f) threatShown = false
        if (threatD < 2.5f) {
            if (dangerT <= 0f) { dangerT = 60f / 110f; Audio.play(Sfx.DANGER, 0.9f) }
            if (!inDanger) haptic(HapticFeedbackConstants.CLOCK_TICK) // one tick as danger starts, not a buzz
            inDanger = true
        } else if (threatD > 3f) {
            inDanger = false
        }
    }

    private fun drawThreatMarks(c: Canvas, e: Engine, me: Player?) {
        // early warning: an amber edge arrow for any off-screen rival heading toward your trail
        val tl = me?.let { trails[it.id] }
        if (me != null && me.alive && me.trailing && tl != null && tl.n >= 4) {
            for (q in e.players) {
                if (q === me || !q.alive || (q === threatWho && threatShown)) continue
                project(q.rx, q.ry)
                if (pX > 0f && pX < vw && pY > safeTop && pY < vh) continue
                var best = 99f; var bx = 0f; var by = 0f
                var k = 0
                while (k < tl.n) { val d = hypot(tl.d[k] - q.rx, tl.d[k + 1] - q.ry); if (d < best) { best = d; bx = tl.d[k]; by = tl.d[k + 1] }; k += 6 }
                if (best > 18f || best < 0.5f) continue
                val toward = (cos(q.angle) * (bx - q.rx) + sin(q.angle) * (by - q.ry)) / best
                if (toward >= 0.75f) amberT[q.id] = clock
                if (clock - amberT[q.id] > 0.5f) continue // stays up at least 0.5 s (no flicker)
                edgeArrow(c, pX, pY, 0xFFFFB020.toInt(), 11 * dp)
            }
        }
        val q = threatWho ?: return
        if (!threatShown || me == null) return
        project(q.rx, q.ry)
        val qx = pX
        val qy = pY
        if (qx > 0f && qx < vw && qy > safeTop && qy < vh) {
            val rr = Rules.HEAD_R * u * pK
            val by = qy - standUp(rr) - rr - 1.4f * u * pK
            fill.color = Color.WHITE
            c.drawCircle(qx, by, 11 * dp, fill)
            stroke.color = 0xFFFF4D6D.toInt()
            stroke.strokeWidth = 2.5f * dp
            c.drawCircle(qx, by, 11 * dp, stroke)
            text.textAlign = Paint.Align.CENTER
            text.textSize = 16 * dp
            text.color = 0xFFFF4D6D.toInt()
            c.drawText("!", qx, by + 6 * dp, text)
        } else edgeArrow(c, qx, qy, 0xFFFF4D6D.toInt(), 14 * dp)
    }

    /** Arrow at the screen edge pointing at an off-screen point (qx, qy). */
    private fun edgeArrow(c: Canvas, qx: Float, qy: Float, color: Int, s: Float) {
        val a = atan2(qy - vh / 2, qx - vw / 2)
        val m = 24 * dp
        val ex = (vw / 2 + cos(a) * vw).coerceIn(m, vw - m)
        val ey = (vh / 2 + sin(a) * vh).coerceIn(m + safeTop, vh - m)
        path.reset()
        path.moveTo(ex + cos(a) * s, ey + sin(a) * s)
        path.lineTo(ex + cos(a + 2.5f) * s, ey + sin(a + 2.5f) * s)
        path.lineTo(ex + cos(a - 2.5f) * s, ey + sin(a - 2.5f) * s)
        path.close()
        fill.color = color
        c.drawPath(path, fill)
    }

    // ---------------------------------------------------------------- effects

    private fun spawn(type: Int, x: Float, y: Float, vx: Float, vy: Float, life: Float, size: Float, color: Int, grav: Float) {
        if (pcount >= maxP) return
        val i = pcount++
        px[i] = x; py[i] = y; pvx[i] = vx; pvy[i] = vy
        plife[i] = life; pmax[i] = life; psize[i] = size; pcol[i] = color
        ptype[i] = type; prot[i] = (rnd.nextFloat() - 0.5f) * 60f; pgrav[i] = grav
    }

    private fun burst(x: Float, y: Float, n0: Int, color: Int, speed: Float, size: Float, life: Float = 0.9f) {
        val n = if (Comfort.reduce) min(20, n0 / 2) else n0
        for (k in 0 until n) {
            val a = rnd.nextFloat() * 2f * PI.toFloat()
            val s = speed * (0.4f + rnd.nextFloat() * 0.8f)
            spawn(if (k % 3 == 0) 1 else 0, x, y, cos(a) * s, sin(a) * s - speed * 0.3f, life * (0.6f + rnd.nextFloat() * 0.6f),
                size * (0.6f + rnd.nextFloat() * 0.8f), color, speed * 0.8f)
        }
    }

    private fun ring(x: Float, y: Float, n: Int, color: Int, speed: Float) {
        for (k in 0 until n) {
            val a = k * 2f * PI.toFloat() / n
            spawn(0, x, y, cos(a) * speed, sin(a) * speed, 0.55f, 0.28f, color, 0f)
        }
    }

    private fun updateParticles(dt: Float) {
        var i = 0
        while (i < pcount) {
            plife[i] -= dt
            if (plife[i] <= 0f) {
                val l = --pcount
                px[i] = px[l]; py[i] = py[l]; pvx[i] = pvx[l]; pvy[i] = pvy[l]
                plife[i] = plife[l]; pmax[i] = pmax[l]; psize[i] = psize[l]; pcol[i] = pcol[l]
                ptype[i] = ptype[l]; prot[i] = prot[l]; pgrav[i] = pgrav[l]
                continue
            }
            pvy[i] += pgrav[i] * dt
            pvx[i] *= 1f - dt * 1.5f
            pvy[i] *= 1f - dt * 1.5f
            px[i] += pvx[i] * dt
            py[i] += pvy[i] * dt
            i++
        }
    }

    private fun drawParticles(c: Canvas) {
        for (i in 0 until pcount) {
            if (!onScreen(px[i], py[i], 1f)) continue
            val t = plife[i] / pmax[i]
            val fadeIn = min(1f, (pmax[i] - plife[i]) / 0.06f)
            val a = (min(1f, t * 2.5f) * fadeIn * 255).toInt()
            val col = (a shl 24) or (pcol[i] and 0xFFFFFF)
            project(px[i], py[i])
            val s = psize[i] * u * pK * (0.6f + 0.4f * t)
            val y = pY - standUp(Rules.HEAD_R * u * pK) * 0.6f // sparkles float at pet height
            if (ptype[i] == 0) drawPaw(c, pX, y, s * 2f, col, prot[i])
            else { fill.color = col; c.drawCircle(pX, y, s * 0.6f, fill) }
        }
    }

    private fun drawTexts(c: Canvas, dt: Float) {
        val it = texts.iterator()
        while (it.hasNext()) {
            val t = it.next()
            t.age += dt
            if (t.age > 1.3f) { it.remove(); continue }
            t.y -= dt * 1.6f
            val pop = if (t.age < 0.15f) 0.6f + t.age / 0.15f * 0.5f else 1.1f - min(0.1f, t.age - 0.15f)
            val a = (min(1f, (1.3f - t.age) * 3f) * 255).toInt()
            text.textAlign = Paint.Align.CENTER
            project(t.x, t.y)
            val tx = pX
            val ty = pY - standUp(Rules.HEAD_R * u * pK) * 2f
            text.textSize = t.size * dp * pop * (if (tilt) pK.coerceIn(0.7f, 1.2f) else 1f)
            outline.textAlign = Paint.Align.CENTER
            outline.textSize = text.textSize
            outline.strokeWidth = text.textSize * 0.2f
            outline.alpha = a
            text.color = (a shl 24) or (t.color and 0xFFFFFF)
            val hw = text.measureText(t.s) / 2 + 6 * dp
            val cx = tx.coerceIn(hw, max(hw, vw - hw))
            val cy = ty.coerceIn(hudBottom + text.textSize, vh - 24 * dp)
            c.drawText(t.s, cx, cy, outline)
            c.drawText(t.s, cx, cy, text)
            outline.alpha = 0xCC
        }
    }

    private fun processFx(e: Engine, me: Player?) {
        val myId = session.myId
        if (lastFx < 0) { lastFx = e.fx.lastOrNull()?.seq ?: 0 }
        var newest = lastFx
        for (f in e.fx) {
            if (f.seq <= lastFx) continue
            newest = max(newest, f.seq)
            val near = onScreen(f.x, f.y, 2f)
            val col = e.player(f.who)?.color ?: 0xFFFF4D6D.toInt()
            when (f.type) {
                FxType.CAPTURE -> {
                    // wipe the new land in from the loop's centroid
                    terr[f.who]?.let { oldTerr[f.who] = Path(it) }
                    revT[f.who] = 0f
                    revX[f.who] = f.x; revY[f.who] = f.y
                    revR[f.who] = sqrt(f.value / PI.toFloat()) / e.res * 1.8f + 2f
                    capT[f.who] = clock
                    if (f.who == myId) onMyCapture(e, f, col)
                    else if (near) burst(f.x, f.y, 10, col, 4f, 0.22f)
                }
                FxType.BALL -> {
                    // the ball bursts: confetti + the claimed circle wipes in from the ball
                    terr[f.who]?.let { oldTerr[f.who] = Path(it) }
                    revT[f.who] = 0f
                    revX[f.who] = f.x; revY[f.who] = f.y
                    revR[f.who] = Rules.BALL_R + 0.5f
                    capT[f.who] = clock
                    if (f.who == myId) {
                        Audio.play(Sfx.POP)
                        for (k in 0 until 6) burst(f.x, f.y - 0.6f, 6, BALL_COLORS[k], 6f, 0.28f, 1.1f)
                        ring(f.x, f.y, 18, 0xFFFFFFFF.toInt(), 6f)
                    }
                    if (f.who == myId) {
                        powerBanner(Pickups.title[Pickups.BEACH], Pickups.hint[Pickups.BEACH])
                        haptic(confirmHaptic)
                    }
                }
                FxType.PICKUP -> {
                    // only your own pickups get the burst, sound and banner; a rival's is silent
                    if (f.who == myId) {
                        burst(f.x, f.y - 0.6f, 14, PICK_RING[f.value.coerceIn(0, 3)], 4f, 0.24f, 0.8f)
                        powerBanner(Pickups.title[f.value.coerceIn(0, 3)], Pickups.hint[f.value.coerceIn(0, 3)])
                        val snd = when (f.value) { Pickups.BONE -> Sfx.ZOOM; Pickups.BUBBLE -> Sfx.BUBBLE; Pickups.YARN -> Sfx.YARN; else -> -1 }
                        if (snd >= 0) Audio.play(snd)
                        haptic(confirmHaptic)
                    }
                }
                FxType.GOLD_NEW -> {
                    val g = e.player(f.who)
                    if (g != null) {
                        powerBanner("👑 Golden pet: ${g.name}", "Catch it for bonus land")
                        Audio.play(Sfx.GOLD, 0.7f)
                    }
                }
                FxType.GOLD -> {
                    terr[f.who]?.let { oldTerr[f.who] = Path(it) }
                    revT[f.who] = 0f
                    revX[f.who] = f.x; revY[f.who] = f.y
                    revR[f.who] = Rules.BALL_R + 0.5f
                    capT[f.who] = clock
                    if (near || f.who == myId) {
                        for (k in 0 until 3) burst(f.x, f.y - 0.6f, 10, 0xFFFFD166.toInt(), 6f, 0.3f, 1.2f)
                        ring(f.x, f.y, 20, 0xFFFFD166.toInt(), 7f)
                    }
                    if (f.who == myId) {
                        powerBanner("👑 Golden catch!", "Bonus land is yours")
                        Audio.play(Sfx.GOLD)
                        haptic(confirmHaptic)
                    }
                }
                FxType.SURROUND -> {
                    // one short callout; the KO that follows brings the catch sound and the land wipe
                    if (f.value == myId) { texts.add(FloatText(f.x, f.y - 1.2f, "Surrounded!", 0xFFFFD166.toInt(), 18f)); lastSurroundT = clock }
                    if (f.who == myId) surroundedMe = true
                }
                FxType.BUMP -> {
                    if (near || f.who == myId) {
                        Audio.play(Sfx.BOOP)
                        burst(f.x, f.y, 8, 0xFFFFFFFF.toInt(), 3f, 0.18f, 0.6f)
                    }
                }
                FxType.KO -> {
                    terr[f.who]?.let { fadeTerr[f.who] = Path(it); fadeT[f.who] = 0f }
                    e.player(f.who)?.let { v -> if (near || f.who == myId) caughtAnims.add(CaughtAnim(v.char, v.color, f.x, f.y, faceA[v.id])) }
                    if (near || f.who == myId) {
                        burst(f.x, f.y, 26, col, 6f, 0.3f, 1.1f)
                    }
                    when {
                        f.who == myId -> onMyKo(e, f)
                        f.value == myId -> {
                            Audio.play(Sfx.CAUGHT)
                            hitStop = 0.12f
                            ring(f.x, f.y, 16, 0xFFFFD166.toInt(), 7f)
                            streak = if (clock - lastMyKoT < 8f) streak + 1 else 1
                            lastMyKoT = clock
                            val label = when (streak) {
                                1 -> "Caught!"
                                else -> "Caught x$streak!"
                            }
                            // a surround already said it: one callout, not two stacked
                            if (clock - lastSurroundT > 0.2f) texts.add(FloatText(f.x, f.y - 1.2f, label, 0xFFFFD166.toInt(), 18f))
                            haptic(confirmHaptic)
                        }
                        near -> Audio.play(Sfx.KO, 0.6f)
                    }
                }
            }
        }
        lastFx = newest
        if (e.over && !endSoundPlayed) {
            endSoundPlayed = true
            val won = e.winnerId == myId
            Audio.play(if (won) Sfx.WIN else Sfx.LOSE)
            if (won) { Audio.duck(); me?.let { Audio.play(Sfx.PET + it.char, 0.8f) } }
            if (won && me != null) burst(me.rx, me.ry, 30, 0xFFFFD166.toInt(), 7f, 0.25f, 1.6f)
        }
    }

    private fun onMyCapture(e: Engine, f: Fx, col: Int) {
        val pct = f.value * 100f / max(1, e.landCells)
        combo = if (clock - lastCapT < 6f) combo + 1 else 0
        lastCapT = clock
        Audio.play(Sfx.CAPTURE, 1f, min(combo, 5).toFloat())
        haptic(confirmHaptic)
        bounceT = 0f
        bounceX = f.x; bounceY = f.y
        // calm by default: the land wipe, a rising chime and a tick; words only for a rare big claim
        // juicy pet words for bigger claims: your pet's own word, bigger and golder as the claim grows
        val char = e.player(session.myId)?.char ?: 0
        when {
            pct >= 10f -> texts.add(FloatText(f.x, f.y - 0.5f, CLAIM_HUGE[rnd.nextInt(CLAIM_HUGE.size)], 0xFFFFD166.toInt(), 26f))
            pct >= 6f -> texts.add(FloatText(f.x, f.y - 0.5f, CLAIM_PET[char.coerceIn(0, 7)], 0xFFFFD166.toInt(), 22f))
            pct >= 3f -> texts.add(FloatText(f.x, f.y - 0.5f, CLAIM_NICE[rnd.nextInt(CLAIM_NICE.size)], 0xFFFFFFFF.toInt(), 18f))
        }
        if (pct >= 5f) e.player(session.myId)?.let { Audio.play(Sfx.PET + it.char, 0.5f) } // your pet cheers
        if (clock - nearMissT < 3f) { nearMissT = -99f; Audio.play(Sfx.WHOOSH, 0.6f) }
        burst(f.x, f.y, (6 + f.value / 60).coerceAtMost(14), col, 4f, 0.24f)
    }

    private fun onMyKo(e: Engine, f: Fx) {
        val me = e.player(session.myId)
        Audio.play(Sfx.MY_KO)
        Audio.duck()
        shakeT = 0f // a single gentle wobble
        koPan.snap(camX, camY)
        koCut = 0.3f
        koCutDone = false
        haptic(HapticFeedbackConstants.LONG_PRESS)
        killerId = f.value
        val killer = e.player(f.value)
        banner = if (killer == null || killer.id == session.myId) "YARD LOST" else "CAUGHT BY\n${killer.name.uppercase()}"
        bannerT = 2.4f
        koX = f.x; koY = f.y
        koFollow = if (killer != null && killer.id != session.myId) killer.id else 0
        koZoomT = CAUGHT_ANIM + 0.4f // hold on the spot for the animation, then pan to the catcher
        koHold = CAUGHT_ANIM
        if (me != null && me.out) {
            // a beat of slow-motion on the catcher before the card
            slowMo = 0.7f
            cardWait = CAUGHT_ANIM + 0.4f
        }
    }

    // ---------------------------------------------------------------- HUD

    private val panel = 0xB00B4A42.toInt()

    private fun pill(c: Canvas, l: Float, t: Float, r: Float, b: Float, color: Int = panel) {
        fill.color = color
        tmp.set(l, t, r, b)
        val rad = min((b - t) / 2f, 16 * dp)
        c.drawRoundRect(tmp, rad, rad, fill)
    }

    private fun outlined(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, align: Paint.Align = Paint.Align.CENTER) {
        text.textAlign = align
        text.textSize = size
        text.color = color
        outline.typeface = text.typeface
        outline.textAlign = align
        outline.textSize = size
        outline.strokeWidth = size * 0.22f
        outline.alpha = Color.alpha(color) * 0xCC / 255
        c.drawText(s, x, y, outline)
        c.drawText(s, x, y, text)
        outline.alpha = 0xCC
    }

    private fun drawHud(c: Canvas, e: Engine, me: Player?, dt: Float) {
        val pad = 12f * dp
        val top = safeTop + 6 * dp
        val showBoard = me == null || (me.alive && !e.over) // only while you're in play
        if (!showBoard) lbRect.setEmpty()
        hudBottom = top + 78 * dp
        // pause button, top-left
        pauseBtn.set(pad, top + 4 * dp, pad + 38 * dp, top + 42 * dp)
        if (!e.over) {
            fill.color = 0xC00B4A42.toInt()
            c.drawCircle(pauseBtn.centerX(), pauseBtn.centerY(), 19 * dp, fill)
            fill.color = Look.CREAM
            tmp.set(pauseBtn.centerX() - 7 * dp, pauseBtn.centerY() - 8 * dp, pauseBtn.centerX() - 2.5f * dp, pauseBtn.centerY() + 8 * dp)
            c.drawRoundRect(tmp, 2 * dp, 2 * dp, fill)
            tmp.offset(9.5f * dp, 0f)
            c.drawRoundRect(tmp, 2 * dp, 2 * dp, fill)
        }

        // --- top bar: avatar, progress toward the goal, flag
        if (me != null) {
            val bw = 220 * dp
            val l = vw / 2 - bw / 2
            pill(c, l, top, l + bw, top + 44 * dp, 0xC00B4A42.toInt())
            pets.draw(c, me.char, l + 22 * dp, top + 38 * dp, 24 * dp, me.color, 0.45f, 0.9f, 0f, 0f, clock,
                if (me.alive) Species.MOOD_NORMAL else Species.MOOD_SAD, shadow = false)
            val pct = e.percent(me)
            val goal = if (e.fullCapture) 100f else max(1f, e.ranking().firstOrNull()?.let { e.percent(it) } ?: 1f)
            val target = (pct / goal).coerceIn(0f, 1f)
            if (abs(target - barTo) > 1e-4f) {
                val shown = barShown()
                if (target > barTo + 1e-3f && !Comfort.reduce && clock - lastBarFlash > 0.4f) { barFlash = 0.1f; lastBarFlash = clock }
                barFrom = shown; barTo = target; barT = 0f
            }
            barT += dt
            barFlash = max(0f, barFlash - dt)
            val bx = l + 42 * dp
            val bww = 140 * dp
            val by = top + 13 * dp
            pill(c, bx, by, bx + bww, by + 18 * dp, 0x40FFFFFF)
            val fw = max(18 * dp * 0.9f, bww * barShown())
            if (barShown() > 0.001f) pill(c, bx, by, bx + fw, by + 18 * dp, 0xFFFF4D6D.toInt())
            if (barFlash > 0f) pill(c, bx, by, bx + fw, by + 18 * dp, ((barFlash / 0.1f * 140).toInt() shl 24) or 0xFFFFFF)
            emoji.textSize = 18 * dp
            c.drawText(if (e.fullCapture) "🚩" else "👑", bx + bww + 18 * dp, top + 29 * dp, emoji)
            val label = if (e.fullCapture) "${Math.round(pct)} / 100%" else "${Math.round(pct)}%"
            outlined(c, label, bx + bww / 2, by + 14 * dp, 14 * dp, Color.WHITE)
        }

        // --- one small pill: lives in solo, the countdown in a party (labels cached: no per-frame strings)
        val ty = top + 50 * dp
        val pillKey = if (e.timed) ceil(e.timeLeft).toInt() else if (local && me != null && level.lives > 1) 1000 + me.lives else -1
        if (pillKey != lastPillKey) {
            lastPillKey = pillKey
            pillLabel = when {
                pillKey < 0 -> ""
                pillKey >= 1000 -> "❤️".repeat((pillKey - 1000).coerceAtLeast(0)) + "🤍".repeat((level.lives - (pillKey - 1000)).coerceAtLeast(0))
                else -> "⏳ %d:%02d".format(pillKey / 60, pillKey % 60)
            }
        }
        if (pillLabel.isNotEmpty()) {
            val urgent = e.timed && pillKey <= 20 && e.startDelay <= 0f && !e.over
            text.textSize = 14 * dp
            val tw = text.measureText(pillLabel) + 24 * dp
            pill(c, vw / 2 - tw / 2, ty, vw / 2 + tw / 2, ty + 26 * dp, if (urgent) 0xE0FF4D6D.toInt() else 0xC00B4A42.toInt())
            text.textAlign = Paint.Align.CENTER
            text.color = Color.WHITE
            c.drawText(pillLabel, vw / 2, ty + 18 * dp, text)
        }

        // --- leaderboard: just your rank; tap it to see the top 3
        if (showBoard && me != null) {
            rankTimer -= dt
            if (rankTimer <= 0f) {
                rankTimer = 0.3f
                myRank = 1 + e.players.count { it.cells > me.cells } // ties share a rank
                rankCount = e.players.count { it.alive || it.cells > 0 }
                rankLabel = "#$myRank of $rankCount"
                if (lbExpanded) { rankRows.clear(); rankRows.addAll(e.ranking().take(3)) }
            }
            text.textSize = 12 * dp
            if (!lbExpanded) {
                val w = text.measureText(rankLabel) + 20 * dp
                lbRect.set(vw - pad - w, ty, vw - pad, ty + 26 * dp)
                pill(c, lbRect.left, lbRect.top, lbRect.right, lbRect.bottom, 0x800B4A42.toInt())
                text.textAlign = Paint.Align.CENTER
                text.color = Look.SUN
                c.drawText(rankLabel, lbRect.centerX(), ty + 17.5f * dp, text)
            } else {
                val lbW = 128 * dp
                val lbX = vw - pad - lbW
                val n = rankRows.size + (if (me !in rankRows) 1 else 0)
                lbRect.set(lbX, ty, vw - pad, ty + (n * 18 + 8) * dp)
                pill(c, lbRect.left, lbRect.top, lbRect.right, lbRect.bottom, 0xB00B4A42.toInt())
                var k = 0
                for (p in rankRows) { leaderRow(c, e, p, me, lbX, ty + (17 + k * 18) * dp); k++ }
                if (me !in rankRows) leaderRow(c, e, me, me, lbX, ty + (17 + k * 18) * dp)
            }
        }

        // --- feed: two newest lines that aren't about me (I get a banner instead)
        text.textSize = 12 * dp
        // newest line that isn't about me (no per-frame list building)
        var newest: Feed? = null
        for (f in e.feed) if (f.victim != session.myId) newest = f
        var fy = top + 98 * dp
        val lbW = lbRect.width()
        val maxW = if (showBoard) vw - lbW - pad * 3 else vw - pad * 2
        newest?.let { f ->
            val a = (min(1f, (Engine.FEED_LIFE - f.age) * 2f) * 255).toInt().coerceIn(0, 255)
            var s = f.text
            while (text.measureText(s) > maxW - 20 * dp && s.length > 4) s = s.dropLast(2) + "…"
            val w = text.measureText(s)
            val cx = if (showBoard) pad + w / 2 + 10 * dp else vw / 2
            pill(c, cx - w / 2 - 10 * dp, fy - 15 * dp, cx + w / 2 + 10 * dp, fy + 6 * dp, ((a * 0.6f).toInt() shl 24) or 0x0B4A42)
            text.textAlign = Paint.Align.CENTER
            text.color = (a shl 24) or 0xFFFFFF
            c.drawText(s, cx, fy, text)
            fy += 24 * dp
        }

        drawPowerBanner(c, top + 130 * dp, dt)
        drawMinimap(c, e, me, dt)
        drawJoystick(c, e, me)
        drawTutorialHud(c)
        drawCountdown(c, e, dt)

        // --- caught with lives left: one short line under the HUD, a heart slips away, gone after 1.5 s
        if (me != null && !me.alive && !me.out && !e.over) {
            val t = Rules.RESPAWN - me.respawn
            if (t >= CAUGHT_ANIM && t < CAUGHT_ANIM + 1.5f) { // after the caught animation
                val killer = e.player(killerId)?.takeIf { it.id != me.id }
                val line = if (killer == null) "Yard lost" else if (surroundedMe) "Surrounded by ${killer.name}" else "Caught by ${killer.name}"
                val tt = t - CAUGHT_ANIM
                val a = min(1f, min(tt / 0.2f, (1.5f - tt) / 0.3f)).coerceIn(0f, 1f)
                text.textSize = 15 * dp
                val tw = text.measureText(line)
                val y = top + 96 * dp
                c.saveLayerAlpha(null, (a * 255).toInt())
                val x0 = vw / 2 - (tw + (if (killer != null) 24 * dp else 0f)) / 2
                if (killer != null) pets.draw(c, killer.char, x0 + 9 * dp, y + 4 * dp, 12 * dp, killer.color, 0.45f, 0.9f, 0f, 0f, clock, shadow = false)
                outlined(c, line, x0 + (if (killer != null) 24 * dp else 0f) + tw / 2, y, 15 * dp, Look.CREAM)
                // hearts: the one just lost shrinks and fades
                emoji.textSize = 14 * dp
                val n = me.lives + 1
                for (k in 0 until n) {
                    val hx = vw / 2 + (k - (n - 1) / 2f) * 18 * dp
                    val lost = k == n - 1
                    val f = if (lost) (1f - ((tt - 0.2f) / 0.8f).coerceIn(0f, 1f)) else 1f
                    if (f <= 0f) continue
                    emoji.alpha = (f * 255).toInt()
                    c.save(); c.scale(0.6f + 0.4f * f, 0.6f + 0.4f * f, hx, y + 18 * dp)
                    c.drawText("❤️", hx, y + 24 * dp, emoji)
                    c.restore()
                }
                emoji.alpha = 255
                c.restore()
            }
        }
        drawStartHint(c, e, me)

        buttons.clear()
        // the dim behind cards rises slowly (FlashGuard) and never strobes
        val wantDim = (paused && !e.over) || ((e.over || (me != null && me.out && !watching)) && cardWait <= 0f)
        val dv = dimGuard.update(if (wantDim) 0xB0 / 255f else 0f, dt)
        if (dv > 0.003f) { fill.color = ((dv * 255).toInt() shl 24) or (Look.DEEP and 0xFFFFFF); c.drawRect(0f, 0f, vw, vh, fill) }
        if (paused && !e.over) { cardOpen = true; cardShown = true; drawPauseCard(c); return }
        val showCard = e.over || (me != null && me.out && !watching)
        if (showCard) {
            if (cardWait < 0f) cardWait = 0f
            if (cardWait > 0f) cardWait -= dt
        }
        cardOpen = showCard
        cardShown = showCard && cardWait <= 0f
        if (showCard && cardWait <= 0f) {
            cardT += dt
            if (e.over) drawResults(c, e, me) else drawOutCard(c, me!!)
        } else if (!showCard) cardT = 0f
    }

    private fun leaderRow(c: Canvas, e: Engine, p: Player, me: Player, lbX: Float, y: Float) {
        text.textSize = 11 * dp
        text.textAlign = Paint.Align.LEFT
        text.color = if (p === me) Look.SUN else Color.WHITE
        c.drawText("${1 + e.players.count { it.cells > p.cells }}", lbX + 8 * dp, y, text)
        pets.draw(c, p.char, lbX + 26 * dp, y + 3 * dp, 11 * dp, p.color, 0.45f, 0.9f, 0f, 0f, clock + p.id, shadow = false)
        c.drawText(p.name.take(7), lbX + 38 * dp, y, text)
        text.textAlign = Paint.Align.RIGHT
        c.drawText("${Math.round(e.percent(p))}%", lbX + 120 * dp, y, text)
    }

    private fun barShown(): Float {
        val k = (barT / 0.35f).coerceIn(0f, 1f)
        val ease = 1f - (1f - k) * (1f - k) * (1f - k)
        return barFrom + (barTo - barFrom) * ease
    }

    private fun drawCountdown(c: Canvas, e: Engine, dt: Float) {
        val label: String
        val t: Float
        if (e.startDelay > 0f) {
            val n = ceil(e.startDelay / TICK).toInt()
            label = n.toString()
            t = TICK - (e.startDelay - (n - 1) * TICK)
        } else if (goT > 0f) {
            goT -= dt
            label = "Go!"
            t = 0.6f - goT
        } else return
        val k = (t / 0.2f).coerceIn(0f, 1f)
        val s = if (Comfort.reduce) 1.1f - 0.1f * k else 1.4f - 0.4f * backOut(k)
        val a = if (label == "Go!") (min(1f, goT / 0.25f) * 255).toInt() else 255
        c.save()
        c.scale(s, s, vw / 2, vh * 0.4f)
        outlined(c, label, vw / 2, vh * 0.4f + 22 * dp, 64 * dp, (a shl 24) or (if (label == "Go!") 0xFFD166 else 0xFFFFFF))
        c.restore()
    }

    private fun drawMinimap(c: Canvas, e: Engine, me: Player?, dt: Float) {
        if (local && level.id <= 1) return
        var bmp = mini
        if (bmp == null) {
            bmp = Bitmap.createBitmap(e.gw, e.gh, Bitmap.Config.ARGB_8888)
            mini = bmp
            miniPixels = IntArray(e.gw * e.gh)
        }
        miniTimer -= dt
        if (miniTimer <= 0f) {
            miniTimer = 0.3f
            for (i in 0 until e.gw * e.gh) {
                val t = e.trail[i].toInt()
                val o = e.owner[i].toInt()
                miniPixels[i] = when {
                    !e.mask[i] -> 0
                    t != 0 -> light[t] or 0xFF000000.toInt()
                    o != 0 -> base[o]
                    else -> level.ground
                }
            }
            bmp.setPixels(miniPixels, 0, e.gw, 0, 0, e.gw, e.gh)
        }
        val size = vw * 0.22f
        val l = 12 * dp
        val b = vh - 22 * dp
        val t = b - size
        pill(c, l - 5 * dp, t - 5 * dp, l + size + 5 * dp, b + 5 * dp, 0x600B4A42)
        tmp.set(l, t, l + size, b)
        bmpPaint.alpha = 0xD9
        c.drawBitmap(bmp, null, tmp, bmpPaint)
        val k = size / e.worldSize
        for (p in e.players) {
            if (!p.alive) continue
            fill.color = if (p === me) Color.WHITE else dark[p.id]
            c.drawCircle(l + p.rx * k, t + p.ry * k, if (p === me) 4f * dp else 2.5f * dp, fill)
            if (p === me) { fill.color = p.color; c.drawCircle(l + p.rx * k, t + p.ry * k, 2.5f * dp, fill) }
        }
    }

    private fun drawJoystick(c: Canvas, e: Engine, me: Player?) {
        val ring = 48 * dp
        if (steerId < 0) {
            if (level.id <= 1 && !e.over && me != null && me.alive) {
                val gx = vw / 2
                val gy = vh - 110 * dp
                fill.color = 0x18FFFFFF
                c.drawCircle(gx, gy, ring, fill)
                stroke.color = 0x18FFFFFF
                stroke.strokeWidth = 3 * dp
                c.drawCircle(gx, gy, ring, stroke)
            }
            return
        }
        fill.color = 0x22FFFFFF
        c.drawCircle(ax, ay, ring, fill)
        stroke.color = 0x55FFFFFF
        stroke.strokeWidth = 3 * dp
        c.drawCircle(ax, ay, ring, stroke)
        val col = me?.color ?: 0xFFFF85C0.toInt()
        drawPaw(c, kx, ky, 44 * dp, (col and 0xFFFFFF) or 0xCC000000.toInt(), 0f)
    }

    // ---------------------------------------------------------------- result cards

    /** Dims the game, then slides/scales the card in. Call [endCard] after drawing its contents. */
    /**
     * A big cream pet tag hanging on a string: dims the game, then swings the
     * tag in. Call [endCard] after drawing its contents.
     */
    private fun beginCard(c: Canvas, h: Float): RectF {
        val k = (cardT / 0.28f).coerceIn(0f, 1f)
        val pw = min(vw - 32 * dp, 380 * dp)
        val l = (vw - pw) / 2
        val t = (vh - h) / 2 + 14 * dp
        val r = RectF(l, t, l + pw, t + h)
        val e = if (Comfort.reduce) k * (2f - k) else backOut(k)
        val s = 0.9f + 0.1f * e
        c.saveLayerAlpha(null, (min(1f, cardT / 0.35f) * 255).toInt()) // the bright card fades in, no pop
        c.save()
        c.translate(0f, (1f - e) * 60 * dp)
        c.rotate((1f - e) * -6f, r.centerX(), r.top)
        c.scale(s, s, r.centerX(), r.centerY())
        // string up to the top of the screen
        stroke.color = Look.STEEL
        stroke.strokeWidth = 3 * dp
        path.reset()
        path.moveTo(r.centerX(), r.top + 18 * dp)
        path.cubicTo(r.centerX() - 26 * dp, r.top - 40 * dp, r.centerX() + 20 * dp, r.top - 90 * dp, r.centerX() - 8 * dp, -10f)
        c.drawPath(path, stroke)
        val rad = 24 * dp
        fill.color = Look.DEEP
        tmp.set(r.left, r.top + 8 * dp, r.right, r.bottom + 8 * dp)
        c.drawRoundRect(tmp, rad, rad, fill)
        fill.color = Look.CREAM
        c.drawRoundRect(r, rad, rad, fill)
        // punched hole with a steel eyelet
        fill.color = Look.STEEL
        c.drawCircle(r.centerX(), r.top + 18 * dp, 9 * dp, fill)
        fill.color = Look.DEEP
        c.drawCircle(r.centerX(), r.top + 18 * dp, 5 * dp, fill)
        return r
    }

    private fun endCard(c: Canvas) { c.restore(); c.restore() }

    private fun rowAlpha(k: Int) = ((cardT - 0.12f - k * 0.06f) / 0.15f).coerceIn(0f, 1f)

    /** Secondary actions on the left (outline), the primary on the right (filled, pulsing). */
    /** Secondary actions on the left (outlined), the primary on the right (enamel slab, gently pulsing). */
    private fun cardButtons(c: Canvas, r: RectF, labels: List<Pair<String, String>>) {
        val bh = 56 * dp
        val by = r.bottom - bh - 20 * dp
        val gap = 12 * dp
        val bw = (r.width() - 40 * dp - gap * (labels.size - 1)) / labels.size
        val live = cardT >= (if (paused) 0.25f else 0.6f) // input lockout so a stray tap doesn't skip the card
        labels.forEachIndexed { k, (label, action) ->
            val primary = k == labels.size - 1
            val bl = r.left + 20 * dp + k * (bw + gap)
            val b = RectF(bl, by, bl + bw, by + bh)
            val rad = 16 * dp
            c.save()
            if (primary) {
                val s = if (Comfort.reduce) 1f else 1.02f + 0.02f * sin(clock * 2f * PI.toFloat() / 0.9f)
                c.scale(s, s, b.centerX(), b.centerY())
                fill.color = Look.DEEP
                tmp.set(b.left, b.top + 5 * dp, b.right, b.bottom + 5 * dp)
                c.drawRoundRect(tmp, rad, rad, fill)
                fill.color = Look.SUN
                c.drawRoundRect(b, rad, rad, fill)
            } else {
                stroke.color = Look.DEEP
                stroke.strokeWidth = 2.5f * dp
                tmp.set(b.left + dp, b.top + dp, b.right - dp, b.bottom - dp)
                c.drawRoundRect(tmp, rad, rad, stroke)
            }
            text.typeface = Look.engrave
            text.textAlign = Paint.Align.CENTER
            text.textSize = 19 * dp
            text.color = Look.DEEP
            c.drawText(label, b.centerX(), b.centerY() + 7 * dp, text)
            text.typeface = boldFace
            c.restore()
            if (live) { if (primary) buttons.add(0, b to action) else buttons.add(b to action) }
        }
    }

    /** Big engraved headline for the tag cards. */
    private fun engraved(c: Canvas, s: String, x: Float, y: Float, size: Float) {
        text.typeface = Look.engrave
        text.textAlign = Paint.Align.CENTER
        text.textSize = size
        text.letterSpacing = 0.04f
        text.color = 0x99FFFFFF.toInt()
        c.drawText(s, x, y + size * 0.05f, text)
        text.color = Look.DEEP
        c.drawText(s, x, y, text)
        text.letterSpacing = 0f
        text.typeface = boldFace
    }

    private fun body(c: Canvas, s: String, y: Float, size: Float = 15f, color: Int = 0xFF2D6B62.toInt()) {
        text.typeface = boldFace
        text.textAlign = Paint.Align.CENTER
        text.textSize = size * dp
        text.color = color
        c.drawText(s, vw / 2, y, text)
    }

    private fun drawPauseCard(c: Canvas) {
        cardT = pauseT
        val party = !session.canPause
        val r = beginCard(c, (if (party) 250 else 230) * dp)
        engraved(c, "PAUSED", vw / 2, r.top + 80 * dp, 38 * dp)
        body(c, if (party) "The party keeps playing while you're here." else "${level.emoji} ${level.name}", r.top + 112 * dp, 14f)
        if (party) body(c, "Tap Resume to jump back in.", r.top + 136 * dp, 13f, 0xFF3E7F75.toInt())
        cardButtons(c, r, if (party) listOf("Leave" to "menu", "Resume" to "resume")
            else listOf("Menu" to "menu", "Restart" to "retry", "Resume" to "resume"))
        endCard(c)
    }

    private fun drawOutCard(c: Canvas, me: Player) {
        val r = beginCard(c, 250 * dp)
        engraved(c, "CAUGHT!", vw / 2, r.top + 78 * dp, 38 * dp)
        body(c, me.lastKiller, r.top + 108 * dp)
        body(c, "Best yard %.1f%%, %d catches".format(me.best * 100f / max(1, session.engine.landCells), me.kills), r.top + 134 * dp, 14f)
        cardButtons(c, r, listOf("Menu" to "menu", "Watch" to "watch"))
        endCard(c)
    }

    /** Out of lives: just the headline, who caught you, and Try again / Menu. */
    private fun drawCaughtCard(c: Canvas, e: Engine) {
        val killer = e.player(killerId)?.takeIf { it.id != session.myId }
        val r = beginCard(c, (if (killer != null) 250 else 190) * dp)
        engraved(c, if (surroundedMe) "SURROUNDED!" else "CAUGHT!", vw / 2, r.top + 82 * dp, 38 * dp)
        if (killer != null) {
            Look.drawRoundTag(c, vw / 2, r.top + 128 * dp, 24 * dp, killer.color, fill)
            pets.draw(c, killer.char, vw / 2, r.top + 146 * dp, 22 * dp, killer.color, 0.45f, 0.9f, 0f, 0f, clock, Species.MOOD_HAPPY, shadow = false)
        }
        cardButtons(c, r, listOf("Menu" to "menu", "Try again" to "retry"))
        endCard(c)
    }

    private fun saveResult(e: Engine, me: Player?, won: Boolean) {
        if (resultSaved || !local || me == null) return
        resultSaved = true
        val id = level.id
        thisBest = me.best * 100f / max(1, e.landCells)
        prevBest = prefs.getFloat("best_$id", 0f)
        val ed = prefs.edit()
        if (thisBest > prevBest) ed.putFloat("best_$id", thisBest)
        ed.putString("last_run", "${level.emoji} ${level.name}, %.0f%%".format(thisBest))
        if (won) {
            val pct = e.percent(me)
            // ★ complete, ★★ under par time, ★★★ without losing a life
            stars = 1 + (if (e.time <= level.par) 1 else 0) + (if (me.deaths == 0) 1 else 0)
            if (stars > prefs.getInt("stars_$id", 0)) ed.putInt("stars_$id", stars)
        }
        ed.apply()
    }

    private fun drawResults(c: Canvas, e: Engine, me: Player?) {
        val won = e.winnerId != 0 && e.winnerId == session.myId
        saveResult(e, me, won)
        if (local && me != null && me.out) { drawCaughtCard(c, e); return }
        if (local) { drawWinCard(c, e, me, won); return }
        // party: who won, the ranking, two buttons
        val rows = e.ranking().take(6)
        val r = beginCard(c, (124 + rows.size * 28 + 104) * dp)
        engraved(c, if (won) "TOP DOG!" else "${(e.player(e.winnerId)?.name ?: "Someone").uppercase()} WINS", vw / 2, r.top + 82 * dp, 38 * dp)
        body(c, "${level.emoji} ${level.name}", r.top + 112 * dp)
        val y = r.top + 124 * dp
        rows.forEachIndexed { k, p ->
            val a = (rowAlpha(k) * 255).toInt()
            val ry = y + (22 + k * 28) * dp + (1f - rowAlpha(k)) * 10 * dp
            if (p === me) {
                fill.color = ((0x40 * a / 255) shl 24) or (Look.SUN and 0xFFFFFF)
                tmp.set(r.left + 14 * dp, ry - 20 * dp, r.right - 14 * dp, ry + 7 * dp)
                c.drawRoundRect(tmp, 10 * dp, 10 * dp, fill)
            }
            if (a > 200) pets.draw(c, p.char, r.left + 36 * dp, ry + 4 * dp, 14 * dp, p.color, 0.45f, 0.9f, 0f, 0f, clock + p.id, shadow = false)
            text.textSize = 15 * dp
            text.textAlign = Paint.Align.LEFT
            text.color = (a shl 24) or (Look.DEEP and 0xFFFFFF)
            c.drawText("${1 + e.players.count { it.cells > p.cells }}. ${p.name}", r.left + 54 * dp, ry, text)
            text.textAlign = Paint.Align.RIGHT
            c.drawText("%.0f%%".format(e.percent(p)), r.right - 24 * dp, ry, text)
        }
        cardButtons(c, r, if (session is HostSession) listOf("Lobby" to "lobby", "Rematch" to "rematch") else listOf("Menu" to "menu"))
        endCard(c)
    }

    /** Area complete: headline, stars, two numbers (land and time), two buttons. */
    private fun drawWinCard(c: Canvas, e: Engine, me: Player?, won: Boolean) {
        val r = beginCard(c, 330 * dp)
        engraved(c, if (won) "ALL YOURS!" else "ROUND OVER", vw / 2, r.top + 82 * dp, 38 * dp)
        if (me != null) pets.draw(c, me.char, vw / 2, r.top + 142 * dp, 30 * dp, me.color, 0.45f, 0.9f, 0f, 0f, clock,
            if (won) Species.MOOD_HAPPY else Species.MOOD_NORMAL, shadow = false, dance = won) // victory dance
        if (won) {
            // stars pop in one by one
            val sy = r.top + 186 * dp
            for (k in 0 until 3) {
                val at = 0.35f + k * 0.25f
                val earned = k < stars
                if (earned && cardT >= at && starsPlayed <= k) {
                    starsPlayed = k + 1
                    Audio.play(Sfx.STAR, 1f, k * 3f)
                    haptic(confirmHaptic)
                }
                val t = cardT - at
                val pop = if (Comfort.reduce) 0.1f else 0.3f
                val s = if (!earned) 1f else if (t < 0f) 0f else 1f + pop - pop * (t / 0.25f).coerceIn(0f, 1f)
                if (s <= 0f) continue
                text.textAlign = Paint.Align.CENTER
                text.textSize = 42 * dp * s
                text.color = if (earned) Look.SUN else 0x330B4A42
                val x = vw / 2 + (k - 1) * 48 * dp
                if (earned) { outline.textSize = text.textSize; outline.textAlign = Paint.Align.CENTER; outline.strokeWidth = 3 * dp; outline.typeface = boldFace; c.drawText("★", x, sy, outline) }
                c.drawText("★", x, sy, text)
            }
        }
        if (me != null) {
            val y = r.top + 210 * dp
            val cw = (r.width() - 40 * dp) / 2
            val vals = arrayOf("%.0f%%".format(e.percent(me)), "%d:%02d".format(survived.toInt() / 60, survived.toInt() % 60))
            val labels = arrayOf("land", "time")
            for (k in 0..1) {
                val sx = r.left + 20 * dp + cw * k + cw / 2
                text.typeface = Look.engrave
                text.textAlign = Paint.Align.CENTER
                text.textSize = 24 * dp
                text.color = Look.DEEP
                c.drawText(vals[k], sx, y + 22 * dp, text)
                text.typeface = boldFace
                text.textSize = 12 * dp
                text.color = 0xFF3E7F75.toInt()
                c.drawText(labels[k], sx, y + 38 * dp, text)
            }
        }
        cardButtons(c, r, if (won && level.id < Levels.all.size - 1) listOf("Menu" to "menu", "Next area" to "next") else listOf("Menu" to "menu", "Try again" to "retry"))
        endCard(c)
    }

    // ---------------------------------------------------------------- input

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = ev.actionIndex
                val x = ev.getX(i)
                val y = ev.getY(i)
                val hit = synchronized(session.lock) { buttons.firstOrNull { it.first.contains(x, y) } }
                if (hit != null) {
                    Audio.play(Sfx.CLICK)
                    when (hit.second) {
                        "watch" -> watching = true
                        "resume" -> resumeReq = true
                        else -> post { listener.onAction(hit.second) }
                    }
                    return true
                }
                if (cardOpen) return true
                if (lbRect.contains(x, y)) { lbExpanded = !lbExpanded; rankTimer = 0f; return true }
                if (pauseBtn.contains(x, y) || hypot(x - pauseBtn.centerX(), y - pauseBtn.centerY()) < 30 * dp) {
                    Audio.play(Sfx.CLICK)
                    pauseReq = true
                    return true
                }
                if (steerId < 0) {
                    steerId = ev.getPointerId(i)
                    ax = x; ay = y; kx = x; ky = y
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val i = ev.findPointerIndex(steerId)
                if (i >= 0) {
                    val x = ev.getX(i)
                    val y = ev.getY(i)
                    var dx = x - ax
                    var dy = y - ay
                    val d = hypot(dx, dy)
                    val maxR = 48 * dp
                    // full deflection = a little speed boost
                    if (d > 6 * dp) { steerAngle = screenToWorld(dx, dy); session.steer(steerAngle, d >= maxR * 0.95f) }
                    if (d > maxR * 1.4f) {
                        // the joystick follows the finger
                        ax = x - dx / d * maxR * 1.4f
                        ay = y - dy / d * maxR * 1.4f
                        dx = x - ax; dy = y - ay
                    }
                    val dd = hypot(dx, dy)
                    val cl = min(dd, maxR)
                    kx = ax + if (dd > 0) dx / dd * cl else 0f
                    ky = ay + if (dd > 0) dy / dd * cl else 0f
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { if (steerId >= 0) session.release(); steerId = -1 }
            MotionEvent.ACTION_POINTER_UP -> if (ev.getPointerId(ev.actionIndex) == steerId) { session.release(); steerId = -1 }
        }
        return true
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_SPACE || keyCode == KeyEvent.KEYCODE_BUTTON_A ||
            keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_DPAD_CENTER
        ) {
            val b = synchronized(session.lock) { buttons.firstOrNull() }
            if (b != null) post { listener.onAction(b.second) }
            return true
        }
        if (keyDir(keyCode) != null) { keys.add(keyCode); steerKeys(); return true }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keys.remove(keyCode)) { if (keys.isEmpty()) session.release() else steerKeys(); return true }
        return super.onKeyUp(keyCode, event)
    }

    private fun keyDir(k: Int): Pair<Int, Int>? = when (k) {
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_W -> 0 to -1
        KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_S -> 0 to 1
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_A -> -1 to 0
        KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_D -> 1 to 0
        else -> null
    }

    private fun steerKeys() {
        var x = 0; var y = 0
        for (k in keys) keyDir(k)?.let { x += it.first; y += it.second }
        if (x != 0 || y != 0) { steerAngle = screenToWorld(x.toFloat(), y.toFloat()); session.steer(steerAngle) }
    }

    override fun onGenericMotionEvent(ev: MotionEvent): Boolean {
        // only real sticks: hover/mouse events carry pixel coordinates on these axes
        if (!ev.isFromSource(InputDevice.SOURCE_JOYSTICK) || ev.actionMasked != MotionEvent.ACTION_MOVE) return super.onGenericMotionEvent(ev)
        val x = ev.getAxisValue(MotionEvent.AXIS_X)
        val y = ev.getAxisValue(MotionEvent.AXIS_Y)
        if (hypot(x, y) > 0.35f) { steerAngle = screenToWorld(x, y); session.steer(steerAngle, hypot(x, y) > 0.95f); return true }
        session.release()
        return super.onGenericMotionEvent(ev)
    }

    companion object {
        private const val PATTERN_TILE_U = 2.6f // world units per pattern tile
        /** Claim callouts: a few cute words for 3%+, your pet's own word for 6%+, big shouts for 10%+. */
        private val CLAIM_NICE = arrayOf("Pawsome!", "Treat time!", "Good pet!", "Yummy!", "Snack attack!", "Wiggle wiggle!")
        private val CLAIM_PET = arrayOf(
            "Hop-tastic! 🥕", "Purr-fect! 🐟", "Ruff ruff! 🦴", "Fox-tastic! 🍃",
            "Bam-boo-tiful! 🎋", "Oink-credible! 🌸", "Egg-cellent! 🐣", "Ribbit-ing! 🪷",
        )
        private val CLAIM_HUGE = arrayOf("MEGA ZOOMIES! 🐾", "Top dog! 👑", "The cat's meow! ✨", "Fur-nomenal! 🎉", "Best pet ever! 💖")
        private const val BANNER_TIME = 1.9f
        /** Badge ring colours per power-up type. */
        private val PICK_RING = intArrayOf(0xFFFF5A5F.toInt(), 0xFFF4A261.toInt(), 0xFF8FD3FF.toInt(), 0xFFFF85C0.toInt())
        /** Beach-ball panels: red, white, blue, yellow, white, green. */
        private val BALL_COLORS = intArrayOf(
            0xFFFF5A5F.toInt(), 0xFFFFFFFF.toInt(), 0xFF3D8BFF.toInt(),
            0xFFFFD166.toInt(), 0xFFFFFFFF.toInt(), 0xFF2EC4B6.toInt(),
        )
        private const val TICK = Rules.COUNTDOWN / 3f
        private const val REVEAL = 0.3f
        private const val CAUGHT_ANIM = 1.2f        // length of the caught animation (s)
        private const val STEP = 1f / 120f            // fixed simulation step
        private val BY_DEPTH = Comparator<Player> { a, b -> a.ry.compareTo(b.ry) }
        private val DASH = floatArrayOf(0.5f, 0.35f)
        private const val TILT_S = 0.8f      // vertical foreshortening of the ground (lower = flatter angle)
        private const val TILT_ZOOM = 1.2f   // 3D view sits a little closer
        private val TIPS = listOf(
            "Tip: shorter loops are safer early!",
            "Tip: walls are safe — slide along them!",
            "Tip: head home when a rival gets close!",
            "Tip: you can cross your own trail.",
            "Tip: catch a rival to take over their yard!",
        )

        /** Ease-out with a little overshoot. */
        fun backOut(t: Float): Float {
            val s = 1.70158f
            val x = t - 1f
            return 1f + x * x * ((s + 1f) * x + s)
        }

        fun shade(c: Int, f: Float): Int = Color.rgb((Color.red(c) * f).toInt(), (Color.green(c) * f).toInt(), (Color.blue(c) * f).toInt())
        fun mix(a: Int, b: Int, t: Float): Int = Color.rgb(
            (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
            (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt(),
        )
    }
}
