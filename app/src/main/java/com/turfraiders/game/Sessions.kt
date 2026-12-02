package com.turfraiders.game

import kotlin.math.abs

/** One running match, seen from this device. */
abstract class GameSession {
    abstract val engine: Engine
    abstract val myId: Int
    open val lock: Any = Any()
    abstract fun update(dt: Float)
    /** Finger steering toward [angle]; [boost] at full joystick deflection. */
    abstract fun steer(angle: Float, boost: Boolean = false)
    /** Finger lifted: stop if you're home, keep gliding if you're out. */
    abstract fun release()
    /** Solo matches can really pause; party matches keep running on the host. */
    open val canPause get() = false

    fun me(): Player? = engine.player(myId)
}

fun makeBots(e: Engine, count: Int, firstId: Int, colorStart: Int, skill: Float, avoidChars: Set<Int> = emptySet()) {
    val names = BOT_NAMES.shuffled(e.rng)
    val chars = Characters.emoji.indices.filter { it !in avoidChars }.shuffled(e.rng)
    for (k in 0 until count) {
        val s = (skill + (e.rng.nextFloat() - 0.5f) * 0.3f).coerceIn(0.1f, 1f)
        val ch = chars[k % chars.size]
        e.addPlayer(
            firstId + k, names[k % names.size], petColor(ch, e.players.map { it.color }),
            ch, Bot(e.rng.nextLong(), s),
        )
    }
}

/** Pet World area vs AI. */
class LocalSession(val level: Level, name: String, char: Int) : GameSession() {
    override val engine = Engine(level)
    override val myId = 1

    init {
        engine.addPlayer(1, name, petColor(char, emptyList()), char).lives = level.lives
        makeBots(engine, level.botCount, 20, 1, level.botSkill, setOf(char))
        engine.fullCapture = true
        engine.timed = false
        engine.waitForStart = true
        engine.gentleBumps = level.lives >= 2
        engine.start()
        engine.startDelay = Rules.COUNTDOWN
    }

    override fun update(dt: Float) = synchronized(lock) { engine.update(dt) }
    override fun steer(angle: Float, boost: Boolean) { me()?.let { it.target = angle; it.touching = true; it.boost = boost } }
    override fun release() { me()?.let { it.touching = false; it.boost = false } }
    override val canPause get() = true
}

/** Host of a Wi-Fi pet party: runs the real simulation and streams it. */
class HostSession(override val engine: Engine, private val host: LanHost) : GameSession() {
    override val myId = 1
    private var sendAcc = 0f

    override fun update(dt: Float) {
        synchronized(lock) {
            engine.update(dt)
            sendAcc += dt
            if (sendAcc >= 1f / 30f) {
                sendAcc = 0f
                if (host.conns.isNotEmpty()) host.broadcast(Msg.frame(Msg.SNAP) { Wire.write(engine, it, false) })
                engine.clearDirty()
            }
        }
    }

    override fun steer(angle: Float, boost: Boolean) { me()?.let { it.target = angle; it.touching = true; it.boost = boost } }
    override fun release() { me()?.let { it.touching = false; it.boost = false } }

    /** [a] is NaN when the guest lifted their finger. */
    fun remoteSteer(id: Int, a: Float, boost: Boolean) {
        engine.player(id)?.let {
            if (it.brain != null) return
            if (a.isNaN()) { it.touching = false; it.boost = false } else { it.target = a; it.touching = true; it.boost = boost }
        }
    }

    fun remoteLeft(id: Int) = synchronized(lock) {
        engine.player(id)?.let {
            if (it.alive) {
                it.brain = Bot(engine.rng.nextLong(), 0.6f)
                it.human = false
                engine.addFeed("${it.name} left — a bot took over", it.color)
                it.name = it.name.take(10) + " 🤖"
            } else {
                it.out = true
            }
        }
        Unit
    }

