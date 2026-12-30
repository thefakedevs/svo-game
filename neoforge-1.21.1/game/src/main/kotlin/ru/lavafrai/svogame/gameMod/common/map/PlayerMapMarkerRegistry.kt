package ru.lavafrai.svogame.gameMod.common.map

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity

import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.Util
import net.neoforged.fml.ModList
import ru.lavafrai.svogame.gameMod.common.config.MapMarkerSettings
import ru.lavafrai.svogame.gameMod.common.map.network.MapMarkerDto
import ru.lavafrai.svogame.gameMod.common.map.network.RemovePlayerMapMarkerC2SPacket
import ru.lavafrai.svogame.gameMod.common.map.network.SetPlayerMapMarkerC2SPacket
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.gameMod.shared.api.SvoTeamAssignment
import ru.lavafrai.svogame.gameMod.shared.api.SvoTeamResolver
import ru.lavafrai.svogame.gameMod.shared.modes.GameModeRegistry
import ru.lavafrai.svogame.gameMod.shared.api.ModeMapLayer
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import team.creative.playerrevive.server.PlayerReviveServer
import java.util.UUID

internal class MapMatch private constructor(val state: GameServerState.InGame?) {
    val mode = state?.game?.modeId?.value ?: SvoTeamResolver.DEFAULT_MODE
    val gameId = state?.game?.gameId
    val layer = state?.let { GameModeRegistry.get(it.game.modeId)?.mapLayer } ?: ModeMapLayer.Empty

    fun membership(player: ServerPlayer, metadata: CommonMapMetadata): SvoTeamAssignment? {
        if (!player.isAlive || player.isRemoved) return null
        if (player.level().dimension().location().toString() != metadata.dimension) return null
        if (SvoTeamResolver.hasObserverAccess(player)) return SvoTeamAssignment.OBSERVER
        if (!layer.canView(player)) return null
        return SvoTeamResolver.resolve(player, mode).takeUnless { it.observer }
    }

    fun bases(dimension: String): Map<String, MapMarkerDto> {
        val game = state?.game ?: return emptyMap()
        val map = game.mapInfo
        val spawns = when (game.modeId) {
            GameModeIds.TRIGGER -> game.matchBootSpec?.roster?.sides.orEmpty().mapNotNull { side ->
                map.trigger?.spawns?.get(side.id)?.let { side.id to it }
            }
            GameModeIds.CTF -> listOf(TeamManager.ATTACK_TEAM_NAME to map.attackRespawn,
                TeamManager.DEFENCE_TEAM_NAME to map.defenseRespawn)
            else -> emptyList()
        }
        return buildMap {
            for ((side, spawn) in spawns) {
                if (!map.bounds.containsBlock(dimension, spawn.x, spawn.y, spawn.z) ||
                    !map.bounds.sameDimension(spawn.dimension)) continue
                val name = when (side) {
                    TeamManager.ATTACK_TEAM_NAME -> "attack"
                    TeamManager.DEFENCE_TEAM_NAME -> "defense"
                    else -> side
                }
                val id = UUID.nameUUIDFromBytes("svocraft:base:${game.gameId}:$side".toByteArray())
                put(side, MapMarkerDto(CommonMapMarkerType.BASE, id, "svocraft.map.limits.base.$name",
                    spawn.x.toDouble(), spawn.y.toDouble(), spawn.z.toDouble(), true, side = mapSide(side)))
            }
        }
    }

    companion object {
        fun current(server: MinecraftServer) = MapMatch(SvoTeamResolver.activeMatch(server))
    }
}

private fun mapSide(side: String?, fallback: MapUnitSide = MapUnitSide.FRIENDLY): MapUnitSide = when (side) {
    "red", TeamManager.ATTACK_TEAM_NAME -> MapUnitSide.RED
    "blue", TeamManager.DEFENCE_TEAM_NAME -> MapUnitSide.BLUE
    "green" -> MapUnitSide.GREEN
    else -> fallback
}

