package com.turfraiders.game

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
import kotlin.random.Random

object FxType {
    const val CAPTURE = 1
    const val KO = 2
    const val BUMP = 3   // gentle nose-to-nose bounce on easy areas
    const val SURROUND = 4 // who = the surrounded pet, value = the one who looped around them
    const val BALL = 5     // who = the pet that popped a beach ball, value = cells claimed
    const val PICKUP = 6   // who = the pet that grabbed a power-up, value = Pickups type
    const val GOLD_NEW = 7 // who = the rival that just turned golden
    const val GOLD = 8     // who = the pet that caught the golden pet, value = cells of bonus land
}

/** Grab-and-go power-ups lying in open land. */
object Pickups {
    const val BEACH = 0  // pops: claims the circle around it
    const val BONE = 1   // zoomies: a burst of speed
    const val BUBBLE = 2 // bubble bath: nobody can catch you for a while
    const val YARN = 3   // rolls away, unspooling your trail
    val title = arrayOf("🏖 Beach Ball!", "🦴 Bone Zoomies!", "🛁 Bubble Bath!", "🧶 Yarn Ball!")
    val hint = arrayOf("The circle around it is yours", "Super speed for 4 s", "Nobody can catch you for 5 s", "It rolls away, claiming land as it goes")
    val icon = arrayOf("🏖", "🦴", "🛁", "🧶")
}

object Rules {
    const val RES = 4                 // grid cells per world unit
    const val MATCH_TIME = 150f
    const val SPEED = 4.2f            // units per second (slow and smooth)
    const val TURN_RATE_HUMAN = 10.5f // rad/s: ~0.4u turning radius at SPEED, a U-turn in ~0.33 s
    const val TURN_RATE = 8.4f        // bots turn at 80% of a human's rate
    const val TURN_EASE = 0.03f       // seconds: a light ease on turn speed (no stiffness)
    const val GLIDE_HUMAN = 2.2f      // pressed against an edge you glide along it this much faster
    const val GLIDE_BOT = 1.6f        // bots glide too, but slower, so the edge is yours
    const val GLIDE_RAMP = 0.3f       // seconds to ease back off after leaving the edge
    const val GLIDE_TAU = 0.25f       // time constant of the glide speed-up
    const val REVERSE_ANGLE = 2.618f  // ~150°: a steering input this far behind you flips you around instantly
    const val REWIND_EXIT = 0.61f     // ~35°: steer this far off the trail and you leave the rewind
    const val RESPAWN = 3f
    const val SPAWN_PROTECT = 1.5f
    const val SPAWN_PROTECT_EASY = 3.0f // human spawns on the first two areas
    const val COUNTDOWN = 1.8f        // 3-2-1 before every match (3 x 600ms)
    const val HUMAN_SPAWN_GAP = 9f    // keep bots this far from a human's spawn
    const val YARD_GAP = 7.8f         // new yards start at least three yard-radii (3 x SPAWN_R) apart
    const val RESPAWN_SHIELD = 2f     // invulnerable for this long after a respawn
    const val HUNT_GRACE = 3f         // bots leave a fresh human alone this long
    const val BOOST = 1.1f            // full-deflection joystick speed
    const val SPAWN_R = 2.6f
    const val BALL_R = 3.2f           // a popped beach ball claims this circle (units)
    const val BALL_TOUCH = 1.05f      // touching distance (matches the bigger icons)
    const val BALL_EVERY = 9f         // seconds between new balls
    const val BALL_MAX = 3            // at most this many power-ups on the map
    const val ZOOM_TIME = 4f          // bone zoomies
    const val ZOOM = 1.5f
    const val BUBBLE_TIME = 5f        // bubble bath
    const val YARN_SPEED = 7f         // a rolling yarn ball (units/s)
    const val YARN_TIME = 2.4f
    const val GOLD_FIRST = 15f        // seconds before the first golden pet
    const val GOLD_AGAIN = 25f        // and between golden pets
    const val TRAIL_R = 0.4f
    const val HEAD_R = 0.5f
    const val MAX_PLAYER_ID = 127
}

/** Each pet's signature colour (roster order): its land, trail and scarf use it. */
val PET_COLORS = intArrayOf(
    0xFFB59CFF.toInt(), // bunny: lavender
    0xFF5BC0EB.toInt(), // kitty: sky blue
    0xFFC68B59.toInt(), // puppy: biscuit brown
    0xFFFF7A3D.toInt(), // fox: fox orange
    0xFF5C6B7A.toInt(), // panda: slate
    0xFFFF8FB1.toInt(), // piggy: pink
    0xFFFFC93C.toInt(), // chick: yellow
    0xFF5CB85C.toInt(), // frog: green
)

/** A pet's colour, or the first free palette colour if another player already wears it. */
fun petColor(char: Int, taken: Collection<Int>): Int {
    val c = PET_COLORS[char.coerceIn(0, PET_COLORS.size - 1)]
    if (c !in taken) return c
    return PALETTE.firstOrNull { it !in taken } ?: c
}

val PALETTE = intArrayOf(
    0xFFFF4D6D.toInt(), 0xFF7B61FF.toInt(), 0xFF2EC4B6.toInt(), 0xFFFFA62B.toInt(),
    0xFFFF85C0.toInt(), 0xFF4CC9F0.toInt(), 0xFFB5179E.toInt(), 0xFF80B918.toInt(),
    0xFFF9C74F.toInt(), 0xFF9D4EDD.toInt(), 0xFFFF6B6B.toInt(), 0xFF06D6A0.toInt(),
)

val BOT_NAMES = listOf(
    "Biscuit", "Mochi", "Pepper", "Luna", "Max", "Coco", "Bella",
    "Nugget", "Ziggy", "Pickles", "Waffles", "Peanut", "Buddy", "Oreo",
)

object Characters {
    // a small roster, each drawn as its own 3D figure (see Pets.kt; same order as Species.all)
    val emoji = listOf("🐰", "🐱", "🐶", "🦊", "🐼", "🐷", "🐥", "🐸")
    val names = listOf("Bunny", "Kitty", "Puppy", "Foxy", "Panda", "Piggy", "Chick", "Froggy")

    /** Old 14-character roster index -> nearest pet in the new roster. */
    private val legacy = intArrayOf(0, 1, 2, 3, 4, 7, 6, 5, 4, 0, 2, 0, 1, 6)
    fun migrate(old: Int) = legacy.getOrElse(old) { 0 }
    fun emoji(i: Int) = emoji[Math.floorMod(i, emoji.size)]
}

class IntList(cap: Int = 16) {
    var data = IntArray(cap)
    var size = 0
        private set

    fun add(v: Int) {
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = v
    }

    operator fun get(i: Int) = data[i]
    fun clear() { size = 0 }
    fun truncate(n: Int) { if (n < size) size = max(0, n) }
    fun isEmpty() = size == 0
}

