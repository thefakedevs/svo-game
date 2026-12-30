package ru.lavafrai.svogame.gameMod.common.map

import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import ru.lavafrai.svogame.gameMod.common.map.network.CommonMapNetwork
import ru.lavafrai.svogame.gameMod.common.map.network.MapMarkersS2CPacket
import ru.lavafrai.svogame.gameMod.common.map.network.MapLimitsPacket
import ru.lavafrai.svogame.gameMod.common.map.network.MapMarkerDto
import ru.lavafrai.svogame.gameMod.common.map.network.MapImageTransfers
import ru.lavafrai.svogame.gameMod.common.map.network.MapHotkeyPacket
import ru.lavafrai.svogame.gameMod.common.map.network.MapHotkeyDeniedPacket
import java.util.UUID

/** Map subscriptions and pins are confined to the logical server thread. */
object CommonMapServerState {
    private enum class Access { ITEM, COMMAND, HOTKEY }
    private class Session(val access: Access) {
        var teleport: Long = 0L
        var lastPacket: MapMarkersS2CPacket? = null
        var limits: MapLimitsPacket? = null
        var sentHash: String? = null
        var pendingHash: String? = null
    }

    private val sessions = mutableMapOf<UUID, Session>()
    private val lastHotkey = mutableMapOf<UUID, Int>()
    private val lastImage = mutableMapOf<UUID, Pair<String, Int>>()
    private val pins get() = PlayerMapMarkerRegistry.pins
    private var lastMatch: UUID? = null
    private var dirty = false

    fun metadata(server: MinecraftServer): CommonMapMetadata =
        CommonMapStorage.loadForClient(server) ?: CommonMapMetadata.fallback()

    fun open(player: ServerPlayer, requireHeldItem: Boolean = true) =
        open(player, if (requireHeldItem) Access.ITEM else Access.COMMAND)

    private fun hotkeyEnabled(server: MinecraftServer, match: MapMatch) =
        match.state != null && server.overworld().gameRules.getBoolean(CommonMapGameRules.MAP_HOTKEY)

    internal fun quickPinAllowed(player: ServerPlayer, match: MapMatch) =
        hotkeyEnabled(player.server, match) || player.mainHandItem.item is CommonMapItem ||
            player.offhandItem.item is CommonMapItem

    fun openByHotkey(player: ServerPlayer) {
        val server = player.server
        val last = lastHotkey[player.uuid]
        if (last != null && server.tickCount - last < 5) {
            MapHotkeyDeniedPacket.deny(player)
            return
        }
        lastHotkey[player.uuid] = server.tickCount
        if (!hotkeyEnabled(server, MapMatch.current(server))) {
            player.displayClientMessage(Component.translatable("svocraft.map.hotkey_disabled"), true)
            MapHotkeyDeniedPacket.deny(player)
            return
        }
        if (!open(player, Access.HOTKEY)) MapHotkeyDeniedPacket.deny(player)
    }

    private fun open(player: ServerPlayer, access: Access): Boolean {
        val server = player.server
        val metadata = metadata(server)
        val session = Session(access)
        if (!eligible(player, session, metadata, MapMatch.current(server))) {
            player.displayClientMessage(Component.literal("Карта недоступна в этом измерении или состоянии игрока"), true)
            return false
        }
        close(player)
        sessions[player.uuid] = session
        CommonMapNetwork.sendDefinition(player, metadata.toPacket())
        refresh(server, only = player)
        CommonMapNetwork.sendOpenToPlayer(player, access == Access.HOTKEY)
        session.teleport = MapTeleportServer.sync(player, metadata, session.teleport)
        return true
    }

    fun close(player: ServerPlayer) {
        MapImageTransfers.cancel(player)
        sessions.remove(player.uuid)?.let { MapTeleportServer.revoke(player, it.teleport) }
    }

    internal fun canTeleport(player: ServerPlayer, id: Long): Boolean {
        val session = sessions[player.uuid] ?: return false
        if (id == 0L || id != session.teleport) return false
        val map = metadata(player.server)
        val match = MapMatch.current(player.server)
        return match.gameId == lastMatch && map.imageHash.isNotBlank() && eligible(player, session, map, match)
    }

    private fun eligible(
        player: ServerPlayer,
        session: Session,
        metadata: CommonMapMetadata,
        match: MapMatch,
    ): Boolean = match.membership(player, metadata) != null && when (session.access) {
        Access.ITEM -> player.mainHandItem.item is CommonMapItem || player.offhandItem.item is CommonMapItem
        Access.COMMAND -> true
        Access.HOTKEY -> hotkeyEnabled(player.server, match)
    }

    fun canUseMap(player: ServerPlayer, mapId: String): Boolean {
        val session = sessions[player.uuid] ?: return false
        val metadata = metadata(player.server)
        return metadata.mapId == mapId && eligible(player, session, metadata, MapMatch.current(player.server))
    }

    /** At most one transfer per open map and hash. Reopening cannot bypass the cooldown. */
    fun requestImage(player: ServerPlayer, mapId: String, imageHash: String) {
        if (imageHash.isEmpty() || !canUseMap(player, mapId)) return
        val session = sessions[player.uuid] ?: return
        val metadata = metadata(player.server)
        if (imageHash != metadata.imageHash || imageHash == session.sentHash) return
        session.pendingHash = imageHash
        sendPendingImage(player, metadata, session)
    }

