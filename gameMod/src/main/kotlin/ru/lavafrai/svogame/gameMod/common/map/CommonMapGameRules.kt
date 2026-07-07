package ru.lavafrai.svogame.gameMod.common.map

import net.minecraft.server.MinecraftServer
import net.minecraft.world.level.GameRules
import java.util.function.BiConsumer

object CommonMapGameRules {
    val SYNC_TEAM_MAP_MARKERS: GameRules.Key<GameRules.BooleanValue> = GameRules.register(
        "svoSyncTeamMapMarkers",
        GameRules.Category.PLAYER,
        GameRules.BooleanValue.create(
            false,
            BiConsumer<MinecraftServer, GameRules.BooleanValue> { server, _ ->
                CommonMapServerState.refreshMarkersForAll(server)
            },
        ),
    )

    fun register() {
        SYNC_TEAM_MAP_MARKERS.toString()
    }
}