class Player(val id: Int, var name: String, var color: Int, var char: Int) {
    var x = 0f
    var y = 0f
    var angle = 0f
    @Volatile var target = Float.NaN
    var human = false
    var alive = false
    var out = false
    var respawn = 0f
    var protect = 0f
    var zoom = 0f       // bone zoomies time left
    var bubble = 0f     // bubble bath time left
    var golden = false  // the golden pet: catch it for bonus land
    var kills = 0
    var deaths = 0
    var cells = 0
    var best = 0
    var lastKiller = ""
    var trailing = false
    var sliding = false
    var lives = 1                     // remaining lives incl. the current one (humans)
    var captures = 0
    /** Humans stand still after the countdown until they first steer. */
    var started = false
    /** A finger is on the controls; a human pet only moves while this is true. */
    @Volatile var touching = false
    /** Full joystick deflection: a small speed boost. */
    @Volatile var boost = false
    /** Bots won't hunt this player's trail while this counts down. */
    var huntGrace = 0f
    /** Current turning speed (rad/s), eased toward what the target asks for. */
    var turnVel = 0f
    /** Edge glide: speed multiplier, which way along the wall, time since last wall contact. */
    var glide = 1f
    var glideVx = 0f   // last free-move direction (fallback wall slide)
    var glideVy = 0f
    /** Riding an edge rail: loop index (-1 = not), arclength, direction along it, reversal timer. */
    var railLoop = -1
    var railS = 0f
    var railDir = 1f
    var railRevT = 0f
    var railOffX = 0f  // small offset blended away after attaching, so the snap never pops
    var railOffY = 0f
    /** Rewinding back along your own fresh trail (it shrinks behind you as you go). */
    @Volatile var reversing = false
    /** The trail's path since leaving the yard (head positions ~0.1u apart) and how many trail
     *  cells had been laid by each point, so rewinding can un-stamp exactly what came after. */
    var pathX = FloatArray(256)
    var pathY = FloatArray(256)
    var pathC = IntArray(256)
    var pathN = 0
    var exitX = 0f     // last spot inside the yard, where a full rewind returns to
    var exitY = 0f
    val trailCells = IntList(256)
    @Volatile var brain: Bot? = null

    // render-side smoothed position
    var rx = 0f
    var ry = 0f
    var renderInit = false
}

class Blast(val x: Float, val y: Float, var age: Float, val radius: Float)
class Feed(val text: String, val color: Int, var age: Float, val victim: Int = 0)
/** A power-up bobbing in unclaimed land (see [Pickups]); touch it to use it. */
class Ball(val x: Float, val y: Float, var age: Float = 0f, val type: Int = Pickups.BEACH)

/** A yarn ball rolling away from whoever touched it, claiming a strip of land for them (no trail, so it's safe). */
class Yarn(val owner: Int, var x: Float, var y: Float, var angle: Float) {
    var t = 0f
    var rolling = true
    var n = 0
    var pts = FloatArray(64)
    fun add(px: Float, py: Float) {
        if (n + 2 > pts.size) pts = pts.copyOf(pts.size * 2)
        pts[n++] = px; pts[n++] = py
    }
}

class Fx(val seq: Int, val type: Int, val x: Float, val y: Float, val who: Int, val value: Int, var age: Float)

fun wrapAngle(a: Float): Float {
    var r = a
    while (r > PI) r -= (2 * PI).toFloat()
    while (r < -PI) r += (2 * PI).toFloat()
    return r
}

/** Name forms so a player called "You" reads naturally ("Max caught you"). */
val Player.isYou get() = name == "You"
fun Player.obj() = if (isYou) "you" else name
fun Player.poss() = if (isYou) "your" else "${name}'s"
fun Player.their() = if (isYou) "your" else "their"

private val NX = intArrayOf(0, 1, -1, 0, 0)
private val NY = intArrayOf(0, 0, 0, 1, -1)

class Engine(val level: Level, seed: Long = System.nanoTime()) {
    val rng = Random(seed)
    val res = Rules.RES
    val gw = level.size * res
    val gh = gw
    val worldSize = level.size.toFloat()
    val mask = level.buildMask(gw)
    val landCells = mask.count { it }
    val owner = ByteArray(gw * gh)
    val trail = ByteArray(gw * gh)
    val ownerVersion = IntArray(Rules.MAX_PLAYER_ID + 1)
    val players = ArrayList<Player>()
    val counts = IntArray(Rules.MAX_PLAYER_ID + 1)
    var timeLeft = Rules.MATCH_TIME
    var over = false
    var winnerId = 0
    /** Solo Pet World: you complete an area by owning the whole map; there's no clock. */
    var fullCapture = false
    /** Party rounds run against [timeLeft]; solo rounds just count [time] up. */
    var timed = true
    var time = 0f
    /** Countdown before the match; everything is frozen while it runs. */
    var startDelay = 0f
    /** Tutorial: bots stand still and the clock is paused. */
    @Volatile var freezeBots = false
    /** Solo: the whole world waits until the human first steers. */
    var waitForStart = false
    /** Easy areas: a human bumping noses with a bot bounces off instead of being caught. */
    var gentleBumps = false

    val blasts = ArrayList<Blast>()
    val feed = ArrayList<Feed>()
    val fx = ArrayList<Fx>()
    val balls = ArrayList<Ball>()
    val yarns = ArrayList<Yarn>()
    private var ballT = 4f
    private var goldT = Rules.GOLD_FIRST
    var fxSeq = 0

    var trackDirty = false
    private val dirtyMark = BooleanArray(gw * gh)
    val dirty = IntList(512)

    private val stamp = IntArray(gw * gh)
    private val headWas = IntArray(Rules.MAX_PLAYER_ID + 1)
    /** Edge glide rails (built on first use; party guests never need them). */
    val rails by lazy { Rails(this) }
    private var gen = 0
    private val queue = IntArray(gw * gh)

    fun player(id: Int): Player? {
        for (p in players) if (p.id == id) return p
        return null
    }

    fun cellAt(x: Float, y: Float): Int {
        if (x < 0f || y < 0f) return -1
        val gx = (x * res).toInt()
        val gy = (y * res).toInt()
        if (gx >= gw || gy >= gh) return -1
        return gy * gw + gx
    }

    fun insideMap(x: Float, y: Float): Boolean {
        val c = cellAt(x, y)
        return c >= 0 && mask[c]
    }

    fun addPlayer(id: Int, name: String, color: Int, char: Int, brain: Bot? = null): Player {
        require(id in 1..Rules.MAX_PLAYER_ID)
        val p = Player(id, name, color, char)
        p.brain = brain
        p.human = brain == null
        players.add(p)
        return p
    }

    private fun mark(i: Int) {
        if (trackDirty && !dirtyMark[i]) {
            dirtyMark[i] = true
            dirty.add(i)
        }
    }

    fun clearDirty() {
        for (k in 0 until dirty.size) dirtyMark[dirty[k]] = false
        dirty.clear()
    }

    fun setOwner(i: Int, id: Int) {
        val o = owner[i].toInt()
        if (o == id) return
        if (o != 0) { counts[o]--; ownerVersion[o]++ }
        if (id != 0) { counts[id]++; ownerVersion[id]++ }
        owner[i] = id.toByte()
        mark(i)
    }

    fun setTrail(i: Int, id: Int) {
        if (trail[i].toInt() == id) return
        trail[i] = id.toByte()
        mark(i)
    }

    fun addFx(type: Int, x: Float, y: Float, who: Int, value: Int = 0) {
        fx.add(Fx(++fxSeq, type, x, y, who, value, 0f))
        while (fx.size > 40) fx.removeAt(0)
    }