    private fun sendPendingImage(player: ServerPlayer, metadata: CommonMapMetadata, session: Session) {
        val hash = session.pendingHash ?: return
        if (hash != metadata.imageHash) {
            session.pendingHash = null
            return
        }
        val tick = player.server.tickCount
        val previous = lastImage[player.uuid]
        if (previous != null && previous.first == hash && tick - previous.second < 100) return
        session.pendingHash = null
        lastImage[player.uuid] = hash to tick
        session.sentHash = hash
        CommonMapStorage.imageBytesAsync(player.server, metadata).thenAcceptAsync({ bytes ->
            if (sessions[player.uuid] === session && bytes != null &&
                session.sentHash == hash && this.metadata(player.server) == metadata &&
                canUseMap(player, metadata.mapId)) {
                MapImageTransfers.enqueue(player, metadata.mapId, hash, bytes)
            }
        }, player.server)
    }

    /** A completed render replaces both the bounds and the coordinate space for old pins. */
    fun invalidate(server: MinecraftServer) {
        MapImageTransfers.clear()
        pins.clear()
        if (sessions.isEmpty()) return
        val metadata = metadata(server)
        val match = MapMatch.current(server)
        for ((id, session) in sessions) {
            val player = server.playerList.getPlayer(id) ?: continue
            if (!eligible(player, session, metadata, match)) continue
            MapTeleportServer.revoke(player, session.teleport)
            session.teleport = 0L
            session.sentHash = null
            session.pendingHash = null
            CommonMapNetwork.sendDefinition(player, metadata.toPacket())
        }
        refreshMarkersForAll(server, force = true)
    }

    fun clearPlayer(player: ServerPlayer) {
        close(player)
        CompassServer.clearPlayer(player.uuid)
        MapTeleportServer.forget(player.uuid)
        lastImage.remove(player.uuid)
        lastHotkey.remove(player.uuid)
        pins.clearPlayer(player.uuid)
        dirty = true
    }

    fun clearAll() {
        CompassServer.clear()
        MapTeleportServer.clear()
        MapImageTransfers.clear()
        sessions.clear()
        lastImage.clear()
        lastHotkey.clear()
        pins.clear()
        lastMatch = null
        dirty = false
        CommonMapStorage.clear()
    }

    internal fun markersChanged() {
        dirty = true
    }

    internal fun tick(server: MinecraftServer) {
        if (dirty || server.tickCount % 5 == 0) refreshMarkersForAll(server)
        MapTeleportServer.tick(server)
        MapImageTransfers.tick(server)
    }

    fun refreshMarkersForAll(server: MinecraftServer, force: Boolean = false) {
        dirty = false
        val match = MapMatch.current(server)
        if (sessions.isEmpty() && pins.isEmpty && match.state == null && !CompassServer.active) return
        refresh(server, force = force, match = match)
    }

    private fun refresh(
        server: MinecraftServer, only: ServerPlayer? = null, force: Boolean = false,
        match: MapMatch = MapMatch.current(server),
    ) {
        if (match.gameId != lastMatch) {
            for ((id, session) in sessions) {
                server.playerList.getPlayer(id)?.let { MapTeleportServer.revoke(it, session.teleport) }
                session.teleport = 0L
            }
            lastMatch = match.gameId
            pins.clear()
        }
        val metadata = metadata(server)
        val policy = CommonMapGameRules.policy(server, match.mode)
        val view = pins.snapshot(server, server.playerList.players, metadata, policy, match, sessions.isNotEmpty())
        val objectives = match.state?.let { match.layer.points(it, metadata.dimension) }.orEmpty().map {
            MapMarkerDto(it.type, it.id, it.name, it.x, it.y, it.z, it.active)
        }
        val zone = match.state?.let { match.layer.zone(it, metadata.dimension) }
        if (only == null && (match.state != null || CompassServer.active)) {
            CompassServer.sync(server, match, metadata.dimension, view, zone, objectives)
        }
        if (sessions.isEmpty()) return
        val projection = MapLimitProjection(match.state, metadata.dimension)
        val iterator = sessions.iterator()
        while (iterator.hasNext()) {
            val (id, session) = iterator.next()
            if (only != null && only.uuid != id) continue
            val player = server.playerList.getPlayer(id)
            if (player == null || !eligible(player, session, metadata, match)) {
                if (player != null) {
                    MapTeleportServer.revoke(player, session.teleport)
                    MapImageTransfers.cancel(player)
                    CommonMapNetwork.sendMarkers(player, disabled)
                    CommonMapNetwork.sendLimits(player, MapLimitsPacket(null))
                    if (session.access == Access.HOTKEY) MapHotkeyPacket.revoke(player)
                }
                iterator.remove()
                continue
            }
            // Opening sends the grant after sendOpenToPlayer has installed the client's screen.
            if (only == null) session.teleport = MapTeleportServer.sync(player, metadata, session.teleport)
            sendPendingImage(player, metadata, session)
            val observing = view.observing(player)
            val limits = MapLimitsPacket(projection.forViewer(player, view.sideOf(player), observing))
            if (force || session.limits != limits) {
                session.limits = limits
                CommonMapNetwork.sendLimits(player, limits)
            }
            val packet = MapMarkersS2CPacket(
                markers = (objectives + view.markersFor(player)).take(MapMarkersS2CPacket.MAX_MARKERS),
                showTeammates = observing || policy.showTeammates,
                allowMarkers = !observing && policy.allowMarkers,
                syncTeamMarkers = !observing && policy.syncTeamMarkers,
                zone = if (match.mode == "trigger") zone else zone ?: CommonMapZone.current(player),
                observing = observing,
            )
            if (force || session.lastPacket != packet) {
                session.lastPacket = packet
                CommonMapNetwork.sendMarkers(player, packet)
            }
        }
    }

    private val disabled = MapMarkersS2CPacket(emptyList(), false, false, false)
}

