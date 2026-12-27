package ru.lavafrai.svogame.gameMod.ctf.model

import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

object GameConstants {
    val PREPARATIONS_PHASE_DURATION = 15.minutes
    val GAME_PHASE_DURATION = 60.minutes
    val TOTAL_GAME_DURATION = PREPARATIONS_PHASE_DURATION + GAME_PHASE_DURATION

    val FLAG_PICKUP_TIMEOUT = 10.seconds
}