    fun addFeed(text: String, color: Int, victim: Int = 0) {
        feed.add(Feed(text, color, 0f, victim))
        while (feed.size > 4) feed.removeAt(0)
    }

    fun start() {
        for (p in players) spawn(p)
        botCap = players.count { it.brain != null } + 2
        updateStats()
    }

    // ------------------------------------------------------------------ area spawner

    /** At most this many bots alive at once (the area's rivals + 2). */
    var botCap = 0
    private var spawnerT = 2f
    private var spawnCooldown = 0f
    private val spot = FloatArray(2)

    /** Smallest unclaimed patch worth spawning a rival in: 3 yards, or 6% of the land. */
    val spawnArea: Int get() = max((3 * PI * Rules.SPAWN_R * Rules.SPAWN_R * res * res).toInt(), (landCells * 0.06f).toInt())

    /**
     * Every ~2 s: if a big enough patch of unclaimed land exists, a rival (a caught one waiting,
     * or a new one up to [botCap]) moves in at its most interior point. With no such patch
     * (or once you own 85%), nobody spawns and waiting rivals go home for good.
     */
    private fun runSpawner(dt: Float) {
        spawnCooldown -= dt
        spawnerT -= dt
        if (spawnerT > 0f) return
        spawnerT = 2f
        var waiting: Player? = null
        var bots = 0
        var alive = 0
        for (q in players) if (q.brain != null) {
            bots++
            if (q.alive) alive++ else if (!q.out && q.respawn <= 0f && waiting == null) waiting = q
        }
        if (bots == 0) return // a match without rivals stays that way
        val done = players.any { it.human && percent(it) >= 85f }
        if (done || !findSpawnSpot(spot)) { retireWaiting(); return }
        if (alive >= botCap || spawnCooldown > 0f) return
        if (players.any { it.human && it.huntGrace > 0f }) return // never during your grace period
        val p = waiting ?: newBot() ?: return
        spawn(p, spot)
        spawnCooldown = 5f
    }

    private fun retireWaiting() {
        for (q in players) if (q.brain != null && !q.alive && !q.out && q.respawn <= 0f) retire(q)
    }

    private fun newBot(): Player? {
        val id = max(20, (players.maxOfOrNull { it.id } ?: 0) + 1)
        if (id > Rules.MAX_PLAYER_ID) return null
        val used = players.map { it.name }.toSet()
        val name = BOT_NAMES.firstOrNull { it !in used } ?: "Pup $id"
        // a new rival: a pet nobody is using yet if possible, in that pet's colour
        val free = Characters.emoji.indices.filter { k -> players.none { it.char == k } }
        val ch = if (free.isNotEmpty()) free[rng.nextInt(free.size)] else rng.nextInt(Characters.emoji.size)
        return addPlayer(id, name, petColor(ch, players.map { it.color }), ch,
            Bot(rng.nextLong(), (level.botSkill + (rng.nextFloat() - 0.5f) * 0.3f).coerceIn(0.1f, 1f)))
    }

    /**
     * Finds the most interior point of the largest unclaimed patch (land with no owner and no
     * trail) that's at least [spawnArea] big and far enough from everyone. Uses a 2x2-cell grid.
     */
    internal fun findSpawnSpot(out: FloatArray): Boolean {
        val bw = gw / 2
        val bh = gh / 2
        val n = bw * bh
        val white = BooleanArray(n)
        for (by in 0 until bh) for (bx in 0 until bw) {
            var ok = true
            for (dy in 0..1) for (dx in 0..1) {
                val i = (by * 2 + dy) * gw + bx * 2 + dx
                if (!mask[i] || owner[i].toInt() != 0 || trail[i].toInt() != 0) ok = false
            }
            white[by * bw + bx] = ok
        }
        // depth: distance (in blocks) to the nearest non-white block
        val depth = IntArray(n) { -1 }
        val q = IntArray(n)
        var head = 0
        var tail = 0
        for (i in 0 until n) if (!white[i]) { depth[i] = 0; q[tail++] = i }
        while (head < tail) {
            val c = q[head++]
            val cx = c % bw
            fun go(j: Int) { if (depth[j] < 0) { depth[j] = depth[c] + 1; q[tail++] = j } }
            if (cx > 0) go(c - 1)
            if (cx < bw - 1) go(c + 1)
            if (c >= bw) go(c - bw)
            if (c < n - bw) go(c + bw)
        }
        // label patches and measure them
        val label = IntArray(n) { -1 }
        var bestArea = 0
        var found = false
        var bestDepth = -1
        for (s0 in 0 until n) {
            if (!white[s0] || label[s0] >= 0) continue
            head = 0; tail = 0
            q[tail++] = s0; label[s0] = s0
            var cand = -1
            var candD = -1
            while (head < tail) {
                val c = q[head++]
                val cx = c % bw
                // the deepest block that keeps clear of everyone becomes the candidate
                if (depth[c] > candD) {
                    val x = (c % bw * 2 + 1f) / res
                    val y = (c / bw * 2 + 1f) / res
                    if (depth[c] * 2 >= ((Rules.SPAWN_R + 1f) * res).toInt() && clearOfPlayers(x, y)) { cand = c; candD = depth[c] }
                }
                fun go(j: Int) { if (white[j] && label[j] < 0) { label[j] = s0; q[tail++] = j } }
                if (cx > 0) go(c - 1)
                if (cx < bw - 1) go(c + 1)
                if (c >= bw) go(c - bw)
                if (c < n - bw) go(c + bw)
            }
            val area = tail * 4
            if (area < spawnArea || cand < 0) continue
            if (area > bestArea || (area == bestArea && candD > bestDepth)) {
                bestArea = area; bestDepth = candD; found = true
                out[0] = (cand % bw * 2 + 1f) / res
                out[1] = (cand / bw * 2 + 1f) / res
            }
        }
        return found
    }

    private fun clearOfPlayers(x: Float, y: Float): Boolean {
        for (p in players) {
            if (!p.alive) continue
            val d = hypot(p.x - x, p.y - y)
            if (p.human && d < 10f) return false
            if (d < Rules.YARD_GAP) return false
        }
        return !trailNear(x, y, Rules.SPAWN_R + 2f)
    }

    fun percent(p: Player) = p.cells * 100f / max(1, landCells)

    fun ranking(): List<Player> =
        players.sortedWith(compareByDescending<Player> { it.cells }.thenByDescending { it.kills })

    // ------------------------------------------------------------------ tick

