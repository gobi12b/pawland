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

        watchHabits(e)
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
            best != null && commit(e, p, best.first, best.third.first, best.third.second) -> want = HUNT
            shadowTarget(e, p, home) -> want = SHADOW
            mode == HUNT || mode == COUNTER || mode == SHADOW -> want = if (home) HOME else RETURN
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
                // fly the planned arc, then head home; re-check the risk as things change
                planElapsed += THINK
                legTimer -= THINK
                replanT -= THINK
                if (legTimer <= 0f) mode = RETURN
                if (replanT <= 0f && !home) {
                    replanT = 0.6f
                    val speed2 = Rules.SPEED * e.level.botSpeed
                    val n = simulate(e, p, heading, curve, max(0.4f, planT - planElapsed), speed2)
                    if (n >= 2 && riskOf(e, p, n, planT - planElapsed + hd / speed2) > 0.4f) mode = RETURN // it got dangerous: cut it short
                }
                tgt = heading
            }
            SHADOW -> tgt = atan2(aimY - p.y, aimX - p.x)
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

    /**
     * Shadow a rival with a long trail from a safe ~4u off it, ready to strike; only skilled bots,
     * only with a short trail of their own. Sets aimX/aimY.
     */
    private fun shadowTarget(e: Engine, p: Player, home: Boolean): Boolean {
        if (skill < 0.6f || p.trailCells.size > maxTrail / 3) return false
        for (q in e.players) {
            if (q === p || !q.alive || !q.trailing || q.trailCells.size < 40 || !huntAllowed(e, q)) continue
            if (hypot(q.x - p.x, q.y - p.y) > SIGHT) continue
            if (q.human && e.level.huntHumanMul < 1f) continue
            val mid = q.trailCells[q.trailCells.size / 2]
            val mx = (mid % e.gw + 0.5f) / e.res
            val my = (mid / e.gw + 0.5f) / e.res
            val d = max(0.1f, hypot(p.x - mx, p.y - my))
            aimX = mx + (p.x - mx) / d * 4f
            aimY = my + (p.y - my) / d * 4f
            if (!e.insideMap(aimX, aimY)) return false
            return !home || d > 5f
        }
        return false
    }

    /** Whether to actually go for [q] at (ax, ay): not if a teammate is clearly closer; gentler on humans early. */
    private fun commit(e: Engine, p: Player, q: Player, ax: Float, ay: Float): Boolean {
        val mine = hypot(ax - p.x, ay - p.y)
        for (o in e.players) if (o !== p && o !== q && o.alive && o.brain != null && hypot(ax - o.x, ay - o.y) < mine - 2f) return false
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
            val headSeen = hypot(q.x - p.x, q.y - p.y) <= SIGHT // their trail counts wherever it's within sight
            val qSpeed = Rules.SPEED * (if (q.brain != null) e.level.botSpeed else 1f)
            val qHomeT = homeDistance(e, q) / qSpeed
            // existing trail
            var k = 0
            while (k < q.trailCells.size) {
                val cell = q.trailCells[k]
                val tx = (cell % e.gw + 0.5f) / e.res
                val ty = (cell / e.gw + 0.5f) / e.res
                val dd = hypot(tx - p.x, ty - p.y)
                val t = dd / speed
                if (dd <= SIGHT && t + margin() < qHomeT && (best == null || t < best.second)) best = Triple(q, t, tx to ty)
                k += 3
            }
            // just ahead of their head: by the time I get there it's trail
            if (headSeen) for (step in 1..6) {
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

    // the raid being flown: start heading, turn rate, duration (then home)
    private var planT = 0f
    private var planElapsed = 0f
    private var replanT = 0f
    private val px = FloatArray(24)
    private val py = FloatArray(24)
    private val pt = FloatArray(24)

    /**
     * Lookahead planning: sample ~24 short raids (a heading, a curve, a length, then straight home),
     * fly each in a cheap simulation against what rivals could do in that time, and score
     * land gained, risk to the trail, chances to cut or surround someone, and the player's habits.
     */
    private fun plan(e: Engine, p: Player) {
        leg = -1
        val easy = e.level.id <= 1
        val speed = Rules.SPEED * e.level.botSpeed
        var best = -1e9f
        var bh = rng.nextFloat() * 2f * PI.toFloat()
        var bc = 0.8f
        var bt = 1.5f
        var bGain = 0f
        var bRisk = 0f
        val maxT = (if (easy) 2.0f else 2.2f + skill * 1.2f)
        for (k in 0 until 24) {
            val h = rng.nextFloat() * 2f * PI.toFloat()
            val c = (0.6f + rng.nextFloat() * 1.1f) * (if (rng.nextBoolean()) 1f else -1f)
            val t = 1.0f + rng.nextFloat() * (maxT - 1.0f)
            val n = simulate(e, p, h, c, t, speed)
            if (n < 3) continue
            val gain = gainOf(e, p, n)
            val back = hypot(px[n - 1] - p.x, py[n - 1] - p.y) / speed
            val risk = riskOf(e, p, n, t + back)
            var score = gain - risk * (1f + 1.5f * skill) - t * 0.4f
            score += opportunity(e, p, n, t + back) * (1f + skill)
            if (score > best) { best = score; bh = h; bc = c; bt = t; bGain = gain; bRisk = risk }
        }
        heading = bh
        curve = bc
        turnSign = if (bc > 0f) 1f else -1f
        planT = bt
        planElapsed = 0f
        replanT = 0.6f
        maxTrail = ((10 + skill * 22) * Rules.RES * 2.5f * (if (easy) 0.6f else 1f)).toInt()
        len0 = bt
        mode = OUT
        leg = 0
        legTimer = bt
        log?.let { if (rng.nextFloat() < 0.05f) it("${p.name} plan h=%.2f c=%.2f t=%.1fs gain=%.1f risk=%.2f".format(bh, bc, bt, bGain, bRisk)) }
    }

    /** Flies a candidate arc from the bot's position; fills px/py/pt (points and their times). */
    private fun simulate(e: Engine, p: Player, h0: Float, c: Float, t: Float, speed: Float): Int {
        var x = p.x
        var y = p.y
        var h = h0
        var n = 0
        val dt = t / 12f
        var tt = 0f
        while (tt < t && n < 24) {
            x += cos(h) * speed * dt
            y += sin(h) * speed * dt
            h += c * dt
            tt += dt
            if (!e.insideMap(x, y)) return if (n >= 3) n else 0
            px[n] = x; py[n] = y; pt[n] = tt
            n++
        }
        return n
    }

    /** Land a raid would enclose (shoelace area of the loop), counting only ground that isn't ours yet. */
    private fun gainOf(e: Engine, p: Player, n: Int): Float {
        var area = 0f
        var prevX = p.x
        var prevY = p.y
        var fresh = 0
        for (i in 0 until n) {
            area += prevX * py[i] - px[i] * prevY
            prevX = px[i]; prevY = py[i]
            val c = e.cellAt(px[i], py[i])
            if (c >= 0 && e.owner[c].toInt() != p.id) fresh++
        }
        area += prevX * p.y - p.x * prevY
        return abs(area) * 0.5f * fresh / n
    }

    /** How much earlier than the bot gets home any visible rival could reach the planned trail. */
    private fun riskOf(e: Engine, p: Player, n: Int, tHome: Float): Float {
        var worst = 0f
        for (q in e.players) {
            if (q === p || !q.alive || hypot(q.x - p.x, q.y - p.y) > SIGHT + 6f) continue
            val qs = Rules.SPEED * (if (q.brain != null) e.level.botSpeed else 1f)
            for (i in 0 until n step 2) {
                val reach = (hypot(q.x - px[i], q.y - py[i]) - 0.5f) / qs
                worst = max(worst, tHome - reach - margin())
            }
        }
        return worst
    }

    /** Bonus for a raid that crosses a rival trail in time, loops around a rival, or meets the player's usual path. */
    private fun opportunity(e: Engine, p: Player, n: Int, tHome: Float): Float {
        var bonus = 0f
        for (q in e.players) {
            if (q === p || !q.alive || !huntAllowed(e, q)) continue
            if (q.human && e.level.huntHumanMul < 1f && rng.nextFloat() > e.level.huntHumanMul) continue
            // cut: pass over their trail before they're home
            if (q.trailing && q.trailCells.size > 0) {
                val qHome = homeDistance(e, q) / Rules.SPEED
                var k = 0
                while (k < q.trailCells.size) {
                    val cx = (q.trailCells[k] % e.gw + 0.5f) / e.res
                    val cy = (q.trailCells[k] / e.gw + 0.5f) / e.res
                    for (i in 0 until n) if (pt[i] < qHome && hypot(px[i] - cx, py[i] - cy) < 0.7f) { bonus += 14f; break }
                    k += 6
                }
            }
            // surround: the loop (back to us) would enclose their head
            if (inside(q.x, q.y, p.x, p.y, n)) bonus += if (e.counts[q.id] < 600) 8f else 2f
            // habits: be near where this player usually loops out
            if (q.human && habitN > 2) {
                val hx = q.x + cos(habitAng) * 5f
                val hy = q.y + sin(habitAng) * 5f
                for (i in 0 until n step 3) if (hypot(px[i] - hx, py[i] - hy) < 3f) { bonus += 1.5f * skill; break }
            }
        }
        return bonus
    }

    private fun inside(x: Float, y: Float, sx: Float, sy: Float, n: Int): Boolean {
        var c = false
        var ax = sx; var ay = sy
        for (i in 0..n) {
            val bx = if (i < n) px[i] else sx
            val by = if (i < n) py[i] else sy
            if ((ay > y) != (by > y) && x < (bx - ax) * (y - ay) / (by - ay + 1e-6f) + ax) c = !c
            ax = bx; ay = by
        }
        return c
    }

    // player habit: the direction they usually head out of their yard (smoothed)
    private var habitAng = 0f
    private var habitN = 0
    private var watchedTrailing = false

    private fun watchHabits(e: Engine) {
        val h = e.players.firstOrNull { it.human && it.alive } ?: return
        if (h.trailing && !watchedTrailing) {
            habitAng = if (habitN == 0) h.angle else habitAng + wrapAngle(h.angle - habitAng) * 0.35f
            habitN++
        }
        watchedTrailing = h.trailing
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
        const val SHADOW = 6

        /** Optional tuning log (the app wires this to logcat tag PawlandAI). */
        @Volatile var log: ((String) -> Unit)? = null
    }
}
