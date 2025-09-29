package models

import kotlinx.serialization.Serializable
import kotlin.uuid.Uuid

@Serializable
data class PlayerId(
    val uuid: Uuid,
)
