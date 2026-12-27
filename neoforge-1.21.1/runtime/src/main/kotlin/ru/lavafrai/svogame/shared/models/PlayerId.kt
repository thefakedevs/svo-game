package ru.lavafrai.svogame.shared.models

import kotlinx.serialization.Serializable
import java.util.*
import ru.lavafrai.svogame.shared.serializers.UuidSerializer

@Serializable
data class PlayerId(
    @Serializable(UuidSerializer::class) val uuid: UUID,
)

fun UUID.toPlayerId() = PlayerId(this)

