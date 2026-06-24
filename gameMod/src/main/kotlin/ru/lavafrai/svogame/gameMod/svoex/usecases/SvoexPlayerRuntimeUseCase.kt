package ru.lavafrai.svogame.gameMod.svoex.usecases

import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.item.ItemStack
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.svoex.authoring.ExtractionPoiBlockEntity
import ru.lavafrai.svogame.gameMod.svoex.authoring.ExtractionPoiType
import ru.lavafrai.svogame.gameMod.svoex.model.extractionState
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame

/** Player-facing SVOEX actions, guarded by the current extraction match state. */
class SvoexPlayerRuntimeUseCase(
    private val state: () -> GameServerState,
    private val lifecycle: SvoexPlayerLifecycleUseCase,
    private val operationMaps: SvoexOperationMapUseCase,
    private val poi: SvoexPoiUseCase,
    private val spawn: SvoexSpawnUseCase,
    private val spectator: SvoexSpectatorUseCase,
) {
    fun prepare(player: ServerPlayer): Boolean {
        val extraction = currentExtraction() ?: return false
        lifecycle.prepare(player, extraction)
        return true
    }

    fun onJoin(player: ServerPlayer) = lifecycle.handleJoin(player)
    fun onDeath(player: ServerPlayer) = lifecycle.handleDeath(player)
    fun onLogout(player: ServerPlayer) = lifecycle.handleLogout(player)

    fun useIntel(player: ServerPlayer, stack: ItemStack): Boolean =
        operationMaps.useIntel(player, stack, state() as? GameServerState.InGame)

    fun pickUpDogTag(player: ServerPlayer, stack: ItemStack): Boolean =
        poi.handleDogTagPickup(player, stack)

    fun usePoi(
        player: ServerPlayer,
        blockEntity: ExtractionPoiBlockEntity,
        poiType: ExtractionPoiType,
        hand: InteractionHand,
    ): Boolean = poi.handlePoiUse(player, blockEntity, poiType, hand)

    fun teleportToSpawn(player: ServerPlayer, game: OngoingGame): Boolean {
        val extraction = currentExtraction() ?: return false
        spawn.teleportPlayerToSpawn(player, extraction, game)
        return true
    }

    fun shouldTeleportToSpawn(player: ServerPlayer): Boolean =
        currentExtraction()?.let { spawn.shouldTeleportPlayerToSpawn(player, it) } ?: true

    fun shouldCancelSpectatorInteraction(player: ServerPlayer): Boolean =
        currentExtraction()?.let { spectator.shouldCancelInteraction(player, it) } ?: false

    fun shouldCancelSpectatorTeleport(player: ServerPlayer): Boolean =
        currentExtraction()?.let { spectator.shouldCancelTeleport(player, it) } ?: false

    fun switchSpectatorTarget(player: ServerPlayer, direction: Int): Boolean =
        currentExtraction()?.let { spectator.switchTarget(player, direction, it) } ?: false

    private fun currentExtraction() =
        (state() as? GameServerState.InGame)?.extractionState
}