    fun update(dt: Float) {
        ageEffects(dt)
        if (over) return
        if (startDelay > 0f) { startDelay = max(0f, startDelay - dt); return }
        for (p in players) if (p.brain == null && !p.started && !p.target.isNaN()) {
            p.started = true
            p.huntGrace = Rules.HUNT_GRACE
        }
        val frozen = freezeBots || (waitForStart && players.any { it.brain == null && it.alive && !it.started })
        if (!frozen) {
            time += dt
            if (timed) timeLeft -= dt
            if (timed && timeLeft <= 0f) {
                timeLeft = 0f
                finish()
                return
            }
        }
        for (p in players) {
            if (frozen && p.brain != null) continue
            if (!p.alive) {
                if (!p.out) {
                    p.respawn -= dt
                    // humans come back by themselves; caught bots return only through the area spawner
                    if (p.respawn <= 0f && p.brain == null) spawn(p)
                }
                continue
            }
            if (p.brain == null && !p.started) continue // waits (protected) for the first touch
            if (p.protect > 0f) p.protect = max(0f, p.protect - dt)
            if (p.zoom > 0f) p.zoom = max(0f, p.zoom - dt)
            if (p.bubble > 0f) p.bubble = max(0f, p.bubble - dt)
            if (p.huntGrace > 0f) p.huntGrace = max(0f, p.huntGrace - dt)
            p.brain?.think(this, p, dt)
            if (p.brain == null && !p.touching) continue // you move only while you're holding the controls
            // Steering (almost) straight back: flip around in place. Outside your yard that means
            // rewinding along your own trail, which shrinks behind you.
            if (!p.reversing && !p.target.isNaN() && (p.brain != null || p.touching) &&
                abs(wrapAngle(p.target - p.angle)) > Rules.REVERSE_ANGLE) {
                if (p.trailing && p.pathN >= 2) { p.reversing = true; p.railLoop = -1 }
                else { p.angle = p.target; p.turnVel = 0f }
            }
            if (p.reversing) {
                val sp = Rules.SPEED * dt * (if (p.brain != null) level.botSpeed else 1f)
                rewind(p, sp)
                continue
            }
            val tgt = p.target
            if (!tgt.isNaN()) {
                val diff = wrapAngle(tgt - p.angle)
                val rate = if (p.brain == null) Rules.TURN_RATE_HUMAN else Rules.TURN_RATE
                // ask for enough turn speed to land on the target, ease into it briefly, never overshoot
                val want = (diff / max(dt, Rules.TURN_EASE)).coerceIn(-rate, rate)
                p.turnVel += (want - p.turnVel) * min(1f, dt / Rules.TURN_EASE)
                val turn = p.turnVel * dt
                p.angle = wrapAngle(p.angle + if (abs(turn) > abs(diff)) diff else turn)
            }
            // edge glide: speed eases up toward the max while riding a rail, eases off after leaving it
            val maxGlide = if (p.brain == null) Rules.GLIDE_HUMAN else Rules.GLIDE_BOT
            p.glide = if (p.railLoop >= 0) p.glide + (maxGlide - p.glide) * (1f - exp(-dt / Rules.GLIDE_TAU))
                else max(1f, p.glide - (maxGlide - 1f) / Rules.GLIDE_RAMP * dt)
            val dist = Rules.SPEED * dt * p.glide * (if (p.zoom > 0f) Rules.ZOOM else 1f) * when {
                p.brain != null -> level.botSpeed
                p.boost -> Rules.BOOST
                else -> 1f
            }
            if (p.railLoop >= 0 && rideRail(p, dist, dt)) continue
            val n = max(1, ceil(dist / 0.1f).toInt())
            val sub = dist / n
            for (k in 0 until n) {
                if (!p.alive) break
                moveStep(p, sub)
                visit(p)
                if (p.railLoop >= 0) break // just attached to an edge rail
            }
        }
        headOn()
        updateStats()
        if (!frozen) runSpawner(dt)
        if (!frozen) runBalls(dt)
        if (!frozen) rollYarns(dt)
        if (!frozen && fullCapture && level.golden) runGolden(dt)

        // Every rival gone for good (solo): the whole map is yours.
        if (fullCapture && !over && players.any { it.brain != null } && players.none { it.brain != null && !it.out }) {
            players.firstOrNull { it.human && it.alive }?.let { me -> sweepRest(me); winnerId = me.id; over = true }
        }
        // Owning (nearly) the whole map completes it: solo only you can, in a party anyone can.
        for (p in players) {
            if (over || !p.alive || (fullCapture && !p.human)) continue
            if (p.cells >= landCells * COMPLETE) { sweepRest(p); winnerId = p.id; over = true }
        }
        if (players.any { it.human } && players.none { it.human && !it.out }) over = true
    }

    /** Claims the last slivers for [p] with one big capture wipe, so it visibly reaches 100%. */
    private fun sweepRest(p: Player) {
        var sx = 0f
        var sy = 0f
        var n = 0
        val before = counts[p.id]
        for (i in 0 until gw * gh) {
            if (!mask[i] || owner[i].toInt() == p.id) continue
            sx += i % gw; sy += i / gw; n++
            val t = trail[i].toInt()
            if (t != 0) setTrail(i, 0)
            setOwner(i, p.id)
        }
        for (k in 0 until p.trailCells.size) { val i = p.trailCells[k]; if (trail[i].toInt() == p.id) setTrail(i, 0) }
        p.trailCells.clear()
        checkWipes(p)
        updateStats()
        if (n > 0) addFx(FxType.CAPTURE, sx / n / res, sy / n / res, p.id, counts[p.id] - before)
    }

    private fun finish() {
        over = true
        if (winnerId == 0) winnerId = ranking().firstOrNull()?.id ?: 0
    }

    private fun updateStats() {
        for (p in players) {
            p.cells = counts[p.id]
            if (p.cells > p.best) p.best = p.cells
        }
    }

    /**
     * Moves [p] [dist] back along its own trail path, un-stamping the trail it passes over.
     * Leaves the rewind when the steering turns away from the trail, or once back in the yard.
     */
    private fun rewind(p: Player, dist: Float) {
        var left = dist
        var dirA = p.angle
        while (left > 1e-5f && p.pathN > 0) {
            val k = p.pathN - 1
            val tx = p.pathX[k]
            val ty = p.pathY[k]
            val d = hypot(tx - p.x, ty - p.y)
            if (d > 1e-4f) dirA = atan2(ty - p.y, tx - p.x)
            if (d <= left) {
                p.x = tx; p.y = ty
                left -= d
                // everything laid after this point is gone
                unstampFrom(p, p.pathC[k])
                p.pathN--
            } else {
                p.x += (tx - p.x) / d * left
                p.y += (ty - p.y) / d * left
                left = 0f
            }
        }
        p.angle = dirA
        p.sliding = false
        if (p.pathN == 0) {
            // fully rewound: step back into the yard; nothing was captured
            unstampFrom(p, 0)
            p.x = p.exitX; p.y = p.exitY
            p.trailing = false
            p.reversing = false
            return
        }
        val w = wanted(p)
        if (abs(wrapAngle(w - dirA)) > Rules.REWIND_EXIT) p.reversing = false // steer off the line: free again
    }

    /** Removes [p]'s trail cells from index [from] onwards. */
    private fun unstampFrom(p: Player, from: Int) {
        for (k in from until p.trailCells.size) {
            val i = p.trailCells[k]
            if (trail[i].toInt() == p.id) setTrail(i, 0)
        }
        p.trailCells.truncate(from)
    }

    /** The way [p] is asking to go: the finger for humans, otherwise its target or heading. */
    private fun wanted(p: Player): Float =
        if (!p.target.isNaN() && (p.brain != null || p.touching)) p.target else p.angle

    private val railPt = FloatArray(4)
    private val railS0 = FloatArray(1)

