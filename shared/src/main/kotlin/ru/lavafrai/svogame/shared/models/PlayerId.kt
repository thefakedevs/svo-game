package ru.lavafrai.svogame.shared.models

import kotlinx.serialization.Serializable
import java.util.*
import kotlin.uuid.Uuid
import kotlin.uuid.toJavaUuid
import kotlin.uuid.toKotlinUuid

@Serializable
data class PlayerId(
    val uuid: Uuid,
) {
    val javaUuid
        get() = uuid.toJavaUuid()
}

fun UUID.toPlayerId() = PlayerId(this.toKotlinUuid())
