package com.turfraiders.game

/**
 * Player-chosen difficulty for solo play (the host's choice also applies to party bots).
 * Every knob a level uses is scaled through here so one menu setting changes the whole feel.
 */
enum class Difficulty(
    val label: String,
    val emoji: String,
    val skillAdd: Float,      // added to each area's bot skill (clamped 0.1..1)
    val speedMul: Float,      // bot speed multiplier (bots never exceed your speed)
    val huntMul: Float,       // how keen bots are to hunt you
    val livesAdd: Int,        // extra (or fewer) lives in the Pet World
    val botsAdd: Int,         // more or fewer rivals per area
    val huntDelayAdd: Float,  // seconds before bots may hunt at the start
    val ballEvery: Float,     // seconds between beach balls
) {
    EASY("Easy", "😊", -0.25f, 0.9f, 0.4f, 1, -1, 10f, 6f),
    NORMAL("Normal", "🙂", 0f, 1f, 1f, 0, 0, 0f, 9f),
    HARD("Hard", "😈", 0.2f, 1.07f, 1.5f, -1, 1, -5f, 13f);

    companion object {
        @Volatile var current = NORMAL
        fun of(name: String?) = values().firstOrNull { it.name == name } ?: NORMAL
    }
}