    /** Hops onto the nearest edge rail; the side is picked from where the input points along it. */
    private fun attachRail(p: Player): Boolean {
        if (rails.loops.isEmpty()) return false
        val li = rails.nearest(p.x, p.y, 1.2f, railS0)
        if (li < 0) return false
        rails.at(li, railS0[0], railPt)
        val w = wanted(p)
        val tang = cos(w) * railPt[2] + sin(w) * railPt[3]
        p.railDir = when {
            abs(tang) > 0.15f -> if (tang > 0f) 1f else -1f
            cos(p.angle) * railPt[2] + sin(p.angle) * railPt[3] < 0f -> -1f
            else -> 1f
        }
        p.railLoop = li
        p.railS = railS0[0]
        p.railRevT = 0f
        p.railOffX = p.x - railPt[0]
        p.railOffY = p.y - railPt[1]
        p.sliding = true
        return true
    }

    /**
     * Advances [p] along its rail by [dist]. Returns false when the input steers inward
     * (more than ~25° off the wall): then the pet leaves tangentially and moves freely.
     */
    private fun rideRail(p: Player, dist: Float, dt: Float): Boolean {
        rails.at(p.railLoop, p.railS, railPt)
        val tx = railPt[2]
        val ty = railPt[3]
        // inward normal: the side of the rail that's deeper inside the land
        var nx = -ty
        var ny = tx
        if (!insideMap(railPt[0] + nx * 0.6f, railPt[1] + ny * 0.6f) && insideMap(railPt[0] - nx * 0.6f, railPt[1] - ny * 0.6f)) { nx = -nx; ny = -ny }
        val w = wanted(p)
        val ix = cos(w)
        val iy = sin(w)
        if (ix * nx + iy * ny > 0.42f) { // steering inward: leave along the tangent, keep the speed
            p.railLoop = -1
            p.angle = atan2(ty * p.railDir, tx * p.railDir)
            p.sliding = false
            return false
        }
        // direction flips only when the input clearly points the other way for 80 ms
        if ((ix * tx + iy * ty) * p.railDir < -0.35f) {
            p.railRevT += dt
            if (p.railRevT >= 0.08f) { p.railDir = -p.railDir; p.railRevT = 0f }
        } else p.railRevT = 0f
        val n = max(1, ceil(dist / 0.1f).toInt())
        val sub = dist / n
        val fade = exp(-dt / 0.08f)
        p.railOffX *= fade; p.railOffY *= fade
        for (k in 0 until n) {
            if (!p.alive) break
            p.railS += p.railDir * sub
            rails.at(p.railLoop, p.railS, railPt)
            p.x = railPt[0] + p.railOffX
            p.y = railPt[1] + p.railOffY
            visit(p)
        }
        p.angle = atan2(railPt[3] * p.railDir, railPt[2] * p.railDir)
        p.sliding = true
        return true
    }

    private fun moveStep(p: Player, d: Float) {
        val vx = cos(p.angle) * d
        val vy = sin(p.angle) * d
        val nx = p.x + vx
        val ny = p.y + vy
        if (insideMap(nx, ny)) {
            p.x = nx; p.y = ny; p.sliding = false
            p.glideVx = vx / d; p.glideVy = vy / d // on reaching a wall, keep going the way we were travelling
            return
        }
        if (attachRail(p)) return
        // Fallback (no rail nearby): of 24 directions, take the open one that best matches what the
        // player is asking for, favouring the way we were already gliding so corners never
        // ping-pong and pushing straight in never stalls.
        p.sliding = true
        val want = wanted(p)
        val ix = cos(want)
        val iy = sin(want)
        var bx = 0f
        var by = 0f
        var best = -9f
        for (k in 0 until 24) {
            val a = k * (PI / 12).toFloat()
            val dx = cos(a)
            val dy = sin(a)
            if (!insideMap(p.x + dx * d, p.y + dy * d)) continue
            val score = dx * ix + dy * iy + 0.6f * (dx * p.glideVx + dy * p.glideVy)
            if (score > best) { best = score; bx = dx; by = dy }
        }
        if (best > -9f) {
            p.x += bx * d; p.y += by * d
            p.glideVx = bx; p.glideVy = by
        }
    }

    private fun visit(p: Player) {
        val c = cellAt(p.x, p.y)
        if (c < 0) return
        // Touching any part of a rival's line (head plus a small margin) knocks them out.
        val hgx = (p.x * res).toInt()
        val hgy = (p.y * res).toInt()
        for (k in 0 until 5) {
            val x = hgx + NX[k]
            val y = hgy + NY[k]
            if (x < 0 || y < 0 || x >= gw || y >= gh) continue
            val t = trail[y * gw + x].toInt()
            if (t != 0 && t != p.id) {
                val q = player(t)
                // on easy areas, touching the trail right behind a human's nose is a bump, not a catch
                val noseBump = gentleBumps && q != null && q.brain == null && p.brain != null &&
                    hypot(p.x - q.x, p.y - q.y) <= Rules.HEAD_R * 1.5f
                if (q != null && q.alive && q.protect <= 0f && !noseBump) {
                    ko(q, p, "${p.name} caught ${q.obj()} 🐾", inherit = true)
                }
            }
        }
        popBalls(p)
        if (owner[c].toInt() == p.id) {
            if (!p.trailCells.isEmpty()) capture(p)
            p.trailing = false
            p.pathN = 0
            p.exitX = p.x; p.exitY = p.y
        } else {
            p.trailing = true
            val gx = (p.x * res).toInt()
            val gy = (p.y * res).toInt()
            val rr = Rules.TRAIL_R * res
            val ri = ceil(rr).toInt()
            for (dy in -ri..ri) for (dx in -ri..ri) {
                if (dx * dx + dy * dy > rr * rr + 0.3f) continue
                val x = gx + dx
                val y = gy + dy
                if (x < 0 || y < 0 || x >= gw || y >= gh) continue
                val i = y * gw + x
                if (!mask[i] || owner[i].toInt() == p.id || trail[i].toInt() != 0) continue
                setTrail(i, p.id)
                p.trailCells.add(i)
            }
            // remember the path (and how much trail each point laid) so it can be rewound
            val n = p.pathN
            if (n == 0 || hypot(p.x - p.pathX[n - 1], p.y - p.pathY[n - 1]) >= 0.1f) {
                if (n == p.pathX.size) { p.pathX = p.pathX.copyOf(n * 2); p.pathY = p.pathY.copyOf(n * 2); p.pathC = p.pathC.copyOf(n * 2) }
                p.pathX[n] = p.x; p.pathY[n] = p.y; p.pathC[n] = p.trailCells.size
                p.pathN = n + 1
            }
        }
    }

