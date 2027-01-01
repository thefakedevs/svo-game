package ru.lavafrai.svogame.gameMod.common.map

import net.minecraft.core.SectionPos
import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.neoforged.neoforge.network.PacketDistributor
import ru.lavafrai.svogame.gameMod.common.map.network.CompassKind
import ru.lavafrai.svogame.gameMod.common.map.network.CompassPacket
import ru.lavafrai.svogame.gameMod.common.map.network.CompassPin
import ru.lavafrai.svogame.gameMod.common.map.network.CompassPoint
import ru.lavafrai.svogame.gameMod.common.map.network.MapMarkerDto
import ru.lavafrai.svogame.gameMod.common.map.network.SetPlayerMapMarkerC2SPacket
import ru.lavafrai.svogame.gameMod.shared.api.MapZone
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import java.util.UUID

/** Uses the same server-side membership and marker snapshot as the tablet, even when it is closed. */
internal object CompassServer {
    private data class Sent(val packet: CompassPacket, val tick: Int)
    private val last = mutableMapOf<UUID, Sent>()
    private val lastQuickPin = mutableMapOf<UUID, Int>()
    val active get() = last.isNotEmpty()

    fun clearPlayer(id: UUID) {
        last.remove(id)
        lastQuickPin.remove(id)
    }

    fun clear() {
        last.clear()
        lastQuickPin.clear()
    }

    private fun allowed(match: MapMatch, side: String?) =
        match.state?.game?.result == null && when (match.state?.game?.modeId) {
            GameModeIds.CTF, GameModeIds.TRIGGER -> side != null
            GameModeIds.EXTRACTION -> true
            else -> false
        }

    fun sync(
        server: MinecraftServer, match: MapMatch, dimension: String, view: MapMarkerView,
        zone: MapZone?, objectives: List<MapMarkerDto>,
    ) {
        val exits = objectives.filter { it.active && it.type == CommonMapMarkerType.EVACUATION }
            .map { CompassPoint(CompassKind.EVACUATION, it.x, it.z) }
        val centre = zone?.let { CompassPoint(CompassKind.FLAG, it.triggerX, it.triggerZ) }
        for (player in server.playerList.players) {
            if (!player.connection.hasChannel(CompassPacket.TYPE)) continue
            val side = view.sideOf(player)
            val state = match.state
            if (state == null || !view.participating(player) || !allowed(match, side)) {
                if (last.remove(player.uuid) != null) PacketDistributor.sendToPlayer(player, CompassPacket.CLEAR)
                continue
            }
            val destination = match.layer.flagDestination(state, player, side)
            val flag = destination?.let { CompassPoint(CompassKind.FLAG, it.x.toDouble(), it.z.toDouble()) } ?: centre
            val packet = CompassPacket(state.game.gameId, dimension, view.compassFor(player, flag, exits))
            val old = last[player.uuid]
            // Keep the timeout alive without resending the same stationary objective four times per second.
            if (old?.packet == packet && server.tickCount - old.tick < 20) continue
            PacketDistributor.sendToPlayer(player, packet)
            last[player.uuid] = Sent(packet, server.tickCount)
        }
    }

    fun quickPin(player: ServerPlayer) {
        val server = player.server
        val tick = server.tickCount
        if (lastQuickPin[player.uuid]?.let { tick - it < 5 } == true) return
        lastQuickPin[player.uuid] = tick
        val match = MapMatch.current(server)
        val metadata = CommonMapServerState.metadata(server)
        val member = match.membership(player, metadata) ?: return
        if (member.observer || !allowed(match, member.teamId)) return
        val policy = CommonMapGameRules.policy(server, match.mode)
        if (!policy.allowMarkers || !CommonMapServerState.quickPinAllowed(player, match)) {
            player.displayClientMessage(Component.translatable("svocraft.compass.disabled"), true)
            return
        }
        val hit = lookTarget(player)
        val placed = hit != null && PlayerMapMarkerRegistry.pins.set(
            player, SetPlayerMapMarkerC2SPacket(metadata.mapId, hit.x, hit.z), metadata, policy)
        if (placed) CommonMapServerState.markersChanged()
        player.displayClientMessage(Component.translatable(
            if (placed) "svocraft.compass.placed" else "svocraft.compass.miss"), true)
    }

    /** Stop before unloaded terrain. A key press must never generate distant chunks. */
    private fun lookTarget(player: ServerPlayer): Vec3? {
        val level = player.serverLevel()
        val step = player.lookAngle.scale(16.0)
        var from = player.eyePosition
        repeat(16) {
            val to = from.add(step)
            val startX = SectionPos.blockToSectionCoord(from.x)
            val startZ = SectionPos.blockToSectionCoord(from.z)
            val endX = SectionPos.blockToSectionCoord(to.x)
            val endZ = SectionPos.blockToSectionCoord(to.z)
            for (x in minOf(startX, endX)..maxOf(startX, endX)) {
                for (z in minOf(startZ, endZ)..maxOf(startZ, endZ)) {
                    if (!level.chunkSource.hasChunk(x, z)) return null
                }
            }
            val hit = level.clip(ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.SOURCE_ONLY, player))
            if (hit.type == HitResult.Type.BLOCK) return hit.location
            from = to
        }
        return null
    }
}

/** Project only the recipient's own pin, mode objectives and nearby wounded squadmates. */
fun MapMarkerView.compassFor(
    player: ServerPlayer, flag: CompassPoint? = null, exits: List<CompassPoint> = emptyList(),
): List<CompassPoint> = buildList {
    if (!participating(player)) return@buildList
    val destinations = if (flag != null) listOf(flag) else
        exits.sortedBy { it.distanceSquared(player.x, player.z) }.take(CompassPacket.VISIBLE)
    destinations.firstOrNull()?.let(::add)
    // Never iterate the tablet's shared pins. Its sync setting must not widen compass visibility.
    ownPin(player)?.let { marker ->
        val pin = CompassPin(marker.id, requireNotNull(marker.lifetime))
        add(CompassPoint(CompassKind.PERSONAL, marker.x, marker.z, pin))
    }
    val wounded = woundedFor(player)
    if (wounded.isNotEmpty()) {
        wounded.asSequence().filter { it.ownerUuid != player.uuid }
            .map { CompassPoint(CompassKind.WOUNDED, it.x, it.z) }
            .filter { it.distanceSquared(player.x, player.z) <= CompassPacket.HELP_RADIUS * CompassPacket.HELP_RADIUS }
            .sortedBy { it.distanceSquared(player.x, player.z) }
            .take(CompassPacket.VISIBLE).forEach { add(it) }
    }
    for (i in 1 until destinations.size) add(destinations[i])
}
