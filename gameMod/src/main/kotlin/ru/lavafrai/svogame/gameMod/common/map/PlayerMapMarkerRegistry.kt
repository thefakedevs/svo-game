package ru.lavafrai.svogame.gameMod.common.map

import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import ru.lavafrai.svogame.gameMod.common.map.network.MapMarkerDto
import ru.lavafrai.svogame.gameMod.common.map.network.RemovePlayerMapMarkerC2SPacket
import ru.lavafrai.svogame.gameMod.common.map.network.SetPlayerMapMarkerC2SPacket
import java.util.UUID

data class PlayerMapMarker(
    val ownerUuid: UUID,
    val ownerName: String,
    val x: Double,
    val y: Double,
    val z: Double,
    val updatedAtTick: Long,
)

object PlayerMapMarkerRegistry : MapMarkerProvider {
    private val markersByOwner: MutableMap<UUID, PlayerMapMarker> = linkedMapOf()
    private val lastPacketTickByOwner: MutableMap<UUID, Long> = hashMapOf()

    fun handleSet(player: ServerPlayer, packet: SetPlayerMapMarkerC2SPacket) {
        if (!consumePacketBudget(player)) return
        if (!CommonMapServerState.canUseMap(player, packet.mapId)) return
        if (!packet.x.isFinite() || !packet.z.isFinite()) return

        val metadata = CommonMapServerState.metadata(player.server)
        val bounds = metadata.bounds
        if (packet.x !in bounds.minX.toDouble()..bounds.maxX.toDouble()) return
        if (packet.z !in bounds.minZ.toDouble()..bounds.maxZ.toDouble()) return

        markersByOwner[player.uuid] = PlayerMapMarker(
            ownerUuid = player.uuid,
            ownerName = player.name.string,
            x = packet.x,
            y = player.y,
            z = packet.z,
            updatedAtTick = player.server.overworld().gameTime,
        )
        CommonMapServerState.refreshMarkersForAll(player.server, force = true)
    }

    fun handleRemove(player: ServerPlayer, packet: RemovePlayerMapMarkerC2SPacket) {
        if (!consumePacketBudget(player)) return
        if (!CommonMapServerState.canUseMap(player, packet.mapId)) return
        if (markersByOwner.remove(player.uuid) != null) {
            CommonMapServerState.refreshMarkersForAll(player.server, force = true)
        }
    }

    fun clearPlayer(server: MinecraftServer, ownerUuid: UUID) {
        lastPacketTickByOwner.remove(ownerUuid)
        if (markersByOwner.remove(ownerUuid) != null) {
            CommonMapServerState.refreshMarkersForAll(server, force = true)
        }
    }

    fun clearAll() {
        markersByOwner.clear()
        lastPacketTickByOwner.clear()
    }

    override fun markersFor(player: ServerPlayer): List<MapMarkerDto> {
        val syncTeam = player.server.overworld().gameRules
            .getBoolean(CommonMapGameRules.SYNC_TEAM_MAP_MARKERS)
        val playerTeamName = teamName(player)

        return markersByOwner.values
            .filter { marker ->
                marker.ownerUuid == player.uuid || (
                    syncTeam &&
                        playerTeamName != null &&
                        teamName(player.server.playerList.getPlayer(marker.ownerUuid)) == playerTeamName
                    )
            }
            .map { marker -> marker.toDto() }
    }

    private fun PlayerMapMarker.toDto(): MapMarkerDto = MapMarkerDto(
        type = CommonMapMarkerType.PLAYER_MARKER,
        id = ownerUuid,
        name = ownerName,
        x = x,
        y = y,
        z = z,
        active = true,
        ownerUuid = ownerUuid,
    )

    private fun consumePacketBudget(player: ServerPlayer): Boolean {
        val now = player.server.overworld().gameTime
        val last = lastPacketTickByOwner[player.uuid]
        if (last != null && now - last < MIN_PACKET_INTERVAL_TICKS) return false
        lastPacketTickByOwner[player.uuid] = now
        return true
    }

    private fun teamName(player: ServerPlayer?): String? =
        player?.scoreboard?.getPlayersTeam(player.scoreboardName)?.name

    private const val MIN_PACKET_INTERVAL_TICKS = 5L
}
