package ru.lavafrai.svogame.gameMod.data

import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

object GameConstants {
    val PREPARATIONS_PHASE_DURATION = 20.minutes
    val GAME_PHASE_DURATION = 90.minutes
    val TOTAL_GAME_DURATION = PREPARATIONS_PHASE_DURATION + GAME_PHASE_DURATION

    val FLAG_PICKUP_TIMEOUT = 10.seconds
}