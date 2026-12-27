package ru.lavafrai.svogame.gameMod.common.map

import net.minecraft.server.level.ServerPlayer
import ru.lavafrai.svogame.gameMod.common.bounds.preparing
import ru.lavafrai.svogame.gameMod.common.map.network.MapFaction
import ru.lavafrai.svogame.gameMod.common.map.network.MapLimits
import ru.lavafrai.svogame.gameMod.common.map.network.MapRect
import ru.lavafrai.svogame.gameMod.common.map.network.SideLimits
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.shared.models.AABB
import ru.lavafrai.svogame.shared.models.match.GameModeIds

/** Project only allowed layers. No client request can change a player's clearance or side. */
internal class MapLimitProjection(state: GameServerState.InGame?, private val dimension: String) {
    private val game = state?.game
    private val preparing = state?.preparing() == true
    private val factions = when (game?.modeId) {
        GameModeIds.CTF -> linkedMapOf(TeamManager.ATTACK_TEAM_NAME to MapFaction.ATTACK,
            TeamManager.DEFENCE_TEAM_NAME to MapFaction.DEFENSE)
        GameModeIds.TRIGGER -> linkedMapOf("blue" to MapFaction.BLUE, "red" to MapFaction.RED,
            "green" to MapFaction.GREEN).filterKeys { id -> game.matchBootSpec?.roster?.sides?.any { it.id == id } == true }
        else -> emptyMap()
    }

    fun forViewer(player: ServerPlayer, side: String?, observing: Boolean): MapLimits? {
        val match = game ?: return null
        val map = match.mapInfo
        if (factions.isEmpty() || !map.bounds.sameDimension(dimension)) return null
        val selectable = observing || MapTeleportServer.operator(player)
        val own = factions[side]
        val mounted = player.mapVehicle() != null
        val y = player.y
        // A free camera may fly above the map. Show it full footprints, not an empty sky slice.
        fun project(boxes: List<AABB>, allowed: Boolean = false): List<MapRect> = boxes.mapNotNull { box ->
            if (box.sameDimension(dimension) && (observing || (allowed && mounted) ||
                    y >= box.minY && y < box.maxY + 1.0)) box.footprint() else null
        }.distinct()
        val rules = factions.mapNotNull { (id, faction) ->
            if (!selectable && faction != own) return@mapNotNull null
            val zones = map.zonesFor(id)
            SideLimits(faction,
                zones?.bounds?.takeIf { it.isNotEmpty() }?.let { project(it, true) },
                project(zones?.forbiddenZones.orEmpty()),
                zones?.preparationZones?.takeIf { preparing && it.isNotEmpty() }?.let { project(it, true) })
        }
        return MapLimits(match.gameId, map.bounds.footprint() ?: return null,
            project(map.forbiddenZones), rules, own, selectable, preparing)
    }

    private fun AABB.footprint(): MapRect? {
        val cap = EventMapBounds.WORLD_LIMIT.toLong()
        fun low(n: Long) = n.coerceIn(-cap, cap).toInt()
        fun high(n: Long) = n.coerceIn(-cap - 1, cap - 1).toInt() + 1
        val l = low(minX)
        val t = low(minZ)
        val r = high(maxX)
        val b = high(maxZ)
        return if (l < r && t < b) MapRect(l, t, r, b) else null
    }
}