    /** Closes [p]'s loop: the trail becomes land, everything enclosed is claimed, and any rival standing inside is caught. */
    internal fun capture(p: Player) {
        // a yarn strand that's now land disappears; one still rolling starts a fresh strand
        yarns.removeAll { it.owner == p.id && !it.rolling }
        for (y in yarns) if (y.owner == p.id) { y.n = 0; y.add(y.x, y.y) }
        val before = counts[p.id]
        // where everyone stands before the loop closes (to tell "newly enclosed" from "already mine")
        for (q in players) { val c = cellAt(q.x, q.y); headWas[q.id] = if (c >= 0) owner[c].toInt() else -1 }
        var sx = 0f
        var sy = 0f
        for (k in 0 until p.trailCells.size) {
            val i = p.trailCells[k]
            sx += i % gw
            sy += i / gw
            if (trail[i].toInt() == p.id) setTrail(i, 0)
            setOwner(i, p.id)
        }
        val n = max(1, p.trailCells.size)
        p.trailCells.clear()
        p.captures++

        // Flood from the grid border; whatever can't be reached is enclosed.
        gen++
        var head = 0
        var tail = 0
        val pid = p.id.toByte()
        fun seed(i: Int) {
            if (owner[i] != pid && stamp[i] != gen) { stamp[i] = gen; queue[tail++] = i }
        }
        for (x in 0 until gw) { seed(x); seed((gh - 1) * gw + x) }
        for (y in 0 until gh) { seed(y * gw); seed(y * gw + gw - 1) }
        while (head < tail) {
            val c = queue[head++]
            val cx = c % gw
            if (cx > 0) seed(c - 1)
            if (cx < gw - 1) seed(c + 1)
            if (c >= gw) seed(c - gw)
            if (c < gw * (gh - 1)) seed(c + gw)
        }
        for (i in 0 until gw * gh) {
            if (mask[i] && owner[i] != pid && stamp[i] != gen) setOwner(i, p.id)
        }
        val gained = counts[p.id] - before
        addFx(FxType.CAPTURE, sx / n / res, sy / n / res, p.id, gained)
        // Surrounded: a rival whose head is inside the newly enclosed area is caught, and ALL of
        // their land (and trail) becomes yours. Only the short post-respawn shield protects them.
        for (q in players) {
            if (q === p || !q.alive) continue
            if (q.deaths > 0 && q.protect > 0f) continue
            val c = cellAt(q.x, q.y)
            if (c < 0 || owner[c] != pid || headWas[q.id] == p.id) continue
            addFx(FxType.SURROUND, q.x, q.y, q.id, p.id)
            ko(q, p, "${p.name} surrounded ${q.obj()}", inherit = true, whole = true)
        }
        checkWipes(p)
    }

    private fun checkWipes(by: Player?) {
        for (q in players) {
            if (q.alive && q !== by && counts[q.id] == 0) {
                ko(q, by, if (by != null) "${by.name} took over all of ${q.poss()} yard 🐾" else "${q.name} lost all ${q.their()} yard")
            }
        }
    }

    private fun headOn() {
        val n = players.size
        for (a in 0 until n) {
            val p = players[a]
            if (!p.alive) continue
            for (b in a + 1 until n) {
                val q = players[b]
                if (!q.alive || !p.alive) continue
                if (hypot(p.x - q.x, p.y - q.y) > Rules.HEAD_R * 1.5f) continue
                if (p.protect > 0f || q.protect > 0f) continue
                val pc = cellAt(p.x, p.y)
                val qc = cellAt(q.x, q.y)
                val pIn = pc >= 0 && owner[pc].toInt() == p.id
                val qIn = qc >= 0 && owner[qc].toInt() == q.id
                val human = if (p.brain == null && q.brain != null) p else if (q.brain == null && p.brain != null) q else null
                if (gentleBumps && human != null) {
                    val humanIn = if (human === p) pIn else qIn
                    val botIn = if (human === p) qIn else pIn
                    if (!(humanIn && !botIn)) { bounce(p, q, human); continue }
                }
                when {
                    pIn && !qIn -> ko(q, p, "${p.name} out-sniffed ${q.obj()}")
                    qIn && !pIn -> ko(p, q, "${q.name} out-sniffed ${p.obj()}")
                    else -> {
                        ko(q, p, "${p.name} & ${q.obj()} bumped noses")
                        ko(p, q, "")
                    }
                }
            }
        }
    }

    /** Pushes two pets apart nose-to-nose and turns them away from each other. */
    private fun bounce(p: Player, q: Player, human: Player) {
        val a = atan2(q.y - p.y, q.x - p.x)
        val mx = (p.x + q.x) / 2
        val my = (p.y + q.y) / 2
        val d = Rules.HEAD_R * 0.9f
        if (insideMap(mx - cos(a) * d, my - sin(a) * d)) { p.x = mx - cos(a) * d; p.y = my - sin(a) * d }
        if (insideMap(mx + cos(a) * d, my + sin(a) * d)) { q.x = mx + cos(a) * d; q.y = my + sin(a) * d }
        p.angle = wrapAngle(a + PI.toFloat())
        q.angle = a
        for (x in arrayOf(p, q)) {
            x.protect = max(x.protect, 0.5f)
            if (x.brain == null) x.target = x.angle
        }
        addFx(FxType.BUMP, mx, my, human.id, if (human === p) q.id else p.id)
    }

    /** Knocks [p] out. With [inherit], the catcher takes over the yard [p] loses. */
    /** [whole]: the catcher takes ALL of [p]'s land (surrounded), even where lives would keep half. */
    fun ko(p: Player, killer: Player?, msg: String, inherit: Boolean = false, whole: Boolean = false) {
        if (!p.alive) return
        p.alive = false
        yarns.removeAll { it.owner == p.id }
        p.zoom = 0f
        p.bubble = 0f
        if (p.golden) {
            p.golden = false
            goldT = Rules.GOLD_AGAIN
            if (killer != null && killer !== p && killer.alive && killer.brain == null) goldenBonus(killer, p.x, p.y)
        }
        p.respawn = Rules.RESPAWN
        p.deaths++
        // Humans with lives to spare come back keeping half their land.
        val keepLand = p.human && p.lives > 1
        if (p.human) p.lives = max(0, p.lives - 1)
        p.out = p.human && !keepLand
        // caught through their trail: the catcher also gets the cells that trail covered
        val taker = if (inherit && killer != null && killer !== p && killer.alive) killer.id else 0
        val takerBefore = if (taker != 0) counts[taker] else 0
        for (k in 0 until p.trailCells.size) {
            val i = p.trailCells[k]
            if (trail[i].toInt() == p.id) setTrail(i, 0)
            if (taker != 0 && mask[i]) setOwner(i, taker)
        }
        p.trailCells.clear()
        p.trailing = false
        p.reversing = false
        p.pathN = 0
        val heir = if (inherit && killer != null && killer !== p && killer.alive) killer else null
        val heirBefore = takerBefore
        val gone = if (keepLand && !whole) keepNearestHalf(p, heir?.id ?: 0) else {
            val pid = p.id.toByte()
            var sx = 0f; var sy = 0f; var n = 0
            for (i in 0 until gw * gh) if (owner[i] == pid) {
                sx += i % gw; sy += i / gw; n++
                setOwner(i, heir?.id ?: 0)
            }
            if (n > 0) floatArrayOf(sx / n / res, sy / n / res) else null
        }
        if (heir != null && counts[heir.id] > heirBefore) {
            addFx(FxType.CAPTURE, gone?.get(0) ?: p.x, gone?.get(1) ?: p.y, heir.id, counts[heir.id] - heirBefore)
        }
        p.lastKiller = when {
            killer == null || killer === p -> "You lost all your yard"
            else -> "Caught by ${killer.name}"
        }
        if (killer != null && killer !== p) killer.kills++
        if (msg.isNotEmpty()) addFeed(msg, killer?.color ?: p.color, p.id)
        blasts.add(Blast(p.x, p.y, 0f, 1.4f))
        addFx(FxType.KO, p.x, p.y, p.id, killer?.id ?: 0)
    }

