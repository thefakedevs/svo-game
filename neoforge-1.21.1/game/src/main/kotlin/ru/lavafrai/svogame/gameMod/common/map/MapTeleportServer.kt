package ru.lavafrai.svogame.gameMod.common.map

import net.minecraft.core.BlockPos
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.level.TicketType
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.vehicle.DismountHelper
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.phys.Vec3
import net.neoforged.fml.ModList
import ru.lavafrai.svogame.gameMod.common.map.network.MapTeleportReply
import ru.lavafrai.svogame.gameMod.common.map.network.MapTeleportRequest
import ru.lavafrai.svogame.gameMod.common.map.network.MapTeleportStatus
import team.creative.playerrevive.server.PlayerReviveServer
import java.util.UUID

/** Server thread only. A session number distinguishes stale clicks, it never grants permission. */
internal object MapTeleportServer {
    private const val TIMEOUT = 100
    private const val COOLDOWN = 10
    private val ticket = TicketType.create<Long>("svocraft_map_teleport", Comparator.naturalOrder(), TIMEOUT + 20)
    private val pending = mutableMapOf<UUID, Pending>()
    private val lastRequest = mutableMapOf<UUID, Int>()
    private val revive = ModList.get().isLoaded("playerrevive")
    private var sequence = 0L

    private class Pending(val level: ServerLevel, val request: MapTeleportRequest, val start: Int) {
        private val pos = ChunkPos(request.x shr 4, request.z shr 4)
        private var ticketed = false

        fun readyChunk(): LevelChunk? {
            val source = level.chunkSource
            source.getChunkNow(pos.x, pos.z)?.let { return it }
            if (!ticketed) {
                // Poll on later ticks. A same-tick cancellation never starts generation.
                source.addRegionTicket(ticket, pos, 0, request.session)
                ticketed = true
            }
            return null
        }

        fun release() {
            if (ticketed) level.chunkSource.removeRegionTicket(ticket, pos, 0, request.session)
        }
    }

    // Explicit ops.json entry with vanilla /tp authority. Proxy roles, cheats and gamemodes don't count.
    internal fun operator(player: ServerPlayer) =
        (player.server.playerList.ops.get(player.gameProfile)?.level ?: 0) >= 2

    fun sync(player: ServerPlayer, metadata: CommonMapMetadata, current: Long): Long {
        val enabled = metadata.imageHash.isNotBlank() && operator(player) &&
            player.connection.hasChannel(MapTeleportRequest.TYPE) && player.connection.hasChannel(MapTeleportReply.TYPE)
        if (enabled == (current != 0L)) return current
        if (!enabled) {
            revoke(player, current)
            return 0L
        }
        val session = ++sequence
        MapTeleportReply(session, MapTeleportStatus.ENABLE).send(player)
        return session
    }

    fun revoke(player: ServerPlayer, session: Long) {
        cancel(player.uuid)
        if (session != 0L) MapTeleportReply(session, MapTeleportStatus.REVOKE).send(player)
    }

    private fun valid(player: ServerPlayer, request: MapTeleportRequest): Boolean {
        if (!operator(player) || !CommonMapServerState.canTeleport(player, request.session)) return false
        if (player.isPassenger || player.isSleeping || (revive && PlayerReviveServer.isBleeding(player))) return false
        val bounds = CommonMapServerState.metadata(player.server).bounds
        return request.x in bounds.minX until bounds.maxX && request.z in bounds.minZ until bounds.maxZ &&
            player.serverLevel().worldBorder.isWithinBounds(request.x + 0.5, request.z + 0.5)
    }

    fun request(player: ServerPlayer, request: MapTeleportRequest) {
        if (request.session == 0L || !operator(player)) return
        val tick = player.server.tickCount
        val id = player.uuid
        if (id in pending || lastRequest[id]?.let { tick - it < COOLDOWN } == true) {
            MapTeleportReply(request.session, MapTeleportStatus.WAIT).send(player)
            return
        }
        if (!valid(player, request)) {
            MapTeleportReply(request.session, MapTeleportStatus.UNAVAILABLE).send(player)
            return
        }
        lastRequest[id] = tick
        pending[id] = Pending(player.serverLevel(), request, tick)
    }

    fun tick(server: MinecraftServer) {
        if (pending.isEmpty()) return
        for ((id, job) in pending.toMap()) {
            val player = server.playerList.getPlayer(id)
            val request = job.request
            if (player == null || player.serverLevel() !== job.level || !valid(player, request) ||
                server.tickCount - job.start >= TIMEOUT) {
                cancel(id)
                if (player != null && operator(player))
                    MapTeleportReply(request.session, MapTeleportStatus.UNAVAILABLE).send(player)
                continue
            }
            val chunk = job.readyChunk() ?: continue
            pending.remove(id)
            try {
                val target = surface(job.level, chunk, request.x, request.z)
                if (target == null) {
                    MapTeleportReply(request.session, MapTeleportStatus.UNSAFE).send(player)
                    continue
                }
                // Use the /tp overload. Its short POST_TELEPORT ticket bridges the hand-off to
                // the player's new view distance after we drop our loading ticket below.
                if (player.camera !== player) player.setCamera(player)
                if (!player.teleportTo(job.level, target.x, target.y, target.z, emptySet(), player.yRot, player.xRot)) {
                    MapTeleportReply(request.session, MapTeleportStatus.UNAVAILABLE).send(player)
                    continue
                }
                player.connection.resetPosition()
                player.deltaMovement = Vec3.ZERO
                player.resetFallDistance()
                MapTeleportReply(request.session, MapTeleportStatus.ARRIVED).send(player)
            } finally {
                job.release()
            }
        }
    }

    private fun surface(level: ServerLevel, chunk: LevelChunk, x: Int, z: Int): Vec3? {
        val top = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x and 15, z and 15)
        if (top < level.minBuildHeight || top + 2 >= level.maxBuildHeight) return null
        val floor = BlockPos(x, top, z)
        for (dy in 0..2) {
            val state = chunk.getBlockState(floor.above(dy))
            if (!state.fluidState.isEmpty || state.block == Blocks.POWDER_SNOW ||
                state.block == Blocks.MAGMA_BLOCK || state.block == Blocks.CAMPFIRE ||
                state.block == Blocks.SOUL_CAMPFIRE || state.block == Blocks.CACTUS ||
                state.block == Blocks.SWEET_BERRY_BUSH || state.block == Blocks.WITHER_ROSE) return null
        }
        // Vanilla checks support, headroom, collisions and the full player box against the border.
        return DismountHelper.findSafeDismountLocation(EntityType.PLAYER, level, floor.above(), true)
    }

    fun cancel(id: UUID) { pending.remove(id)?.release() }

    fun forget(id: UUID) {
        cancel(id)
        lastRequest.remove(id)
    }

    fun clear() {
        pending.values.forEach(Pending::release)
        pending.clear()
        lastRequest.clear()
    }
}
