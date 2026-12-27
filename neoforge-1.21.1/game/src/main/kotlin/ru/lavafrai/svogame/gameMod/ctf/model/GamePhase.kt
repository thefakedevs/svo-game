package ru.lavafrai.svogame.gameMod.ctf.model

import kotlinx.serialization.Serializable

@Serializable
enum class GamePhase {
    Preparation,
    Game,
    Overtime,
}