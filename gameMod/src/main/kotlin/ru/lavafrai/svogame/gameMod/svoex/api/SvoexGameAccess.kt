package ru.lavafrai.svogame.gameMod.svoex.api

import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.item.ItemStack
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.svoex.authoring.ExtractionPoiBlockEntity
import ru.lavafrai.svogame.gameMod.svoex.authoring.ExtractionPoiType
import ru.lavafrai.svogame.shared.models.SvoTeam

/** Narrow SVOEX-facing controller contract for extraction commands and listeners. */
interface SvoexGameAccess {
    val server: MinecraftServer
    val state: GameServerState

    fun isStateInitialized(): Boolean
    fun isExtractionActive(): Boolean
    fun isSingleplayerDevelopment(): Boolean
    fun startLocalExtractionEdit(player: ServerPlayer, mapId: String): Result<Unit>
    fun startLocalExtractionMatch(player: ServerPlayer, mapId: String): Result<Unit>
    fun stopLocalExtractionSession(): Result<Unit>
    fun giveLocalOperationMap(player: ServerPlayer): Result<Int>
    fun onRuntimeExtractionPoiPlaced(blockEntity: ExtractionPoiBlockEntity)
    fun repairExtractionPoisFromDefinition(mapId: String): Boolean
    fun preparePlayer(player: ServerPlayer)
    fun handleExtractionPlayerJoin(player: ServerPlayer)
    fun handleExtractionPlayerDeath(player: ServerPlayer)
    fun handleExtractionPlayerLogout(player: ServerPlayer)
    fun handleExtractionDogTagPickup(player: ServerPlayer, stack: ItemStack): Boolean
    fun useExtractionIntel(player: ServerPlayer, stack: ItemStack): Boolean
    fun handleExtractionPoiUse(
        player: ServerPlayer,
        blockEntity: ExtractionPoiBlockEntity,
        poiType: ExtractionPoiType,
        hand: InteractionHand,
    ): Boolean
    fun teleportPlayerToSpawn(player: ServerPlayer)
    fun shouldTeleportPlayerToSpawn(player: ServerPlayer): Boolean
    fun shouldCancelExtractionSpectatorInteraction(player: ServerPlayer): Boolean
    fun shouldCancelExtractionSpectatorTeleport(player: ServerPlayer): Boolean
    fun switchExtractionSpectatorTarget(player: ServerPlayer, direction: Int): Boolean
    fun finishGame(wonTeam: SvoTeam?)
}
