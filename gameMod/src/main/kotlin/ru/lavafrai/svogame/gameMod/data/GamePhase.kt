package ru.lavafrai.svogame.gameMod.data

import kotlinx.serialization.Serializable

@Serializable
enum class GamePhase {
    Preparation,
    Game,
    Overtime,
}