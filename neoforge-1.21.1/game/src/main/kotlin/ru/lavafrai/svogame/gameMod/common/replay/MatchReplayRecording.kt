package ru.lavafrai.svogame.gameMod.common.replay

import net.minecraft.core.registries.Registries
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.TicketType
import net.minecraft.world.level.ChunkPos
import net.neoforged.fml.ModList
import org.slf4j.Logger
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import java.util.concurrent.CompletableFuture

/** Match lifecycle integration. All recorder and chunk operations run on the server thread. */
internal class MatchReplayRecording(private val server: MinecraftServer, private val logger: Logger) {
    private var active: Recording? = null

    fun start(game: OngoingGame) {
        if (game.result != null || !ModList.get().isLoaded("neoplay")) return
        val name = "match-${game.gameId}"
        if (active?.name == name) return
        stop()

        runCatching {
            val bounds = game.mapInfo.bounds
            val dimension = ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(bounds.dimension))
            val level = checkNotNull(server.getLevel(dimension)) { "Missing map dimension ${bounds.dimension}" }
            val from = ChunkPos(chunk(Math.subtractExact(bounds.minX, MARGIN)), chunk(Math.subtractExact(bounds.minZ, MARGIN)))
            val to = ChunkPos(chunk(Math.addExact(bounds.maxX, MARGIN)), chunk(Math.addExact(bounds.maxZ, MARGIN)))
            val coverage = ChunkCoverage(level, from, to)
            val api = NeoplayApi()
            val recorder = api.create(level, from, to, name)
            check(api.start(recorder)) { "Neoplay declined to start $name" }
            active = Recording(name, api, coverage)
            logger.info("Started Neoplay recording {} in {} from {} to {}", name, dimension.location(), from, to)
        }.onFailure { logger.warn("Cannot start Neoplay recording $name", it) }
    }

    fun tick() {
        val recording = active ?: return
        val coverage = recording.coverage ?: return
        runCatching {
            val recorder = recording.api.get(recording.name)
            if (recorder == null || coverage.tick { recording.api.send(recorder, it) }) {
                if (coverage.missed != 0) {
                    logger.warn("Neoplay recording {} could not load {} arena chunks", recording.name, coverage.missed)
                }
                coverage.close()
                recording.coverage = null
            }
        }.onFailure {
            coverage.close()
            recording.coverage = null
            logger.warn("Cannot complete arena terrain for Neoplay recording ${recording.name}", it)
        }
    }

    fun stop() {
        val recording = active ?: return
        active = null
        recording.coverage?.let {
            it.close()
            logger.warn("Neoplay recording {} stopped before its arena terrain scan completed", recording.name)
        }
        runCatching {
            val recorder = recording.api.get(recording.name) ?: return
            recording.api.save(recorder).whenComplete { size, error ->
                when {
                    error != null -> logger.warn("Could not save Neoplay recording ${recording.name}", error)
                    size == 0L -> logger.warn("Neoplay did not save recording {}", recording.name)
                    else -> logger.info("Saved Neoplay recording {} ({} bytes)", recording.name, size)
                }
            }
        }.onFailure { logger.warn("Cannot stop Neoplay recording ${recording.name}", it) }
    }

    private class Recording(val name: String, val api: NeoplayApi, var coverage: ChunkCoverage?)

    /** Use the public Neoplay API only when the optional server mod is installed. */
    private class NeoplayApi {
        private val manager = Class.forName("com.miofeather.neoplay.chunk.ChunkRecorders")
        private val create = manager.getMethod("create", ServerLevel::class.java, ChunkPos::class.java, ChunkPos::class.java, String::class.java)
        private val get = manager.getMethod("get", String::class.java)
        private val start = create.returnType.getMethod("start", Boolean::class.java)
        private val stop = create.returnType.getMethod("stop", Boolean::class.java)
        private val send = create.returnType.getMethod("sendChunkPacket", Packet::class.java)

        fun create(level: ServerLevel, from: ChunkPos, to: ChunkPos, name: String): Any =
            create.invoke(null, level, from, to, name)

        fun get(name: String): Any? = get.invoke(null, name)
        fun start(recorder: Any): Boolean = start.invoke(recorder, false) as Boolean
        fun send(recorder: Any, packet: ClientboundLevelChunkWithLightPacket) { send.invoke(recorder, packet) }
        fun save(recorder: Any): CompletableFuture<*> = stop.invoke(recorder, true) as CompletableFuture<*>
    }

    /** Neoplay takes its initial snapshot from loaded chunks. Fill the rest using temporary FULL tickets. */
    private class ChunkCoverage(private val level: ServerLevel, from: ChunkPos, to: ChunkPos) {
        private val source = level.chunkSource
        private val remaining = ChunkPos.rangeClosed(from, to).iterator()
        private val pending = linkedMapOf<ChunkPos, Int>()
        var missed = 0
            private set

        fun tick(send: (ClientboundLevelChunkWithLightPacket) -> Unit): Boolean {
            val tick = level.server.tickCount
            val requests = pending.entries.iterator()
            while (requests.hasNext()) {
                val (pos, started) = requests.next()
                if (!capture(pos, send)) {
                    if (tick - started < TICKET_TICKS) continue
                    missed++
                }
                source.removeRegionTicket(TICKET, pos, 0, pos.toLong())
                requests.remove()
            }

            var scanned = 0
            while (remaining.hasNext() && pending.size < 12 && scanned++ < 12) {
                val pos = remaining.next()
                if (capture(pos, send)) continue
                source.addRegionTicket(TICKET, pos, 0, pos.toLong())
                pending[pos] = tick
            }
            return pending.isEmpty() && !remaining.hasNext()
        }

        private fun capture(pos: ChunkPos, send: (ClientboundLevelChunkWithLightPacket) -> Unit): Boolean {
            val chunk = source.getChunkNow(pos.x, pos.z) ?: return false
            // Include terrain even if Neoplay skipped it in the initial snapshot.
            send(ClientboundLevelChunkWithLightPacket(chunk, level.lightEngine, null, null))
            return true
        }

        fun close() {
            for (pos in pending.keys) source.removeRegionTicket(TICKET, pos, 0, pos.toLong())
            pending.clear()
        }
    }

    private companion object {
        const val MARGIN = 30L
        const val TICKET_TICKS = 600
        val TICKET = TicketType.create<Long>("svocraft_replay", Comparator.naturalOrder(), TICKET_TICKS + 20)
        fun chunk(block: Long): Int = Math.toIntExact(Math.floorDiv(block, 16L))
    }
}
