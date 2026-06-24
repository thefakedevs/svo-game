package ru.lavafrai.svogame.gameMod.svoex.usecases

import net.minecraft.server.level.ServerPlayer
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.svoex.authoring.ExtractionPoiBlockEntity
import ru.lavafrai.svogame.gameMod.svoex.model.extractionState

/** Development-only SVOEX actions kept out of bootstrap lifecycle orchestration. */
class SvoexDevelopmentUseCase(
    private val isSingleplayerDevelopment: () -> Boolean,
    private val currentState: () -> GameServerState,
    private val operationMaps: SvoexOperationMapUseCase,
    private val kits: SvoexKitUseCase,
    private val world: SvoexWorldUseCase,
    private val squadIdForPlayer: (ServerPlayer) -> String?,
) {
    fun giveOperationMap(player: ServerPlayer): Result<Int> {
        if (!isSingleplayerDevelopment()) {
            return Result.failure(IllegalStateException("Local operation maps are only available in singleplayer development"))
        }
        val extraction = (currentState() as? GameServerState.InGame)?.extractionState
            ?: return Result.failure(IllegalStateException("Start a local SVOEX match first"))
        val knownPois = operationMaps.allPoiIds(extraction)
        kits.giveMandatoryItem(player, operationMaps.createStack(player, squadIdForPlayer(player), knownPois, extraction))
        return Result.success(knownPois.size)
    }

    fun registerRuntimePoi(blockEntity: ExtractionPoiBlockEntity) {
        if (isSingleplayerDevelopment()) world.registerRuntimePoi(blockEntity)
    }
}
