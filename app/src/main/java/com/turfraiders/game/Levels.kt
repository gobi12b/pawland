package com.turfraiders.game

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** One area of the Pet World: its own map shape, mood and difficulty. */
class Level(
    val id: Int,
    val name: String,
    val tagline: String,
    val emoji: String,
    val size: Int,          // map width/height in world units
    val bots: Int,
    val par: Float,         // seconds: finish under this for the second star
    val skill: Float,       // bot cleverness 0..1
    val skyTop: Int,
    val skyBottom: Int,
    val ground: Int,
    val groundDeco: Int,
    val cliff: Int,
    val deco: List<String>,
    val shape: (Float, Float) -> Boolean, // u, v in [-1, 1]
) {
    /** Lives for the human in the Pet World (party matches always use 1). */
    val lives get() = (when { id <= 1 -> 3; id <= 3 -> 2; else -> 1 } + Difficulty.current.livesAdd).coerceIn(1, 4)
    /** Seconds after the start before any bot may go hunting. */
    val huntDelay get() = ((if (id == 0) 25f else 10f) + Difficulty.current.huntDelayAdd).coerceAtLeast(3f) // area 1 gentlest
    /** Bots move a little slower than you, most of all early on. */
    val botSpeed get() =
        (when (id) { 0 -> 0.75f; 1 -> 0.8f; 2 -> 0.85f; 3 -> 0.88f; 4 -> 0.9f; 5 -> 0.92f; else -> 0.95f } * Difficulty.current.speedMul)
            .coerceAtMost(1f)
    /** Scales a bot's urge to hunt when the prey is a human. */
    val huntHumanMul get() = (if (id == 0) 0.1f else 1f) * Difficulty.current.huntMul // from area 2 on, you're the main target
    /** Power-ups unlock as you travel: one new kind per area (the golden pet from area 5). */
    val pickups: IntArray get() = when (id) {
        0 -> intArrayOf(Pickups.BEACH)
        1 -> intArrayOf(Pickups.BEACH, Pickups.BONE)
        2 -> intArrayOf(Pickups.BEACH, Pickups.BONE, Pickups.BUBBLE)
        else -> intArrayOf(Pickups.BEACH, Pickups.BONE, Pickups.BUBBLE, Pickups.YARN)
    }
    val golden get() = id >= 4
    /** What this area introduces (a Pickups type, [GOLDEN], or -1). */
    val introduces get() = when (id) { 0 -> Pickups.BEACH; 1 -> Pickups.BONE; 2 -> Pickups.BUBBLE; 3 -> Pickups.YARN; 4 -> GOLDEN; else -> -1 }

    /** Bot cleverness after the chosen difficulty. */
    val botSkill get() = (skill + Difficulty.current.skillAdd).coerceIn(0.1f, 1f)
    /** Rivals in the area after the chosen difficulty. */
    val botCount get() = (bots + Difficulty.current.botsAdd).coerceAtLeast(1)

    companion object { const val GOLDEN = 99 }

    fun buildMask(n: Int): BooleanArray {
        val m = BooleanArray(n * n)
        for (gy in 2 until n - 2) for (gx in 2 until n - 2) {
            val u = (gx + 0.5f) / n * 2f - 1f
            val v = (gy + 0.5f) / n * 2f - 1f
            m[gy * n + gx] = shape(u, v)
        }
        return m
    }
}

private fun r(u: Float, v: Float) = hypot(u, v)
private fun th(u: Float, v: Float) = atan2(v, u)
private fun inC(u: Float, v: Float, cx: Float, cy: Float, rad: Float) = (u - cx) * (u - cx) + (v - cy) * (v - cy) < rad * rad

