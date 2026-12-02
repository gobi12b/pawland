package com.turfraiders.game

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Rival AI for free (curved) movement. It raids out of its yard in looping legs, but it is
 * hungry: every ~0.15 s it races the numbers — can I reach that trail before its owner gets
 * home? — and commits to an intercept (aiming where the trail will be), counter-attacks a
 * rival who comes for it when it wins the race and retreats on a safe line when it doesn't,
 * defends its own trail, and sometimes loops around a rival tucked in a small yard.
 *
 * Fairness: it only "sees" within [SIGHT] units, waits a skill-based reaction delay
 * (0.25–0.5 s) before acting on anything new, and moves at the normal bot speed cap.
 */
class Bot(seed: Long, private val skill: Float) {
    private val rng = Random(seed)
    internal var mode = HOME
        private set
    private var heading = 0f
    private var turnSign = 1f
    private var leg = 0
    private var legTimer = 0f
    private var len0 = 0.6f
    private var len1 = 1f
    private var maxTrail = 200
    private var thinkT = 0f
    private var curve = 0f

    // target of a hunt / counter / encircle
    private var aimX = 0f
    private var aimY = 0f
    private var preyId = 0
    private var pending = NONE       // a decision waiting out the reaction delay
    private var pendingT = 0f
    private var ringX = 0f           // encircle: centre, radius, turned angle, last polar angle, direction
    private var ringY = 0f
    private var ringR = 0f
    private var ringTurned = 0f
    private var ringLast = 0f
    private var ringDir = 1f

    private val reaction get() = 0.5f - 0.25f * skill

    fun reset() {
        mode = HOME
        leg = 0
        thinkT = 0f
        pending = NONE
    }

    fun think(e: Engine, p: Player, dt: Float) {
        // Legs are timed in real seconds and turn gradually, so raids are curvy loops.
        if (mode == OUT) heading += curve * dt
        if (pending != NONE) pendingT -= dt
        thinkT -= dt
        if (thinkT > 0f) return
        thinkT = THINK

        val c = e.cellAt(p.x, p.y)
        val home = c >= 0 && e.owner[c].toInt() == p.id
        val speed = Rules.SPEED * e.level.botSpeed
        val hd = if (home) 0f else nearestHome(e, p)
        val myHomeT = hd / speed

        // ---- 1. danger to my own trail (only rivals I can see)
        var threatT = 99f
        var threat: Player? = null
        if (!home && p.trailCells.size > 0) {
            for (q in e.players) {
                if (q === p || !q.alive || hypot(q.x - p.x, q.y - p.y) > SIGHT) continue
                val d = distToTrail(e, p, q.x, q.y)
                val t = d / Rules.SPEED // assume they're at full speed
                if (t < threatT) { threatT = t; threat = q }
            }
        }

        // ---- 2. the best intercept on someone else's trail
        val best = bestIntercept(e, p, speed)

        // ---- 3. decide (new decisions wait out the reaction delay)
        var want = mode
        when {
            // a rival is coming for my trail: race them
            threat != null && threatT < myHomeT + 0.6f -> {
                want = if (best != null && best.second + margin() < threatT && best.first === threat) COUNTER else RETURN
            }
            best != null && commit(e, best.first) -> want = HUNT
            mode == HUNT || mode == COUNTER -> want = if (home) HOME else RETURN
            !home && p.trailCells.size > maxTrail -> want = RETURN
            home && mode != ENCIRCLE && shouldEncircle(e, p) -> want = ENCIRCLE
        }
        if (want != mode) {
            val urgent = want == RETURN && threat != null // retreating from danger is instinct, no delay
            if (urgent || mode == HOME && want == OUT) { mode = want; pending = NONE }
            else if (pending != want) { pending = want; pendingT = reaction }
            else if (pendingT <= 0f) { mode = want; pending = NONE; if (want == ENCIRCLE) startRing(p) }
        } else pending = NONE
        if ((mode == HUNT || mode == COUNTER) && best != null) { aimX = best.third.first; aimY = best.third.second; preyId = best.first.id }

        // ---- 4. steer
        var tgt: Float
        when (mode) {
            HOME -> {
                if (!home) mode = OUT
                if (leg != -1) plan(e, p)
                tgt = heading
            }
            OUT -> {
                if (home) { mode = HOME; if (leg != -1) plan(e, p) }
                legTimer -= THINK
                if (legTimer <= 0f) {
                    leg++
                    when (leg) {
                        1 -> { heading += turnSign * (PI / 2).toFloat(); legTimer = len1 }
                        2 -> { heading += turnSign * (PI / 2).toFloat(); legTimer = len0 * 1.1f }
                        else -> mode = RETURN
                    }
                }
                if (leg == 0 && home) { leg = 0; legTimer = len0 }
                tgt = heading
            }
            HUNT, COUNTER -> tgt = atan2(aimY - p.y, aimX - p.x)
            ENCIRCLE -> {
                val a = atan2(p.y - ringY, p.x - ringX)
                var d = a - ringLast
                while (d > PI) d -= (2 * PI).toFloat()
                while (d < -PI) d += (2 * PI).toFloat()
                ringTurned += abs(d)
                ringLast = a
                if (ringTurned > 2.3f * PI.toFloat() || p.trailCells.size > maxTrail * 2) mode = RETURN
                // aim a little ahead around the circle
                val ahead = a + ringDir * 0.7f
                tgt = atan2(ringY + sin(ahead) * ringR - p.y, ringX + cos(ahead) * ringR - p.x)
            }
            else -> { // RETURN: shortest way home, bent away from whoever threatens
                if (home) { mode = HOME; plan(e, p) }
                tgt = atan2(homeY - p.y, homeX - p.x)
                // a skilled rival with danger dead ahead may just reverse back down its own trail
                if (threat != null && p.trailCells.size > 0 &&
                    abs(wrapAngle(atan2(threat.y - p.y, threat.x - p.x) - p.angle)) < 0.9f && rng.nextFloat() < skill * 0.4f) {
                    p.target = p.angle + PI.toFloat()
                    return
                }
                if (threat != null) {
                    val ta = atan2(threat.y - p.y, threat.x - p.x)
                    val diff = wrapAngle(ta - tgt)
                    if (abs(diff) < 0.7f) tgt -= (if (diff > 0f) 1f else -1f) * (0.9f - abs(diff))
                }
            }
        }
        if (home && mode == HOME) tgt = heading

        // Steer away from the edge of the world (rails handle the rest).
        val ahead = 2.2f
        if (!e.insideMap(p.x + cos(tgt) * ahead, p.y + sin(tgt) * ahead)) {
            var b = tgt
            for (k in 1..8) {
                val a1 = tgt + k * 0.35f * turnSign
                if (e.insideMap(p.x + cos(a1) * ahead, p.y + sin(a1) * ahead)) { b = a1; break }
                val a2 = tgt - k * 0.35f * turnSign
                if (e.insideMap(p.x + cos(a2) * ahead, p.y + sin(a2) * ahead)) { b = a2; break }
            }
            tgt = b
            if (mode == OUT || mode == HOME) heading = tgt
        }
        p.target = tgt
    }