    /**
     * Keeps the half of [p]'s land that lies nearest to where they were knocked out;
     * the rest goes to [heir] (0 = nobody). Returns the centroid of what was given up.
     */
    private fun keepNearestHalf(p: Player, heir: Int): FloatArray? {
        val pid = p.id.toByte()
        val cells = IntList(1024)
        for (i in 0 until gw * gh) if (owner[i] == pid) cells.add(i)
        val n = cells.size
        if (n == 0) return null
        val d = FloatArray(n) { k ->
            val i = cells[k]
            val dx = (i % gw + 0.5f) / res - p.x
            val dy = (i / gw + 0.5f) / res - p.y
            dx * dx + dy * dy
        }
        val order = (0 until n).sortedBy { d[it] }
        var sx = 0f
        var sy = 0f
        for (k in (n + 1) / 2 until n) {
            val i = cells[order[k]]
            sx += i % gw; sy += i / gw
            setOwner(i, heir)
        }
        val m = n - (n + 1) / 2
        return if (m > 0) floatArrayOf(sx / m / res, sy / m / res) else null
    }

    /** The owned cell farthest from any non-owned cell, or -1 if [p] owns too little to stand on. */
    private fun deepestOwnCell(p: Player, minDepth: Int): Int {
        val pid = p.id.toByte()
        val dist = IntArray(gw * gh) { -1 }
        var head = 0
        var tail = 0
        for (i in 0 until gw * gh) if (owner[i] != pid) { dist[i] = 0; queue[tail++] = i }
        var best = -1
        var bestD = minDepth - 1
        while (head < tail) {
            val c = queue[head++]
            val cx = c % gw
            val nd = dist[c] + 1
            fun go(i: Int) { if (dist[i] < 0) { dist[i] = nd; queue[tail++] = i; if (nd > bestD) { bestD = nd; best = i } } }
            if (cx > 0) go(c - 1)
            if (cx < gw - 1) go(c + 1)
            if (c >= gw) go(c - gw)
            if (c < gw * (gh - 1)) go(c + gw)
        }
        return best
    }

    private fun spawn(p: Player, at: FloatArray? = null) {
        val bot = p.brain != null
        var bx = worldSize / 2
        var by = worldSize / 2
        var claim = true
        val keep = if (at == null && counts[p.id] > 0) deepestOwnCell(p, 3) else -1
        if (at != null) {
            bx = at[0]; by = at[1]
        } else if (keep >= 0) {
            // Back on the land kept from the last life.
            bx = (keep % gw + 0.5f) / res
            by = (keep / gw + 0.5f) / res
            claim = false
        } else {
            var found = false
            val need = Rules.SPAWN_R + 1.2f
            // First try to keep humans well away from bots, then relax.
            for (pass in 0..1) {
                for (attempt in 0 until 2000) {
                    val x = rng.nextFloat() * worldSize
                    val y = rng.nextFloat() * worldSize
                    if (!diskFree(x, y, need)) continue
                    if (players.any {
                            it !== p && it.alive && hypot(it.x - x, it.y - y) <
                                (if (pass == 0 && p.human != it.human) Rules.HUMAN_SPAWN_GAP else Rules.YARD_GAP)
                        }) continue
                    // keep away from other yards and from live trails
                    if (pass == 0 && (ownedNear(x, y, Rules.YARD_GAP - Rules.SPAWN_R) || trailNear(x, y, Rules.SPAWN_R + 3f))) continue
                    bx = x; by = y; found = true
                    break
                }
                if (found) break
            }
            if (!found && bot && p.deaths > 0) { retire(p); return } // no room left for this rival
            if (!found) {
                // crowded map: take the free spot farthest from everyone
                var bestGap = -1f
                for (attempt in 0 until 800) {
                    val x = rng.nextFloat() * worldSize
                    val y = rng.nextFloat() * worldSize
                    if (!insideMap(x, y) || !diskInside(x, y, Rules.SPAWN_R)) continue
                    var gap = 99f
                    for (q in players) if (q !== p && q.alive) gap = min(gap, hypot(q.x - x, q.y - y))
                    if (gap > bestGap) { bestGap = gap; bx = x; by = y }
                }
            }
        }
        if (claim) {
            val gx0 = ((bx - Rules.SPAWN_R) * res).toInt()
            val gx1 = ((bx + Rules.SPAWN_R) * res).toInt()
            val gy0 = ((by - Rules.SPAWN_R) * res).toInt()
            val gy1 = ((by + Rules.SPAWN_R) * res).toInt()
            for (gy in gy0..gy1) for (gx in gx0..gx1) {
                if (gx < 0 || gy < 0 || gx >= gw || gy >= gh) continue
                val i = gy * gw + gx
                if (!mask[i]) continue
                if (hypot((gx + 0.5f) / res - bx, (gy + 0.5f) / res - by) > Rules.SPAWN_R) continue
                val t = trail[i].toInt()
                if (t != 0) player(t)?.let { ko(it, p, "") }
                setOwner(i, p.id)
            }
        }
        p.x = bx
        p.y = by
        p.angle = atan2(worldSize / 2 - by, worldSize / 2 - bx)
        p.target = Float.NaN
        p.alive = true
        p.protect = if (p.human && level.id <= 1) Rules.SPAWN_PROTECT_EASY else Rules.SPAWN_PROTECT
        if (p.brain == null && p.deaths > 0) {
            // a respawn never carries the old heading: wait for a touch, then a short shield
            p.started = false
            p.touching = false
            p.protect = Rules.RESPAWN_SHIELD
        }
        p.huntGrace = Rules.HUNT_GRACE
        p.renderInit = false
        p.glide = 1f; p.glideVx = 0f; p.glideVy = 0f; p.railLoop = -1; p.turnVel = 0f
        p.reversing = false; p.pathN = 0; p.exitX = bx; p.exitY = by
        p.trailCells.clear()
        p.trailing = false
        p.brain?.reset()
        checkWipes(p)
    }

    private fun ownedNear(x: Float, y: Float, r: Float) = scanNear(x, y, r) { owner[it].toInt() != 0 }
    private fun trailNear(x: Float, y: Float, r: Float) = scanNear(x, y, r) { trail[it].toInt() != 0 }

    private inline fun scanNear(x: Float, y: Float, r: Float, hit: (Int) -> Boolean): Boolean {
        var yy = y - r
        while (yy <= y + r) {
            var xx = x - r
            while (xx <= x + r) {
                val c = cellAt(xx, yy)
                if (c >= 0 && hypot(xx - x, yy - y) <= r && hit(c)) return true
                xx += 0.5f
            }
            yy += 0.5f
        }
        return false
    }

    /** A caught rival with nowhere to come back to goes home for good. */
    private fun retire(p: Player) {
        p.alive = false
        p.out = true
        addFeed("${p.name} went home for a nap 💤", p.color, p.id)
    }

