package ru.lavafrai.svogame.shared.models

import kotlinx.serialization.Serializable

/** Map authoring data. World coordinates are centre points and sizes are full side lengths. */
@Serializable
data class TriggerMap(
    val centerX: Double,
    val centerZ: Double,
    val spawns: Map<String, Coordinates>,
    val dimension: String = "minecraft:overworld",
    val areaSize: Double = 200.0,
    val triggerSize: Double = 40.0,
    val speed: Double = 1.0,
    val pauseSeconds: Int = 60,
    /** A zero duration explicitly selects the legacy blocks-per-second setting. */
    val travelSeconds: Int = 120,
)