object Levels {
    val all: List<Level> = listOf(
        Level(
            0, "Backyard", "A sunny first romp on the lawn", "🌼",
            size = 34, bots = 3, par = 120f, skill = 0.35f,
            skyTop = 0xFFCFEFFF.toInt(), skyBottom = 0xFFE9F8D8.toInt(),
            ground = 0xFFF5FBEA.toInt(), groundDeco = 0xFFE1F0CF.toInt(), cliff = 0xFF9FCB7E.toInt(),
            deco = listOf("🌼", "🦋", "☁️"),
        ) { u, v ->
            inC(u, v, 0f, 0.05f, 0.62f) || inC(u, v, -0.5f, 0.2f, 0.4f) || inC(u, v, 0.52f, 0.15f, 0.42f) ||
                inC(u, v, -0.05f, -0.5f, 0.4f) || inC(u, v, 0.15f, 0.55f, 0.36f) || inC(u, v, -0.45f, -0.3f, 0.3f)
        },
        Level(
            1, "Garden Patch", "Dig among the petals, dodge the diggers", "🌷",
            size = 38, bots = 4, par = 150f, skill = 0.45f,
            skyTop = 0xFFE6F6FF.toInt(), skyBottom = 0xFFC6E8C0.toInt(),
            ground = 0xFFFFFAEC.toInt(), groundDeco = 0xFFF2E6C4.toInt(), cliff = 0xFFC2A36E.toInt(),
            deco = listOf("🌷", "🐝", "🦋"),
        ) { u, v -> r(u, v) < 0.64f + 0.27f * cos(5f * th(u, v)) || r(u, v) < 0.5f },
        Level(
            2, "Duck Pond", "Race round the pond after dark", "🦆",
            size = 40, bots = 5, par = 180f, skill = 0.55f,
            skyTop = 0xFF14304A.toInt(), skyBottom = 0xFF2F5D7A.toInt(),
            ground = 0xFFEAF4F8.toInt(), groundDeco = 0xFFD5E7EF.toInt(), cliff = 0xFF7FA9BF.toInt(),
            deco = listOf("🦆", "🌙", "⭐"),
        ) { u, v ->
            val rr = r(u, v); val t = th(u, v)
            rr < 0.92f + 0.03f * sin(5f * t) && rr > 0.27f + 0.05f * sin(3f * t)
        },
        Level(
            3, "Cat Café", "One cosy rug, far too many cats", "☕",
            size = 40, bots = 5, par = 200f, skill = 0.6f,
            skyTop = 0xFFF6D7B8.toInt(), skyBottom = 0xFFFFF0DC.toInt(),
            ground = 0xFFFFF7EC.toInt(), groundDeco = 0xFFF4E2CA.toInt(), cliff = 0xFFC9925F.toInt(),
            deco = listOf("☕", "🐟", "🧶"),
        ) { u, v ->
            val x = u * 1.25f
            val y = -v * 1.25f + 0.2f
            val a = x * x + y * y - 1f
            a * a * a - x * x * y * y * y <= 0f
        },
        Level(
            4, "Dog Park", "Chase the ball round the puddles", "🎾",
            size = 44, bots = 6, par = 240f, skill = 0.65f,
            skyTop = 0xFF9FD8F7.toInt(), skyBottom = 0xFFE3F6FF.toInt(),
            ground = 0xFFF2FAE3.toInt(), groundDeco = 0xFFDCEEC4.toInt(), cliff = 0xFF84B860.toInt(),
            deco = listOf("🎾", "🌳", "🦴"),
        ) { u, v ->
            val t = th(u, v)
            r(u, v) < 0.86f + 0.08f * sin(3f * t) + 0.04f * sin(7f * t + 1f) &&
                !inC(u, v, 0.35f, 0.3f, 0.13f) && !inC(u, v, -0.4f, -0.2f, 0.11f) && !inC(u, v, 0f, -0.55f, 0.09f)
        },
        Level(
            5, "Sandy Beach", "Two dunes, one boardwalk, lots of crabs", "🏖️",
            size = 46, bots = 6, par = 260f, skill = 0.7f,
            skyTop = 0xFF7CC8EE.toInt(), skyBottom = 0xFFFFE7B0.toInt(),
            ground = 0xFFFFF6DC.toInt(), groundDeco = 0xFFF5E3B0.toInt(), cliff = 0xFFD9AE62.toInt(),
            deco = listOf("🐚", "🦀", "☀️"),
        ) { u, v ->
            inC(u, v, -0.47f, 0f, 0.45f) || inC(u, v, 0.47f, 0f, 0.45f) ||
                (kotlin.math.abs(u) < 0.5f && kotlin.math.abs(v - 0.04f * sin(u * 9f)) < 0.1f)
        },
        Level(
            6, "Pet Palace", "The royal kennels, top dog takes all", "👑",
            size = 50, bots = 8, par = 300f, skill = 0.8f,
            skyTop = 0xFF2E2A5C.toInt(), skyBottom = 0xFFB86F7E.toInt(),
            ground = 0xFFFFF7F0.toInt(), groundDeco = 0xFFF3E2D6.toInt(), cliff = 0xFFB08A9C.toInt(),
            deco = listOf("👑", "🏰", "✨", "🌙"),
        ) { u, v ->
            val t = th(u, v)
            r(u, v) < 0.9f + 0.06f * sin(4f * t + 1f) + 0.03f * sin(9f * t) &&
                !inC(u, v, -0.3f, 0.35f, 0.12f) && !inC(u, v, 0.42f, -0.3f, 0.1f)
        },
    )

    fun get(id: Int) = all[id.coerceIn(0, all.size - 1)]
}
