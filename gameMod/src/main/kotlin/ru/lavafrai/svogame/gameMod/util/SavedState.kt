package ru.lavafrai.svogame.gameMod.util

import kotlinx.serialization.Serializable

@Serializable
data class SavedState(
    val awaitingPregameWipeResponse: Boolean = false,
)