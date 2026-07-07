package ru.lavafrai.svogame.gameMod.common.map

import net.minecraft.server.level.ServerPlayer
import ru.lavafrai.svogame.gameMod.common.map.network.MapMarkerDto

fun interface MapMarkerProvider {
    fun markersFor(player: ServerPlayer): List<MapMarkerDto>
}