    /** Safety margin a bot wants before committing to a race (cautious when unskilled). */
    private fun margin() = 0.25f + (1f - skill) * 0.5f

    /** Whether to actually go for [q] (gentler on humans in the first areas). */
    private fun commit(e: Engine, q: Player): Boolean {
        if (!q.human) return true
        val mul = e.level.huntHumanMul
        return mul >= 1f || rng.nextFloat() < mul * (0.6f + 0.4f * skill)
    }

    /**
     * The quickest trail I can reach before its owner gets home: on their existing trail or on the
     * path just ahead of their head (it'll be trail by the time I arrive). Returns (prey, my time, point).
     */
    private fun bestIntercept(e: Engine, p: Player, speed: Float): Triple<Player, Float, Pair<Float, Float>>? {
        var best: Triple<Player, Float, Pair<Float, Float>>? = null
        for (q in e.players) {
            if (q === p || !q.alive || !q.trailing || !huntAllowed(e, q)) continue
            if (hypot(q.x - p.x, q.y - p.y) > SIGHT) continue
            val qSpeed = Rules.SPEED * (if (q.brain != null) e.level.botSpeed else 1f)
            val qHomeT = homeDistance(e, q) / qSpeed
            // existing trail
            var k = 0
            while (k < q.trailCells.size) {
                val cell = q.trailCells[k]
                val tx = (cell % e.gw + 0.5f) / e.res
                val ty = (cell / e.gw + 0.5f) / e.res
                val t = hypot(tx - p.x, ty - p.y) / speed
                if (t + margin() < qHomeT && (best == null || t < best.second)) best = Triple(q, t, tx to ty)
                k += 3
            }
            // just ahead of their head: by the time I get there it's trail
            for (step in 1..6) {
                val tq = step * 0.25f
                val fx = q.x + cos(q.angle) * qSpeed * tq
                val fy = q.y + sin(q.angle) * qSpeed * tq
                if (!e.insideMap(fx, fy)) break
                val t = hypot(fx - p.x, fy - p.y) / speed
                if (t > tq + 0.1f && t + margin() < qHomeT && (best == null || t < best.second)) best = Triple(q, t, fx to fy)
            }
        }
        return best
    }

    /** Sometimes loop around a rival sitting in a small yard close by (surrounding catches them). */
    private fun shouldEncircle(e: Engine, p: Player): Boolean {
        if (skill < 0.5f || rng.nextFloat() > 0.08f * skill) return false
        for (q in e.players) {
            if (q === p || !q.alive || !huntAllowed(e, q)) continue
            if (q.human && e.level.huntHumanMul < 1f) continue
            val d = hypot(q.x - p.x, q.y - p.y)
            if (d > 9f) continue
            val c = e.cellAt(q.x, q.y)
            if (c < 0 || e.owner[c].toInt() != q.id) continue // only rivals tucked in their yard
            val yardR = sqrt(e.counts[q.id].toFloat() / PI.toFloat()) / e.res
            if (yardR > 4f) continue // too big to lap
            ringX = q.x; ringY = q.y; ringR = yardR + 1.6f
            preyId = q.id
            return true
        }
        return false
    }

