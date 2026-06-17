package ru.lavafrai.svogame.shared.models.match

import kotlinx.serialization.Serializable

@Serializable
enum class EventServerPurpose {
    MATCH,
    MAP_EDIT,
}
