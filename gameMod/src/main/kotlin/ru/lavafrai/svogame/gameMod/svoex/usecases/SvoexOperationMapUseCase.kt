package ru.lavafrai.svogame.gameMod.svoex.usecases

import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.MapItem
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.svoex.indexed.SvoexIndexedBlockType
import ru.lavafrai.svogame.gameMod.svoex.definition.ExtractionMapBounds
import ru.lavafrai.svogame.gameMod.svoex.definition.ExtractionMapDefinitionService
import ru.lavafrai.svogame.gameMod.svoex.definition.ExtractionPoiDefinition
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionMatchState
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionPlayerStatus
import ru.lavafrai.svogame.gameMod.svoex.model.extractionState
import java.util.UUID

/** Owns SVOEX operation map content, refreshes and intel reveal rules. */
class SvoexOperationMapUseCase(
    private val server: MinecraftServer,
    private val logger: Logger,
    private val operationMapItem: () -> Item,
    private val updateExtractionState: ((ExtractionMatchState) -> ExtractionMatchState) -> Unit,
) {
    fun allPoiIds(extraction: ExtractionMatchState): Set<String> {
        return extraction.mapDefinition?.pois?.map { it.id }?.toSet() ?: emptySet()
    }

    fun initialKnowledge(extraction: ExtractionMatchState): Set<String> {
        return extraction.mapDefinition
            ?.pois
            ?.filter { poi -> poi.type != SvoexIndexedBlockType.LOOT_CONTAINER.id }
            ?.map { it.id }
            ?.toSet()
            ?: emptySet()
    }

    fun createStack(
        player: ServerPlayer,
        squadId: String?,
        knownPois: Set<String>,
        extraction: ExtractionMatchState,
    ): ItemStack {
        val definition = extraction.mapDefinition
        val bounds = definition?.bounds
        val centerX = bounds?.let { (it.minX + it.maxX) / 2L }?.toInt() ?: player.blockPosition().x
        val centerZ = bounds?.let { (it.minZ + it.maxZ) / 2L }?.toInt() ?: player.blockPosition().z
        val scale = bounds?.let(::operationMapScale) ?: 2
        val backingMap = MapItem.create(player.serverLevel(), centerX, centerZ, scale.toByte(), false, false)
        val backingMapId = MapItem.getMapId(backingMap)
            ?: error("Vanilla map creation did not produce a map id")

        val stack = ItemStack(operationMapItem())
        stack.setHoverName(Component.literal("SVOEX Operation Map"))
        val tag = stack.getOrCreateTag()
        tag.putInt("map", backingMapId)
        tag.putString("svoexItem", "operation_map")
        tag.putString("matchSeed", extraction.matchSeed.toString())
        tag.putString("squadId", squadId ?: "")
        tag.putString("knownPois", knownPois.sorted().joinToString(","))
        bounds?.let { mapBounds ->
            tag.putString("bounds", "${mapBounds.minX},${mapBounds.minY},${mapBounds.minZ}..${mapBounds.maxX},${mapBounds.maxY},${mapBounds.maxZ}")
        }
        tag.putString("markers", operationMapMarkers(knownPois, extraction))
        logger.info("[SVOEX] Operation map created mapId=${definition?.mapId ?: "-"} backingMapId=$backingMapId scale=$scale bounds=$bounds player=${player.uuid} markers=${knownPois.size}")
        return stack
    }

    fun refreshForPlayer(player: ServerPlayer, extraction: ExtractionMatchState) {
        val squadId = squadIdOf(player.uuid, extraction)
        val knownPois = squadId?.let { extraction.squadKnowledge[it] ?: initialKnowledge(extraction) } ?: emptySet()
        if (replaceOperationMaps(player, squadId, knownPois, extraction)) {
            logger.info("[SVOEX] Operation map refreshed player=${player.uuid} squad=${squadId ?: "-"} knownPois=${knownPois.size}")
        }
    }

    fun refreshForSquad(squadId: String, extraction: ExtractionMatchState) {
        val knownPois = extraction.squadKnowledge[squadId] ?: initialKnowledge(extraction)
        squadOnlinePlayers(squadId, extraction).forEach { player ->
            if (replaceOperationMaps(player, squadId, knownPois, extraction)) {
                player.displayClientMessage(Component.literal("[SVOEX] Operation map updated."), true)
            }
        }
    }

    fun refreshAllSquads(extraction: ExtractionMatchState) {
        extraction.roster.sides
            .map { side -> side.squadId ?: side.id }
            .forEach { squadId -> refreshForSquad(squadId, extraction) }
    }

    fun useIntel(player: ServerPlayer, stack: ItemStack, current: GameServerState.InGame?): Boolean {
        val extraction = current?.extractionState ?: return false
        val squadId = squadIdOf(player.uuid, extraction)
        if (squadId == null) {
            player.sendSystemMessage(Component.literal("[SVOEX] Intel can only be used by a squad member."))
            return false
        }

        val status = extraction.playerStatuses[player.uuid.toString()] ?: ExtractionPlayerStatus.ALIVE
        if (status != ExtractionPlayerStatus.ALIVE) {
            player.sendSystemMessage(Component.literal("[SVOEX] Eliminated players cannot use intel."))
            logger.info("[SVOEX] Intel rejected reason=player_not_alive player=${player.uuid} status=$status")
            return false
        }

        val revealRule = stack.tag?.getString("svoexReveal")?.ifBlank { null } ?: "random"
        val allowedRules = setOf("random", "loot", "revive", "bounty", "extraction", "all")
        if (revealRule.lowercase() !in allowedRules) {
            player.sendSystemMessage(Component.literal("[SVOEX] Unknown intel reveal rule."))
            logger.info("[SVOEX] Intel rejected reason=unknown_reveal_rule rule=$revealRule player=${player.uuid}")
            return false
        }

        val known = extraction.squadKnowledge[squadId] ?: emptySet()
        val toReveal = intelRevealCandidates(extraction, revealRule)
            .filter { it !in known }
            .sorted()
            .take(3)
        if (toReveal.isEmpty()) {
            player.sendSystemMessage(Component.literal("[SVOEX] Intel did not reveal new POI."))
            logger.info("[SVOEX] Intel used player=${player.uuid} squad=$squadId rule=$revealRule reveals=0")
            return true
        }

        var refreshedState: ExtractionMatchState? = null
        updateExtractionState { currentState ->
            val merged = (currentState.squadKnowledge[squadId] ?: emptySet()) + toReveal
            currentState.copy(squadKnowledge = currentState.squadKnowledge + (squadId to merged))
                .also { refreshedState = it }
        }
        refreshedState?.let { refreshForSquad(squadId, it) }
        player.sendSystemMessage(Component.literal("[SVOEX] Intel revealed ${toReveal.size} POI."))
        logger.info("[SVOEX] Intel used player=${player.uuid} squad=$squadId rule=$revealRule reveals=${toReveal.joinToString(",")}")
        logger.info("[SVOEX] Squad knowledge updated squad=$squadId knownPois=${known.size + toReveal.size}")
        return true
    }

    private fun replaceOperationMaps(
        player: ServerPlayer,
        squadId: String?,
        knownPois: Set<String>,
        extraction: ExtractionMatchState,
    ): Boolean {
        var replaced = false
        for (slot in 0 until player.inventory.containerSize) {
            val stack = player.inventory.getItem(slot)
            if (!isOperationMap(stack)) continue
            player.inventory.setItem(slot, createStack(player, squadId, knownPois, extraction))
            replaced = true
        }
        if (replaced) {
            player.inventory.setChanged()
        }
        return replaced
    }

    private fun operationMapScale(bounds: ExtractionMapBounds): Int {
        val longestSide = maxOf(bounds.maxX - bounds.minX + 1L, bounds.maxZ - bounds.minZ + 1L)
        return (0..4).firstOrNull { scale -> 128L * (1L shl scale) >= longestSide * 2L } ?: 4
    }

    private fun operationMapMarkers(knownPois: Set<String>, extraction: ExtractionMatchState): String {
        return extraction.mapDefinition
            ?.pois
            ?.filter { poi -> poi.id in knownPois || poi.id in extraction.expectedExtractionZones || poi.id in extraction.activeExtractionZones }
            ?.sortedWith(compareBy<ExtractionPoiDefinition> { it.type }.thenBy { it.id })
            ?.joinToString(";") { poi ->
                val markerType = when (poi.id) {
                    in extraction.activeExtractionZones -> "active_extraction"
                    in extraction.expectedExtractionZones -> "expected_extraction"
                    else -> poi.type
                }
                "${poi.id}|$markerType|${poi.pos.x}|${poi.pos.z}"
            }
            ?: ""
    }

    private fun intelRevealCandidates(extraction: ExtractionMatchState, revealRule: String): List<String> {
        val pois = extraction.mapDefinition?.pois ?: return emptyList()
        return when (revealRule.lowercase()) {
            "loot" -> pois.filter { it.type == SvoexIndexedBlockType.LOOT_CONTAINER.id }
            "revive" -> pois.filter { it.type == SvoexIndexedBlockType.REVIVE_BEACON.id }
            "bounty" -> pois.filter { it.type == SvoexIndexedBlockType.BOUNTY_TERMINAL.id }
            "extraction" -> pois.filter { it.type == ExtractionMapDefinitionService.RUNTIME_EXTRACTION_ZONE || it.type == SvoexIndexedBlockType.EXTRACTION_ZONE_MARKER.id }
            "all" -> pois
            else -> pois.filter { it.type == SvoexIndexedBlockType.LOOT_CONTAINER.id }
        }.map { it.id }
    }

    private fun squadOnlinePlayers(squadId: String, extraction: ExtractionMatchState): List<ServerPlayer> {
        val side = extraction.roster.sides.firstOrNull { (it.squadId ?: it.id) == squadId } ?: return emptyList()
        return side.players
            .filter { playerId -> (extraction.playerStatuses[playerId.uuid.toString()] ?: ExtractionPlayerStatus.ALIVE) == ExtractionPlayerStatus.ALIVE }
            .mapNotNull { playerId -> server.playerList.getPlayer(playerId.uuid) }
    }

    private fun squadIdOf(playerUuid: UUID, extraction: ExtractionMatchState): String? {
        return extraction.roster.sides
            .firstOrNull { side -> side.players.any { it.uuid == playerUuid } }
            ?.let { side -> side.squadId ?: side.id }
    }

    private fun isOperationMap(stack: ItemStack): Boolean {
        return stack.item == operationMapItem() && stack.tag?.getString("svoexItem") == "operation_map"
    }
}
