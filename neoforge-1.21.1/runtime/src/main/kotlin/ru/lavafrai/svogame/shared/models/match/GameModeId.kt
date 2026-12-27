package ru.lavafrai.svogame.shared.models.match

import kotlinx.serialization.Serializable

@Serializable
@JvmInline
value class GameModeId(val value: String) {
    override fun toString(): String = value
}

object GameModeIds {
    val TRIGGER = GameModeId("trigger")
    val CTF = GameModeId("ctf")
    val EXTRACTION = GameModeId("extraction")
}