/** Server-owned pins, independent of whether the owner still has the map screen open. */
class PlayerMapPins(
    settings: MapMarkerSettings = MapMarkerSettings(),
    private val clock: () -> Long = Util::getMillis,
) {
    private val timing = settings.validated()
    private val playerRevive = ModList.get().isLoaded("playerrevive")
    private data class Pin(val team: String?, val marker: MapMarkerDto) {
        val expiresAtMillis = requireNotNull(marker.lifetime).expiresAtMillis
    }
    private val pins = linkedMapOf<UUID, Pin>()
    private val lastPlacement = mutableMapOf<UUID, Int>()
    val isEmpty: Boolean get() = pins.isEmpty()

    fun set(
        player: ServerPlayer,
        packet: SetPlayerMapMarkerC2SPacket,
        metadata: CommonMapMetadata,
        policy: CommonMapPolicy,
    ): Boolean {
        if (!policy.allowMarkers || packet.mapId != metadata.mapId) return false
        val bounds = metadata.bounds
        if (!packet.x.isFinite() || !packet.z.isFinite() ||
            packet.x < bounds.minX || packet.x >= bounds.maxX ||
            packet.z < bounds.minZ || packet.z >= bounds.maxZ) return false
        val membership = MapMatch.current(player.server).membership(player, metadata) ?: return false
        if (membership.observer) return false
        val now = player.server.tickCount
        val last = lastPlacement[player.uuid]
        if (last != null && now - last < 5) return false
        lastPlacement[player.uuid] = now
        // The only owner data are those of the authenticated sender.
        pins[player.uuid] = Pin(
            membership.teamId,
            MapMarkerDto(
                CommonMapMarkerType.PLAYER_MARKER, UUID.randomUUID(), player.scoreboardName,
                packet.x, player.y, packet.z, true, player.uuid,
                MapPinLifetime(
                    expiresAtMillis = clock() + timing.lifetimeSeconds * 1000L,
                    fadeMillis = (timing.lifetimeSeconds - timing.fadeStartSeconds) * 1000L,
                ),
                side = mapSide(membership.teamId),
            ),
        )
        return true
    }

    fun remove(player: ServerPlayer): Boolean = pins.remove(player.uuid) != null

    fun clearPlayer(id: UUID) {
        pins.remove(id)
        lastPlacement.remove(id)
    }

    fun clear() {
        pins.clear()
        lastPlacement.clear()
    }

    /** Group once per update so one player's marker can never enter a different team's packet. */
    fun snapshot(
        server: MinecraftServer,
        players: Collection<ServerPlayer>,
        metadata: CommonMapMetadata,
        policy: CommonMapPolicy,
    ): MapMarkerView = snapshot(server, players, metadata, policy, MapMatch.current(server), includeMap = true)

    internal fun snapshot(
        server: MinecraftServer,
        players: Collection<ServerPlayer>,
        metadata: CommonMapMetadata,
        policy: CommonMapPolicy,
        match: MapMatch,
        includeMap: Boolean,
    ): MapMarkerView {
        val sides = mutableMapOf<UUID, String?>()
        val observers = mutableSetOf<UUID>()
        if (!policy.allowMarkers) pins.clear()
        for (player in players) {
            if (player.server !== server) continue
            val membership = match.membership(player, metadata) ?: continue
            if (membership.observer) observers.add(player.uuid)
            else sides[player.uuid] = membership.teamId
        }
        val byTeam = mutableMapOf<String, MutableMap<UUID, MapMarkerDto>>()
        val overview = mutableMapOf<UUID, MapMarkerDto>()
        val woundedByTeam = mutableMapOf<String, MutableList<MapMarkerDto>>()
        if (policy.showTeammates || (includeMap && observers.isNotEmpty())) {
            val vehicles = linkedMapOf<VehicleEntity, MutableList<ServerPlayer>>()
            for (player in players) {
                if (player.server !== server) continue
                val side = sides[player.uuid] ?: continue
                val wounded = playerRevive && PlayerReviveServer.isBleeding(player)
                // With every tablet closed the compass needs no units, seats, crews or bases.
                if (!includeMap && !wounded) continue
                val vehicle = if (wounded) null else player.mapVehicle()
                if (vehicle != null) {
                    vehicles.getOrPut(vehicle) { mutableListOf() }.add(player)
                    continue
                }
                val id = UUID.nameUUIDFromBytes("svocraft:teammate:${player.uuid}".toByteArray())
                val type = if (wounded) CommonMapMarkerType.WOUNDED else CommonMapMarkerType.TEAMMATE
                val marker = MapMarkerDto(type, id, player.scoreboardName,
                    player.x, player.y, player.z, true, player.uuid, side = mapSide(side))
                if (wounded && policy.showTeammates) woundedByTeam.getOrPut(side) { mutableListOf() }.add(marker)
                if (!includeMap) continue
                if (policy.showTeammates) byTeam.getOrPut(side) { mutableMapOf() }[marker.id] = marker
                if (observers.isNotEmpty()) overview[id] = marker.copy(side = mapSide(side, MapUnitSide.OTHER))
            }
            for ((vehicle, passengers) in vehicles) {
                // Filter on the server before serializing names. Neither occupied seat numbers
                // nor the number of opposing passengers should leak through a mixed vehicle.
                val ordered = passengers.sortedWith(compareBy<ServerPlayer> {
                    vehicle.getSeatIndex(it).takeIf { seat -> seat >= 0 } ?: Int.MAX_VALUE
                }.thenBy { it.scoreboardName })
                fun unit(crew: List<ServerPlayer>, side: MapUnitSide) = MapMarkerDto(
                    CommonMapMarkerType.VEHICLE, vehicle.uuid, vehicle.type.descriptionId,
                    vehicle.x, vehicle.y, vehicle.z, true, side = side,
                    crew = crew.take(MapMarkerDto.MAX_CREW).map { it.scoreboardName },
                )
                if (policy.showTeammates) {
                    for ((side, members) in ordered.groupBy { sides.getValue(it.uuid)!! }) {
                        byTeam.getOrPut(side) { mutableMapOf() }[vehicle.uuid] = unit(members, mapSide(side))
                    }
                }
                if (observers.isNotEmpty()) {
                    val lead = ordered.firstOrNull { it === vehicle.firstPassenger } ?: ordered.first()
                    overview[vehicle.uuid] = unit(ordered, mapSide(sides.getValue(lead.uuid), MapUnitSide.OTHER))
                }
            }
        }
        // Never move an old pin to a new squad, or let a stale pin reappear on rejoin.
        val now = clock()
        pins.entries.removeIf { (owner, pin) ->
            owner !in sides || pin.team != sides[owner] || now >= pin.expiresAtMillis
        }
        if (includeMap && policy.syncTeamMarkers) {
            for (pin in pins.values) {
                if (pin.team == null) continue
                byTeam.getOrPut(pin.team) { mutableMapOf() }[pin.marker.id] = pin.marker
            }
        }
        return MapMarkerView(sides, byTeam.mapValues { it.value.values }, pins.mapValues { it.value.marker },
            observers, overview.values.toList(), if (includeMap) match.bases(metadata.dimension) else emptyMap(),
            policy.syncTeamMarkers, woundedByTeam)
    }
}