    companion object {
        fun buildEngine(myName: String, myChar: Int, host: LanHost, level: Level, bots: Int): Engine {
            val remotes = host.readyConns()
            val e = Engine(level)
            e.addPlayer(1, myName, petColor(myChar, emptyList()), myChar)
            for (c in remotes) e.addPlayer(c.id, c.name, petColor(c.char, e.players.map { it.color }), c.char)
            makeBots(e, bots, 20, remotes.size + 1, level.botSkill, (remotes.map { it.char } + myChar).toSet())
            e.trackDirty = true
            e.start()
            e.startDelay = Rules.COUNTDOWN
            return e
        }
    }
}

/** Guest in a Wi-Fi pet party: renders the host's state, sends input. */
class ClientSession(override val engine: Engine, private val client: LanClient) : GameSession() {
    override val myId get() = client.myId
    override val lock: Any get() = client.lock
    private var lastSent = Float.NaN
    private var sendT = 0f

    // Entity interpolation: keep a short history of snapshot positions and render 100 ms
    // in the past, blending between the two snapshots around that moment (no extrapolation snaps).
    private class Track { val t = LongArray(8); val x = FloatArray(8); val y = FloatArray(8); var n = 0; var head = 0 }
    private val tracks = HashMap<Int, Track>()
    private var seenSnap = 0L

    override fun update(dt: Float) {
        synchronized(lock) {
            if (engine.startDelay > 0f) engine.startDelay = kotlin.math.max(0f, engine.startDelay - dt)
            val snap = client.lastSnap
            if (snap != seenSnap) {
                seenSnap = snap
                for (p in engine.players) {
                    val tr = tracks.getOrPut(p.id) { Track() }
                    tr.head = (tr.head + 1) % 8
                    tr.t[tr.head] = snap; tr.x[tr.head] = p.x; tr.y[tr.head] = p.y
                    if (tr.n < 8) tr.n++
                }
            }
            for (b in engine.blasts) b.age += dt
            for (f in engine.fx) f.age += dt
        }
        sendT -= dt
        val tgt = pendingTarget
        val b = pendingBoost
        if (released) {
            released = false
            client.sendAngle(Float.NaN, false)
            lastSent = Float.NaN
        } else if (!tgt.isNaN() && sendT <= 0f && (lastSent.isNaN() || abs(wrapAngle(tgt - lastSent)) > 0.03f || b != lastBoost)) {
            client.sendAngle(tgt, b)
            lastSent = tgt
            lastBoost = b
            sendT = 1f / 30f
        }
    }

    @Volatile private var pendingTarget = Float.NaN
    @Volatile private var pendingBoost = false
    @Volatile private var released = false
    private var lastBoost = false
    override fun steer(angle: Float, boost: Boolean) { pendingTarget = angle; pendingBoost = boost }

    /** Sets [p]'s render position to where it was [DELAY] ago, between the buffered snapshots. */
    fun interpolate(p: Player, now: Long) {
        val tr = tracks[p.id]
        if (tr == null || tr.n == 0) { p.rx = p.x; p.ry = p.y; return }
        val rt = now - DELAY
        var newer = tr.head
        for (k in 1 until tr.n) {
            val older = (tr.head - k + 8) % 8
            if (tr.t[older] <= rt) {
                val span = (tr.t[newer] - tr.t[older]).coerceAtLeast(1L)
                val f = ((rt - tr.t[older]).toFloat() / span).coerceIn(0f, 1f)
                val jump = kotlin.math.abs(tr.x[newer] - tr.x[older]) + kotlin.math.abs(tr.y[newer] - tr.y[older]) > 3f // respawn: no smear
                p.rx = if (jump) tr.x[newer] else tr.x[older] + (tr.x[newer] - tr.x[older]) * f
                p.ry = if (jump) tr.y[newer] else tr.y[older] + (tr.y[newer] - tr.y[older]) * f
                return
            }
            newer = older
        }
        val oldest = (tr.head - tr.n + 1 + 8) % 8 // all snapshots are newer than rt: hold the oldest
        p.rx = tr.x[oldest]; p.ry = tr.y[oldest]
    }

    private companion object { const val DELAY = 100_000_000L } // 100 ms
    override fun release() { pendingTarget = Float.NaN; released = true }
}
