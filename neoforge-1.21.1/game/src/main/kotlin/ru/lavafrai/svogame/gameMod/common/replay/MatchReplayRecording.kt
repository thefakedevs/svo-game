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
import ru.lavafrai.svogame.shared.models.configs.ReportArchiveSettings
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.report.ReportRecorderAccess
import ru.lavafrai.svogame.shared.models.report.ReportRecordingCapture
import ru.lavafrai.svogame.shared.models.report.ReportRecordingRequest
import ru.lavafrai.svogame.shared.models.report.ReportRecordingResponse
import ru.lavafrai.svogame.shared.models.report.ReportRecordingSession
import ru.lavafrai.svogame.shared.models.report.ReportRecordingStatus
import java.util.UUID
import java.util.concurrent.CompletableFuture

/** Match lifecycle integration. All recorder and chunk operations run on the server thread. */
internal class MatchReplayRecording(
    private val server: MinecraftServer,
    private val logger: Logger,
    archiveSettings: ReportArchiveSettings,
) {
    private var active: Recording? = null
    private val reportSession = ReportRecordingSession(
        retention = java.time.Duration.ofSeconds(archiveSettings.captureRetentionSeconds),
        maxCaptures = archiveSettings.maxCaptures,
        resultRetention = java.time.Duration.ofSeconds(archiveSettings.resultRetentionSeconds),
    )
    private val downloads = ReplayServer(archiveSettings, logger)
    private val archiveWorker = ReportArchiveWorker(archiveSettings, logger)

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
            val recording = Recording(name, api, coverage)
            active = recording
            reportSession.start(name, recording)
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
        reportSession.stop()
        val recording = active ?: return
        active = null
        recording.coverage?.let {
            it.close()
            logger.warn("Neoplay recording {} stopped before its arena terrain scan completed", recording.name)
        }
        val recorder = recording.api.get(recording.name)
        archiveWorker.onRecordingStop(recording.name, recorder != null)
        if (recorder == null) return
        runCatching {
            runCatching {
                recording.api.output(recorder).thenAccept { output ->
                    runCatching { downloads.publish(recording.name, requireNotNull(output)) }
                        .onFailure { logger.warn("Cannot index replay " + recording.name, it) }
                }
            }.onFailure { logger.warn("Cannot subscribe to replay output", it) }
            recording.api.save(recorder).whenComplete { size, error ->
                when {
                    error != null -> {
                        archiveWorker.onRecordingSaveFailed(recording.name, "Could not save Neoplay recording")
                        logger.warn("Could not save Neoplay recording ${recording.name}", error)
                    }
                    size == 0L -> {
                        archiveWorker.onRecordingSaveFailed(
                            recording.name,
                            "Neoplay did not save recording",
                            ReportRecordingStatus.UNAVAILABLE,
                        )
                        logger.warn("Neoplay did not save recording {}", recording.name)
                    }
                    else -> logger.info("Saved Neoplay recording {} ({} bytes)", recording.name, size)
                }
            }
        }.onFailure {
            archiveWorker.onRecordingSaveFailed(recording.name, "Cannot stop Neoplay recording")
            logger.warn("Cannot stop Neoplay recording ${recording.name}", it)
        }
    }

    fun captureReport(request: ReportRecordingRequest): ReportRecordingResponse {
        check(server.isSameThread) { "Report capture must run on the server thread" }
        return reportSession.capture(request)
    }

    fun lookupReport(request: ReportRecordingRequest): ReportRecordingResponse {
        check(server.isSameThread) { "Report lookup must run on the server thread" }
        return reportSession.lookup(request)
    }

    fun markReport(request: ReportRecordingRequest): ReportRecordingResponse {
        check(server.isSameThread) { "Report marking must run on the server thread" }
        return reportSession.mark(request)
    }

    fun abandonReport(request: ReportRecordingRequest): ReportRecordingResponse {
        check(server.isSameThread) { "Report abandonment must run on the server thread" }
        return reportSession.abandon(request, request.abandonStatus ?: ReportRecordingStatus.FAILED)
    }

    fun exportReport(request: ReportRecordingRequest): ReportRecordingResponse {
        check(server.isSameThread) { "Report export validation must run on the server thread" }
        val preparation = reportSession.prepareExport(request)
        val export = preparation.export
        if (export != null) {
            val status = archiveWorker.submit(export)
            if (export.result.isDone) return export.result.join()
            return preparation.response.copy(status = status)
        }
        return preparation.response
    }

    fun shutdown() {
        downloads.close()
        archiveWorker.close()
    }

    private class Recording(
        val name: String,
        val api: NeoplayApi,
        var coverage: ChunkCoverage?,
    ) : ReportRecorderAccess {
        override fun capture(reportId: String): ReportRecordingCapture {
            val recorder = api.get(name) ?: throw IllegalStateException("Recording is not active")
            return api.capture(recorder, reportId)
        }

        override fun mark(capture: ReportRecordingCapture): ReportRecordingStatus {
            val recorder = api.get(name) ?: return ReportRecordingStatus.SOURCE_CLOSED
            return api.mark(recorder, capture)
        }

        override fun output(capture: ReportRecordingCapture): CompletableFuture<*> {
            val recorder = api.get(name) ?: throw IllegalStateException("Recording is not active")
            return api.output(recorder)
        }
    }

    /** Use the public Neoplay API only when the optional server mod is installed. */
    private class NeoplayApi {
        private val manager = Class.forName("com.miofeather.neoplay.chunk.ChunkRecorders")
        private val create = manager.getMethod("create", ServerLevel::class.java, ChunkPos::class.java, ChunkPos::class.java, String::class.java)
        private val get = manager.getMethod("get", String::class.java)
        private val start = create.returnType.getMethod("start", Boolean::class.java)
        private val stop = create.returnType.getMethod("stop", Boolean::class.java)
        private val send = create.returnType.getMethod("sendChunkPacket", Packet::class.java)
        private val captureReport = lazy {
            create.returnType.getMethod("captureFlashbackReport", String::class.java)
        }
        private val markReport = lazy {
            create.returnType.getMethod("markFlashbackReport", captureReport.value.returnType)
        }
        private val flashbackOutput = lazy {
            create.returnType.getMethod("getFlashbackOutput")
        }

        fun create(level: ServerLevel, from: ChunkPos, to: ChunkPos, name: String): Any =
            create.invoke(null, level, from, to, name)

        fun get(name: String): Any? = get.invoke(null, name)
        fun start(recorder: Any): Boolean = start.invoke(recorder, false) as Boolean
        fun send(recorder: Any, packet: ClientboundLevelChunkWithLightPacket) { send.invoke(recorder, packet) }
        fun save(recorder: Any): CompletableFuture<*> = stop.invoke(recorder, true) as CompletableFuture<*>

        fun capture(recorder: Any, reportId: String): ReportRecordingCapture {
            val handle = captureReport.value.invoke(recorder, reportId)
            val recordingId = handle.javaClass.getMethod("getRecordingId").invoke(handle) as UUID
            val tick = handle.javaClass.getMethod("getTick").invoke(handle) as Long
            return ReportRecordingCapture(handle, recordingId, tick)
        }

        fun mark(recorder: Any, capture: ReportRecordingCapture): ReportRecordingStatus {
            val result = markReport.value.invoke(recorder, capture.handle)
            return ReportRecordingStatus.valueOf((result as Enum<*>).name)
        }

        fun output(recorder: Any): CompletableFuture<*> =
            flashbackOutput.value.invoke(recorder) as CompletableFuture<*>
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