class MapMarkerView internal constructor(
    private val sides: Map<UUID, String?>,
    private val shared: Map<String, Collection<MapMarkerDto>>,
    private val personal: Map<UUID, MapMarkerDto>,
    private val observers: Set<UUID>,
    private val overview: List<MapMarkerDto>,
    private val bases: Map<String, MapMarkerDto>,
    private val syncTeamMarkers: Boolean,
    private val woundedByTeam: Map<String, List<MapMarkerDto>>,
) : MapMarkerProvider {
    fun observing(player: ServerPlayer) = player.uuid in observers
    internal fun sideOf(player: ServerPlayer) = sides[player.uuid]
    internal fun participating(player: ServerPlayer) = player.uuid in sides
    internal fun ownPin(player: ServerPlayer) = personal[player.uuid]
    internal fun woundedFor(player: ServerPlayer) = woundedByTeam[sideOf(player)].orEmpty()

    override fun markersFor(player: ServerPlayer): List<MapMarkerDto> = buildList {
        if (observing(player)) {
            addAll(bases.values)
            addAll(overview)
            return@buildList
        }
        val side = sides[player.uuid]
        if (side != null) {
            bases.forEach { (owner, marker) -> if (owner != side) add(marker) }
            shared[side]?.forEach { marker ->
                val isUnit = marker.type == CommonMapMarkerType.TEAMMATE || marker.type == CommonMapMarkerType.WOUNDED
                if (!isUnit || marker.ownerUuid != player.uuid) add(marker)
            }
        }
        if (side == null || !syncTeamMarkers) ownPin(player)?.let(::add)
    }
}

object PlayerMapMarkerRegistry {
    internal var pins = PlayerMapPins()
        private set

    internal fun configure(settings: MapMarkerSettings) {
        pins = PlayerMapPins(settings)
    }

    fun handleSet(player: ServerPlayer, packet: SetPlayerMapMarkerC2SPacket) {
        if (!CommonMapServerState.canUseMap(player, packet.mapId)) return
        val server = player.server
        if (pins.set(player, packet, CommonMapServerState.metadata(server), CommonMapGameRules.policy(server))) {
            CommonMapServerState.markersChanged()
        }
    }

    fun handleRemove(player: ServerPlayer, packet: RemovePlayerMapMarkerC2SPacket) {
        if (!CommonMapServerState.canUseMap(player, packet.mapId)) return
        if (pins.remove(player)) CommonMapServerState.markersChanged()
    }
}