    private fun startRing(p: Player) {
        ringTurned = 0f
        ringLast = atan2(p.y - ringY, p.x - ringX)
        ringDir = if (rng.nextBoolean()) 1f else -1f
    }

    private fun plan(e: Engine, p: Player) {
        leg = -1
        var a = rng.nextFloat() * 2f * PI.toFloat()
        val easy = e.level.id <= 1
        var bestScore = -1
        for (k in 0 until (if (easy) 10 else 16)) {
            val cand = rng.nextFloat() * 2f * PI.toFloat()
            if (!e.insideMap(p.x + cos(cand) * 7f, p.y + sin(cand) * 7f)) continue
            // head for unclaimed land rather than someone else's yard
            var score = 0
            for (d in 3..7) {
                val c = e.cellAt(p.x + cos(cand) * d, p.y + sin(cand) * d)
                if (c >= 0 && e.mask[c] && e.owner[c].toInt() == 0) score++
            }
            if (score > bestScore) { bestScore = score; a = cand }
        }
        heading = a
        turnSign = if (rng.nextBoolean()) 1f else -1f
        curve = turnSign * rng.nextFloat() * 0.5f
        len0 = 0.35f + rng.nextFloat() * 0.5f + skill * 0.4f
        len1 = 0.5f + rng.nextFloat() * 0.8f + skill * 0.6f
        maxTrail = ((10 + skill * 22 + rng.nextInt(8)) * Rules.RES * 2.5f * (if (easy) 0.6f else 1f)).toInt()
        mode = OUT
        leg = 0
        legTimer = len0
    }

    private var homeX = 0f
    private var homeY = 0f

    /** Distance to my nearest own cell (also sets homeX/homeY). */
    private fun nearestHome(e: Engine, p: Player): Float {
        val r = nearestOwned(e, p)
        if (r >= 0f) { homeX = foundX; homeY = foundY }
        return if (r < 0f) 99f else r
    }

    private fun homeDistance(e: Engine, q: Player): Float {
        val c = e.cellAt(q.x, q.y)
        if (c >= 0 && e.owner[c].toInt() == q.id) return 0f
        val r = nearestOwned(e, q)
        return if (r < 0f) 99f else r
    }

    private var foundX = 0f
    private var foundY = 0f

    private fun nearestOwned(e: Engine, q: Player): Float {
        var best = Float.MAX_VALUE
        val pid = q.id.toByte()
        val gx0 = (q.x * e.res).toInt()
        val gy0 = (q.y * e.res).toInt()
        // search outward in growing squares; most homes are close
        var rad = 4
        while (rad <= e.gw * 2) {
            val x0 = (gx0 - rad).coerceAtLeast(0)
            val x1 = (gx0 + rad).coerceAtMost(e.gw - 1)
            val y0 = (gy0 - rad).coerceAtLeast(0)
            val y1 = (gy0 + rad).coerceAtMost(e.gh - 1)
            var y = y0
            while (y <= y1) {
                var x = x0
                val row = y * e.gw
                while (x <= x1) {
                    if (e.owner[row + x] == pid) {
                        val d = hypot((x - gx0).toFloat(), (y - gy0).toFloat())
                        if (d < best) { best = d; foundX = (x + 0.5f) / e.res; foundY = (y + 0.5f) / e.res }
                    }
                    x += 2
                }
                y += 2
            }
            if (best < Float.MAX_VALUE) break
            rad *= 2
        }
        return if (best == Float.MAX_VALUE) -1f else best / e.res
    }

    /** Distance from (x, y) to [p]'s trail (sampled). */
    private fun distToTrail(e: Engine, p: Player, x: Float, y: Float): Float {
        var d = hypot(p.x - x, p.y - y)
        var k = 0
        while (k < p.trailCells.size) {
            val c = p.trailCells[k]
            d = min(d, hypot(x - (c % e.gw + 0.5f) / e.res, y - (c / e.gw + 0.5f) / e.res))
            k += 4
        }
        return max(0f, d)
    }

    companion object {
        /** Whether any bot may chase [q]'s trail right now (gentle start on early areas). */
        fun huntAllowed(e: Engine, q: Player): Boolean {
            if (e.time < e.level.huntDelay) return false
            if (q.human && e.level.id == 0 && q.captures == 0) return false
            if (q.huntGrace > 0f) return false
            return q.protect <= 0f
        }

        const val SIGHT = 10f   // bots don't react to anything farther than this
        const val THINK = 0.15f // seconds between decisions

        const val NONE = -1
        const val HOME = 0
        const val OUT = 1
        const val RETURN = 2
        const val HUNT = 3
        const val COUNTER = 4
        const val ENCIRCLE = 5
    }
}