    private fun diskInside(x: Float, y: Float, r: Float): Boolean {
        for (k in 0 until 12) {
            val a = k * (PI / 6).toFloat()
            if (!insideMap(x + cos(a) * r, y + sin(a) * r)) return false
        }
        return true
    }

    private fun diskFree(x: Float, y: Float, r: Float): Boolean {
        if (!diskInside(x, y, r)) return false
        var yy = y - r
        while (yy <= y + r) {
            var xx = x - r
            while (xx <= x + r) {
                val c = cellAt(xx, yy)
                if (c < 0 || owner[c].toInt() != 0 || trail[c].toInt() != 0) {
                    if (hypot(xx - x, yy - y) <= r) return false
                }
                xx += 0.5f
            }
            yy += 0.5f
        }
        return true
    }

    // ------------------------------------------------------------------ beach balls

    /** Every [Rules.BALL_EVERY] s a beach ball appears in open (unclaimed) land, up to [Rules.BALL_MAX]. */
    private fun runBalls(dt: Float) {
        for (b in balls) b.age += dt
        ballT -= dt
        if (ballT > 0f) return
        ballT = Difficulty.current.ballEvery
        if (balls.size >= Rules.BALL_MAX) return
        repeat(BALL_TRIES) {
            val x = rng.nextFloat() * worldSize
            val y = rng.nextFloat() * worldSize
            if (!diskFree(x, y, BALL_CLEAR)) return@repeat
            if (players.any { it.alive && hypot(it.x - x, it.y - y) < BALL_AWAY }) return@repeat
            if (balls.any { hypot(it.x - x, it.y - y) < Rules.BALL_R * 2f }) return@repeat
            // only the kinds this area has unlocked; beach balls stay the most common
            val kinds = level.pickups
            val type = if (rng.nextFloat() < 0.35f || kinds.size == 1) Pickups.BEACH else kinds[1 + rng.nextInt(kinds.size - 1)]
            balls.add(Ball(x, y, 0f, type))
            return
        }
    }

    /** [p] touched a ball: it pops and the circle around it becomes [p]'s land. */
    private fun popBalls(p: Player) {
        if (balls.isEmpty()) return
        val it = balls.iterator()
        while (it.hasNext()) {
            val b = it.next()
            if (hypot(b.x - p.x, b.y - p.y) > Rules.BALL_TOUCH) continue
            it.remove()
            when (b.type) {
                Pickups.BEACH -> claimCircle(p, b.x, b.y)
                Pickups.BONE -> p.zoom = Rules.ZOOM_TIME
                Pickups.BUBBLE -> { p.bubble = Rules.BUBBLE_TIME; p.protect = max(p.protect, Rules.BUBBLE_TIME) }
                else -> yarns.add(Yarn(p.id, b.x, b.y, p.angle).also { y -> y.add(b.x, b.y) })
            }
            addFx(FxType.PICKUP, b.x, b.y, p.id, b.type)
        }
    }

    /** Rolling yarn balls lay their owner's trail; they bounce off edges and stop after a while. */
    private fun rollYarns(dt: Float) {
        val it = yarns.iterator()
        while (it.hasNext()) {
            val y = it.next()
            val o = player(y.owner)
            if (o == null || !o.alive) { it.remove(); continue }
            if (!y.rolling) continue
            y.t += dt
            if (y.t > Rules.YARN_TIME) {
                // done: whatever the strip closed off against your land is yours too
                it.remove()
                if (o.trailCells.isEmpty()) capture(o)
                continue
            }
            var step = Rules.YARN_SPEED * dt
            while (step > 0f) {
                val d = min(step, 0.1f)
                step -= d
                var nx = y.x + cos(y.angle) * d
                var ny = y.y + sin(y.angle) * d
                if (!insideMap(nx, ny)) {
                    // bounce: turn back off the edge
                    y.angle = wrapAngle(y.angle + PI.toFloat() * (0.8f + rng.nextFloat() * 0.4f))
                    nx = y.x; ny = y.y
                }
                y.x = nx; y.y = ny
                claimStrip(o, nx, ny)
                if (hypot(nx - y.pts[y.n - 2], ny - y.pts[y.n - 1]) >= 0.15f) y.add(nx, ny)
            }
        }
    }

    /** A rolling yarn ball claims a strip of land for [p] at (x, y) — land, not trail, so nobody can cut it. */
    private fun claimStrip(p: Player, x0: Float, y0: Float) {
        val gx = (x0 * res).toInt()
        val gy = (y0 * res).toInt()
        val rr = YARN_STRIP * res
        val ri = ceil(rr).toInt()
        for (dy in -ri..ri) for (dx in -ri..ri) {
            if (dx * dx + dy * dy > rr * rr + 0.3f) continue
            val x = gx + dx
            val y = gy + dy
            if (x < 0 || y < 0 || x >= gw || y >= gh) continue
            val i = y * gw + x
            if (mask[i] && trail[i].toInt() != p.id) setOwner(i, p.id)
        }
    }

    /** One rival at a time glows gold; catching it pays out a circle of bonus land. */
    private fun runGolden(dt: Float) {
        if (players.any { it.golden && it.alive }) return
        goldT -= dt
        if (goldT > 0f) return
        goldT = Rules.GOLD_AGAIN
        val pick = players.filter { it.brain != null && it.alive && !it.out }.randomOrNull(rng) ?: return
        pick.golden = true
        addFx(FxType.GOLD_NEW, pick.x, pick.y, pick.id)
    }

    private fun claimCircle(p: Player, cx: Float, cy: Float) {
        val before = counts[p.id]
        val r = Rules.BALL_R * res
        val gx = (cx * res).toInt()
        val gy = (cy * res).toInt()
        val ri = ceil(r).toInt()
        for (dy in -ri..ri) for (dx in -ri..ri) {
            if (dx * dx + dy * dy > r * r) continue
            val x = gx + dx
            val y = gy + dy
            if (x < 0 || y < 0 || x >= gw || y >= gh) continue
            val i = y * gw + x
            if (mask[i]) setOwner(i, p.id)
        }
        addFx(FxType.BALL, cx, cy, p.id, counts[p.id] - before)
        checkWipes(p)
    }

    /** Bonus land for catching the golden pet (same circle as a beach ball). */
    private fun goldenBonus(p: Player, cx: Float, cy: Float) {
        val before = counts[p.id]
        claimCircle(p, cx, cy)
        addFx(FxType.GOLD, cx, cy, p.id, counts[p.id] - before)
    }

    private fun ageEffects(dt: Float) {
        blasts.removeAll { it.age += dt; it.age > 0.7f }
        feed.removeAll { it.age += dt; it.age > FEED_LIFE }
        fx.removeAll { it.age += dt; it.age > 1.5f }
    }

    companion object {
        const val FEED_LIFE = 3f
        private const val BALL_TRIES = 40
        private const val YARN_STRIP = 0.55f // half-width of the land strip a yarn ball claims
        private const val BALL_CLEAR = 1.6f // open ground needed around a new ball
        private const val BALL_AWAY = 5f    // never drop a ball right next to a pet
        /** Owning this share of the land counts as the whole map (the rest is swept up). */
        const val COMPLETE = 0.99f
    }
}
