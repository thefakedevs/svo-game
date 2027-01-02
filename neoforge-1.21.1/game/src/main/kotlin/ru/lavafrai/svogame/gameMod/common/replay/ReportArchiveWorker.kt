package ru.lavafrai.svogame.gameMod.common.replay

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.slf4j.Logger
import ru.lavafrai.svogame.shared.models.configs.ReportArchiveSettings
import ru.lavafrai.svogame.shared.models.report.ReportArchiveUploadResult
import ru.lavafrai.svogame.shared.models.report.ReportRecordingCapture
import ru.lavafrai.svogame.shared.models.report.ReportRecordingExport
import ru.lavafrai.svogame.shared.models.report.ReportRecordingRequest
import ru.lavafrai.svogame.shared.models.report.ReportRecordingResponse
import ru.lavafrai.svogame.shared.models.report.ReportRecordingStatus
import java.io.IOException
import java.lang.reflect.InvocationTargetException
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

/** Bounded game-host export/upload worker. Never runs on the Minecraft or Neoplay writer thread. */
class ReportArchiveWorker(
    private val settings: ReportArchiveSettings,
    private val logger: Logger,
    private val client: ReportArchiveClient = OkHttpReportArchiveClient(settings),
    private val exporter: ReportFlashbackExporter = ReflectiveReportFlashbackExporter(),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateLock = Any()
    private val journalMutex = Any()
    private val pending = linkedMapOf<ExportKey, ReportRecordingExport>()
    private val stoppedMatches = mutableMapOf<String, Long>()
    private val timeoutTasks = mutableMapOf<ExportKey, ScheduledFuture<*>>()
    private val stateExecutor = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "svo-report-state").apply { isDaemon = true }
    }
    private val cleanupExecutor = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "svo-report-retention").apply { isDaemon = true }
    }
    private val executor = ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        LinkedBlockingQueue<Runnable>(settings.queueCapacity),
        { task -> Thread(task, "svo-report-export").apply { isDaemon = true } },
    ).apply { prestartCoreThread() }
    private val workRoot = Path.of(settings.workDir).toAbsolutePath().normalize()
    private val recoveryRoot = workRoot.resolve("recovery")
    private val sourceRoot = workRoot.resolve("sources")
    private val lockRoot = workRoot.resolve("locks")
    private val runningLocks = mutableMapOf<ExportKey, JobLock>()
    private val retryTasks = mutableMapOf<ExportKey, ScheduledFuture<*>>()
    private val json = Json { encodeDefaults = true; explicitNulls = true }
    @Volatile private var closed = false
    @Volatile private var restoreStarted = false

    init {
        settings.validated()
        if (settings.recoveryEnabled && settings.enabled) {
            // Directory scanning, hashing and restoration never run on the Minecraft thread.
            stateExecutor.execute { restoreInterrupted() }
        }
        if (settings.enabled) {
            cleanupExecutor.scheduleWithFixedDelay({
                try {
                    cleanupConfirmed(Instant.now())
                } catch (error: Exception) {
                    logger.warn("Cannot scan report fragments ({})", error.javaClass.simpleName)
                }
            }, 0, 15, TimeUnit.MINUTES)
        }
    }

    /** Registers accepted work without occupying an export thread or starting the close timeout. */
    fun submit(export: ReportRecordingExport): ReportRecordingStatus = submitInternal(export, null)

    private fun submitInternal(export: ReportRecordingExport, restored: RecoveryJob?): ReportRecordingStatus {
        if (export.result.isDone) return export.result.join().status
        if (!settings.enabled) {
            completeWithClientAsync(export, ReportRecordingStatus.UNAVAILABLE, "Archive integration is disabled")
            return ReportRecordingStatus.UNAVAILABLE
        }
        val alreadyClosed = synchronized(stateLock) { closed }
        if (alreadyClosed) {
            completeLocal(export, ReportRecordingStatus.UNDETERMINED, "Archive worker is stopping")
            return export.result.join().status
        }
        if (restored == null) {
            try {
                writeInitialJournal(export)
            } catch (error: JournalConflictException) {
                logger.warn("Archive journal conflict for report {} ({})",
                    export.request.reportId, error.javaClass.simpleName)
                completeLocal(export, ReportRecordingStatus.FAILED, "Archive journal belongs to another export")
                return export.result.join().status
            } catch (error: Exception) {
                logger.warn("Cannot persist archive job for report {} ({})", export.request.reportId, error.javaClass.simpleName)
                completeWithClientAsync(export, ReportRecordingStatus.FAILED, "Archive journal is unavailable")
                return export.state
            }
        }
        val key = key(export)
        synchronized(stateLock) {
            if (closed) {
                complete(export, ReportRecordingStatus.UNDETERMINED, "Archive worker is stopping")
                return export.result.join().status
            }
            pending[key]?.let { return it.state }
            pending[key] = export
            export.submitted = true
            export.state = ReportRecordingStatus.PENDING
        }
        export.output.whenComplete { _, _ ->
            if (!closed) stateExecutor.execute { onOutputReady(export) }
        }
        val stoppedAt = synchronized(stateLock) { stoppedMatches[export.request.matchId] }
        if (export.output.isDone) {
            stateExecutor.execute { onOutputReady(export) }
        } else if (stoppedAt != null) {
            scheduleTimeout(export, stoppedAt)
        }
        return export.state
    }

    /** Called once from MatchReplayRecording.stop; never waits for save or HTTP on the game thread. */
    fun onRecordingStop(matchId: String, recorderAvailable: Boolean = true) {
        val stop = synchronized(stateLock) {
            val stoppedAt = stoppedMatches.getOrPut(matchId) { System.nanoTime() }
            stoppedAt to pending.values.filter { it.request.matchId == matchId }
        }
        val stoppedAt = stop.first
        val exports = stop.second
        if (!recorderAvailable) {
            exports.forEach {
                completeWithClientAsync(it, ReportRecordingStatus.UNAVAILABLE, "Recording is unavailable")
            }
            return
        }
        exports.forEach { export ->
            if (export.output.isDone) stateExecutor.execute { onOutputReady(export) }
            else scheduleTimeout(export, stoppedAt)
        }
    }

    fun onRecordingSaveFailed(
        matchId: String,
        message: String,
        status: ReportRecordingStatus = ReportRecordingStatus.FAILED,
    ) {
        val exports = synchronized(stateLock) { pending.values.filter { it.request.matchId == matchId } }
        exports.forEach { completeWithClientAsync(it, status, message) }
    }

    private fun scheduleTimeout(export: ReportRecordingExport, stoppedAt: Long) {
        val key = key(export)
        synchronized(stateLock) {
            if (pending[key] !== export || export.result.isDone || export.output.isDone) return
            timeoutTasks.remove(key)?.cancel(false)
        }
        val timeoutNanos = TimeUnit.SECONDS.toNanos(settings.exportTimeoutSeconds)
        val remaining = stoppedAt + timeoutNanos - System.nanoTime()
        val task = stateExecutor.schedule({ onExportTimeout(export) }, maxOf(0L, remaining), TimeUnit.NANOSECONDS)
        synchronized(stateLock) {
            if (pending[key] === export && !export.output.isDone && !export.result.isDone) {
                timeoutTasks[key] = task
            } else {
                task.cancel(false)
            }
        }
    }

    private fun onExportTimeout(export: ReportRecordingExport) {
        if (export.output.isDone) {
            onOutputReady(export)
            return
        }
        completeWithClientAsync(export, ReportRecordingStatus.FAILED, "Timed out waiting for recording output")
    }

    private fun onOutputReady(export: ReportRecordingExport) {
        if (closed || export.result.isDone) return
        val key = key(export)
        synchronized(stateLock) {
            if (closed || export.result.isDone || pending[key] !== export ||
                export.state != ReportRecordingStatus.PENDING
            ) return
            timeoutTasks.remove(key)?.cancel(false)
            // Claim the callback before reading the future: submit/stop may both observe a done output.
            export.state = ReportRecordingStatus.PROCESSING
        }
        val output = try {
            readOutput(export.output.get(), export.capture.recordingId)
        } catch (error: Exception) {
            completeWithClientAsync(export, ReportRecordingStatus.FAILED, "Recording output failed")
            return
        }
        if (output.status != "SAVED") {
            val status = if (output.status == "FAILED") {
                ReportRecordingStatus.FAILED
            } else {
                ReportRecordingStatus.UNAVAILABLE
            }
            completeWithClientAsync(export, status, output.message ?: "Recording output is unavailable")
            return
        }
        submitReady(export)
    }

    /** Applies backpressure only to the state thread; accepted pending work is never rejected. */
    private fun submitReady(export: ReportRecordingExport, lockRetry: Int = 0) {
        while (!closed && !executor.isShutdown && !export.result.isDone) {
            val accepted = executor.queue.offer(
                Runnable { runBlocking { process(export, lockRetry) } },
                100L,
                TimeUnit.MILLISECONDS,
            )
            if (accepted) return
        }
        completeWithClientAsync(export, ReportRecordingStatus.UNDETERMINED, "Archive worker is stopping")
    }

    private fun scheduleLockRetry(export: ReportRecordingExport, lockRetry: Int) {
        val key = key(export)
        val task = stateExecutor.schedule({
            synchronized(stateLock) { retryTasks.remove(key) }
            if (!closed && pending[key] === export && !export.result.isDone) {
                submitReady(export, lockRetry + 1)
            }
        }, LOCK_RETRY_DELAY_MS, TimeUnit.MILLISECONDS)
        synchronized(stateLock) {
            if (pending[key] === export && !export.result.isDone) {
                retryTasks.remove(key)?.cancel(false)
                retryTasks[key] = task
            } else {
                task.cancel(false)
            }
        }
    }

    private suspend fun process(export: ReportRecordingExport, lockRetry: Int = 0) {
        val key = key(export)
        val lock = acquireLock(key)
        if (lock == null) {
            if (lockRetry < MAX_LOCK_RETRIES) {
                scheduleLockRetry(export, lockRetry)
            } else {
                complete(export, ReportRecordingStatus.UNDETERMINED, "Archive job is locked by another worker")
            }
            return
        }
        synchronized(stateLock) { runningLocks[key] = lock }
        try {
            if (export.result.isDone) return
            val journal = readJournalIfExists(export)
            if (journal != null) {
                requireSameExport(journal, export)
                when (journal.stage) {
                    "CONFIRMED" -> {
                        complete(export, ReportRecordingStatus.READY, journal.message)
                        return
                    }
                    "FAILED" -> {
                        complete(export, ReportRecordingStatus.FAILED, journal.message)
                        return
                    }
                    "UNAVAILABLE" -> {
                        complete(export, ReportRecordingStatus.UNAVAILABLE, journal.message)
                        return
                    }
                }
                val fragment = restoreValidFragment(export, journal)
                if (fragment != null) {
                    updateJournal(
                        export,
                        stage = "LOCAL_READY",
                        sha256 = fragment.verified.sha256,
                        sizeBytes = fragment.verified.sizeBytes,
                    )
                    if (closed) {
                        preserveUndetermined(export, "Archive processing was interrupted")
                        return
                    }
                    uploadVerified(export, fragment.path, fragment.verified, sendProcessing = true)
                    return
                }
                if (journal.source != null) {
                    try {
                        validateManagedSource(journal)
                    } catch (_: Exception) {
                        throw PermanentArchiveException(
                            ReportRecordingStatus.UNAVAILABLE,
                            "Recording source is unavailable",
                        )
                    }
                }
            }
            if (exporter is ReflectiveReportFlashbackExporter) exporter.ensureAvailable()
            val prepared = prepareExport(export)
            val verified = prepareVerified(prepared)
            if (closed) {
                preserveUndetermined(export, "Archive processing was interrupted")
                return
            }
            uploadVerified(export, prepared.finalPath, verified, sendProcessing = true)
        } catch (error: PermanentArchiveException) {
            completeWithClient(export, error.status, error.message ?: "Archive source is unavailable")
        } catch (error: JournalConflictException) {
            logger.warn("Archive journal conflict while processing report {} ({})",
                export.request.reportId, error.javaClass.simpleName)
            completeLocal(export, ReportRecordingStatus.UNDETERMINED, "Archive journal belongs to another export")
        } catch (_: ClassNotFoundException) {
            completeWithClient(export, ReportRecordingStatus.UNAVAILABLE, "Neoplay is unavailable")
        } catch (_: LinkageError) {
            completeWithClient(export, ReportRecordingStatus.UNAVAILABLE, "Neoplay is unavailable")
        } catch (error: Exception) {
            if (closed || error is InterruptedException || error is kotlinx.coroutines.CancellationException) {
                preserveUndetermined(export, "Archive processing was interrupted")
            } else {
                logger.warn("Archive export failed for report {} ({})",
                    export.request.reportId(), error.javaClass.simpleName)
                completeWithClient(export, ReportRecordingStatus.FAILED, "Archive processing failed")
            }
        } finally {
            val retrying = synchronized(stateLock) { retryTasks.containsKey(key) }
            if (!retrying) finishPending(export)
            releaseLock(key)
        }
    }

    private suspend fun uploadVerified(
        export: ReportRecordingExport,
        finalPath: Path,
        verified: VerifiedFile,
        sendProcessing: Boolean,
    ) {
        if (sendProcessing) {
            when (client.processing(export.request.reportId())) {
                ReportArchiveUploadResult.SAVED, ReportArchiveUploadResult.CONFLICT -> Unit
                ReportArchiveUploadResult.REJECTED -> {
                    complete(export, ReportRecordingStatus.FAILED, "Archive status was rejected")
                    return
                }
                else -> {
                    retryOrComplete(export, "Archive status is undetermined")
                    return
                }
            }
        }
        val upload = ReportArchiveUpload(
            reportId = export.request.reportId(),
            matchId = UUID.fromString(export.request.matchId),
            recordingId = export.capture.recordingId,
            recordTick = export.capture.tick,
            path = finalPath,
            sha256 = verified.sha256,
            sizeBytes = verified.sizeBytes,
        )
        when (client.upload(upload)) {
            ReportArchiveUploadResult.SAVED -> complete(export, ReportRecordingStatus.READY)
            ReportArchiveUploadResult.REJECTED ->
                completeWithClient(export, ReportRecordingStatus.FAILED, "Archive upload was rejected")
            ReportArchiveUploadResult.CONFLICT ->
                preserveUndetermined(export, "Archive upload conflict requires reconciliation")
            else -> retryOrComplete(export, "Archive upload is undetermined")
        }
    }

    private fun retryOrComplete(export: ReportRecordingExport, message: String) {
        val key = key(export)
        if (closed) {
            complete(export, ReportRecordingStatus.UNDETERMINED, message)
            return
        }
        val job = updateJournal(
            export,
            stage = "UPLOAD_UNCONFIRMED",
            message = message,
            incrementAttempts = true,
        )
        if (job.attempts >= settings.uploadAttempts) {
            complete(export, ReportRecordingStatus.UNDETERMINED, message)
            return
        }
        synchronized(stateLock) {
            if (pending[key] !== export || export.result.isDone) return
            retryTasks.remove(key)?.cancel(false)
        }
        val task = stateExecutor.schedule({
            synchronized(stateLock) { retryTasks.remove(key) }
            when {
                closed -> complete(export, ReportRecordingStatus.UNDETERMINED, "Archive worker is stopping")
                pending[key] === export && !export.result.isDone -> submitReady(export)
            }
        }, 250L * job.attempts, TimeUnit.MILLISECONDS)
        synchronized(stateLock) {
            if (pending[key] === export && !export.result.isDone) {
                retryTasks[key] = task
            } else {
                task.cancel(false)
            }
        }
    }

    private fun preserveUndetermined(export: ReportRecordingExport, message: String) {
        complete(export, ReportRecordingStatus.UNDETERMINED, message)
    }

    private fun prepareExport(export: ReportRecordingExport): PreparedExport {
        val output = readOutput(export.output.get(), export.capture.recordingId)
        if (output.status != "SAVED") {
            val status = if (output.status == "FAILED") ReportRecordingStatus.FAILED else ReportRecordingStatus.UNAVAILABLE
            throw PermanentArchiveException(status, output.message ?: "Recording output is unavailable")
        }
        val original = output.path ?: throw PermanentArchiveException(
            ReportRecordingStatus.UNAVAILABLE,
            "Saved recording has no path",
        )
        if (!Files.isRegularFile(original) || Files.size(original) <= 0L ||
            output.sizeBytes > 0L && Files.size(original) != output.sizeBytes
        ) {
            throw PermanentArchiveException(ReportRecordingStatus.UNAVAILABLE, "Recording output is missing or empty")
        }
        val source = snapshotSource(original, export.capture.recordingId)
        val window = ExportWindow.create(source.totalTicks, export.capture.tick)
        val finalPath = workRoot.resolve(export.capture.recordingId.toString())
            .resolve("${export.request.reportId}.zip")
        val sidecarPath = finalPath.resolveSibling(finalPath.fileName.toString() + ".json")
        val expected = Sidecar(
            recordingId = export.capture.recordingId.toString(),
            reportId = export.request.reportId,
            matchId = export.request.matchId,
            recordTick = export.capture.tick,
            sourceTotalTicks = source.totalTicks,
            startTick = window.startTick,
            endTick = window.endTick,
            markerTick = window.markerTick,
            status = "PROCESSING",
            sourcePath = source.path,
            sourceSha256 = source.sha256,
            sourceSizeBytes = source.sizeBytes,
        )
        updateJournal(
            export,
            stage = "PROCESSING",
            source = source,
            window = RecoveryWindow(window.startTick, window.endTick, window.markerTick),
            finalPath = finalPath,
            sidecarPath = sidecarPath,
        )
        writeSidecar(sidecarPath, expected)
        return PreparedExport(export, source, window, finalPath, sidecarPath, expected)
    }

    private fun prepareVerified(prepared: PreparedExport): VerifiedFile {
        val export = prepared.export
        var verified = try {
            reuseVerified(prepared.finalPath, prepared.sidecarPath, prepared.expected)
        } catch (error: Exception) {
            quarantineArtifact(prepared.finalPath, prepared.sidecarPath)
            null
        }
        if (verified == null) {
            val result = exporter.export(
                Path.of(prepared.source.path),
                export.capture.tick,
                export.request.reportId,
                prepared.finalPath,
            )
            require(result.sourceTotalTicks == prepared.expected.sourceTotalTicks &&
                result.startTick == prepared.expected.startTick && result.endTick == prepared.expected.endTick &&
                result.markerTick == prepared.expected.markerTick &&
                result.durationTicks == prepared.expected.endTick - prepared.expected.startTick &&
                result.reportId == prepared.expected.reportId
            ) { "Exporter result does not match the requested fragment" }
            val hash = sha256File(prepared.finalPath)
            val size = Files.size(prepared.finalPath)
            writeSidecar(prepared.sidecarPath, prepared.expected.copy(status = "READY", sha256 = hash, sizeBytes = size))
            verified = VerifiedFile(hash, size)
        }
        updateJournal(
            export,
            stage = "LOCAL_READY",
            sha256 = verified.sha256,
            sizeBytes = verified.sizeBytes,
        )
        return verified
    }

    private fun completeWithClientAsync(export: ReportRecordingExport, status: ReportRecordingStatus, message: String) {
        scope.launch { completeWithClient(export, status, message) }
    }

    private suspend fun completeWithClient(
        export: ReportRecordingExport,
        status: ReportRecordingStatus,
        message: String,
    ) {
        if (export.result.isDone) return
        val update = try {
            when (status) {
                ReportRecordingStatus.FAILED -> client.failed(export.request.reportId(), message)
                else -> client.unavailable(export.request.reportId(), message)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            ReportArchiveUploadResult.UNDETERMINED
        }
        if (export.result.isDone) return
        complete(
            export,
            if (update == ReportArchiveUploadResult.SAVED || update == ReportArchiveUploadResult.REJECTED) {
                status
            } else {
                ReportRecordingStatus.UNDETERMINED
            },
            message,
        )
    }

    private fun complete(export: ReportRecordingExport, status: ReportRecordingStatus, message: String? = null) {
        synchronized(export) {
            if (export.result.isDone) return
            val effective = try {
                if (settings.enabled && Files.exists(journalPath(export))) {
                    val job = updateJournalForCompletion(export, status, message)
                    if (job.stage == "CONFIRMED") ReportRecordingStatus.READY else status
                } else {
                    status
                }
            } catch (error: JournalConflictException) {
                logger.warn("Archive journal belongs to another export for report {}",
                    export.request.reportId)
                ReportRecordingStatus.UNDETERMINED
            } catch (error: Exception) {
                logger.warn("Cannot complete archive journal for report {} ({})",
                    export.request.reportId, error.javaClass.simpleName)
                ReportRecordingStatus.UNDETERMINED
            }
            export.state = effective
            val request = export.request
            export.result.complete(
                ReportRecordingResponse(
                    requestId = request.requestId,
                    reportId = request.reportId,
                    matchId = request.matchId,
                    status = effective,
                    recordingId = export.capture.recordingId.toString(),
                    tick = export.capture.tick,
                    message = message?.let(::safeMessage),
                )
            )
        }
        finishPending(export, cancelRetries = true)
    }

    private fun completeLocal(export: ReportRecordingExport, status: ReportRecordingStatus, message: String? = null) {
        synchronized(export) {
            if (export.result.isDone) return
            export.state = status
            val request = export.request
            export.result.complete(
                ReportRecordingResponse(
                    requestId = request.requestId,
                    reportId = request.reportId,
                    matchId = request.matchId,
                    status = status,
                    recordingId = export.capture.recordingId.toString(),
                    tick = export.capture.tick,
                    message = message?.let(::safeMessage),
                )
            )
        }
        finishPending(export, cancelRetries = true)
    }

    private fun finishPending(export: ReportRecordingExport, cancelRetries: Boolean = false) {
        val key = key(export)
        synchronized(stateLock) {
            if (pending[key] === export) pending.remove(key)
            timeoutTasks.remove(key)?.cancel(false)
            if (cancelRetries) retryTasks.remove(key)?.cancel(false)
        }
    }

    private fun key(export: ReportRecordingExport) = ExportKey(
        export.request.matchId,
        export.capture.recordingId,
        export.request.reportId,
    )

    private fun readOutput(result: Any?, expectedRecordingId: UUID): OutputInfo {
        if (result == null) return OutputInfo("UNAVAILABLE", null, 0L, "Recording output is unavailable")
        val recordingId = result.javaClass.getMethod("getRecordingId").invoke(result) as UUID
        require(recordingId == expectedRecordingId) { "Recording output belongs to another recorder" }
        val status = (result.javaClass.getMethod("getStatus").invoke(result) as Enum<*>).name
        val path = result.javaClass.getMethod("getPath").invoke(result) as? Path
        val size = result.javaClass.getMethod("getSizeBytes").invoke(result) as Long
        val message = result.javaClass.getMethod("getMessage").invoke(result) as? String
        return OutputInfo(status, path, size, message)
    }

    private fun reuseVerified(finalPath: Path, sidecarPath: Path, expected: Sidecar): VerifiedFile? {
        val finalExists = Files.exists(finalPath)
        if (!Files.exists(sidecarPath)) {
            if (finalExists) throw FileAlreadyExistsException(finalPath.toString())
            return null
        }
        val sidecar = json.decodeFromString(Sidecar.serializer(), Files.readString(sidecarPath))
        require(
            sidecar.recordingId == expected.recordingId && sidecar.reportId == expected.reportId &&
                sidecar.recordTick == expected.recordTick && sidecar.sourceTotalTicks == expected.sourceTotalTicks &&
                sidecar.startTick == expected.startTick && sidecar.endTick == expected.endTick &&
                sidecar.markerTick == expected.markerTick
        ) { "Archive sidecar belongs to another report or window" }
        if (sidecar.matchId != null) require(sidecar.matchId == expected.matchId) { "Archive sidecar matchId mismatch" }
        if (sidecar.sourcePath != null) require(sidecar.sourcePath == expected.sourcePath) { "Archive sidecar source mismatch" }
        if (sidecar.sourceSha256 != null) require(sidecar.sourceSha256 == expected.sourceSha256) { "Archive source hash mismatch" }
        if (sidecar.sourceSizeBytes != null) require(sidecar.sourceSizeBytes == expected.sourceSizeBytes) { "Archive source size mismatch" }
        if (!finalExists) {
            if (sidecar.status == "READY") throw IOException("Verified archive is missing")
            return null
        }
        if (sidecar.status == "READY") {
            val hash = sha256File(finalPath)
            require(hash == sidecar.sha256 && Files.size(finalPath) == sidecar.sizeBytes) {
                "Verified archive changed on disk"
            }
            return VerifiedFile(hash, Files.size(finalPath))
        }
        require(sidecar.status == "PROCESSING") { "Unknown archive sidecar status" }
        verifyFragment(finalPath, expected)
        val hash = sha256File(finalPath)
        val size = Files.size(finalPath)
        writeSidecar(sidecarPath, sidecar.copy(status = "READY", sha256 = hash, sizeBytes = size))
        return VerifiedFile(hash, size)
    }

    private fun verifyFragment(path: Path, expected: Sidecar) {
        val (metadata, totalTicks) = readMetadata(path)
        require(totalTicks == expected.endTick - expected.startTick) { "Fragment duration mismatch" }
        val marker = metadata["markers"]?.jsonObject?.get(expected.markerTick.toString())?.jsonObject
        require(marker?.get("description")?.jsonPrimitive?.content == expected.reportId) {
            "Fragment marker mismatch"
        }
        ZipFile(path.toFile()).use { zip ->
            val buffer = ByteArray(1024 * 1024)
            for (entry in zip.entries()) {
                if (entry.isDirectory) continue
                zip.getInputStream(entry).use { input ->
                    while (input.read(buffer) >= 0) {
                        // Read every entry to force the ZIP CRC check.
                    }
                }
            }
        }
    }

    private fun readMetadata(path: Path): Pair<kotlinx.serialization.json.JsonObject, Long> {
        ZipFile(path.toFile()).use { zip ->
            val entry = zip.getEntry("metadata.json") ?: throw IOException("metadata.json is missing")
            require(entry.size <= MAX_METADATA_BYTES) { "metadata.json is too large" }
            val bytes = zip.getInputStream(entry).use { it.readNBytes((MAX_METADATA_BYTES + 1L).toInt()) }
            require(bytes.size <= MAX_METADATA_BYTES) { "metadata.json is too large" }
            val metadata = json.parseToJsonElement(bytes.toString(Charsets.UTF_8)).jsonObject
            val total = metadata["total_ticks"]?.jsonPrimitive?.long
                ?: throw IOException("total_ticks is missing")
            require(total > 0L) { "Invalid total_ticks" }
            return metadata to total
        }
    }

    private fun writeSidecar(path: Path, sidecar: Sidecar) {
        atomicWrite(path, json.encodeToString(sidecar), replace = true)
    }

    private fun atomicWrite(path: Path, content: String, replace: Boolean) {
        Files.createDirectories(path.parent)
        val temporary = Files.createTempFile(path.parent, ".report-", ".tmp")
        try {
            Files.writeString(temporary, content)
            FileChannel.open(temporary, StandardOpenOption.WRITE).use { it.force(true) }
            if (replace) {
                Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } else {
                Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE)
            }
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    fun close() {
        synchronized(stateLock) {
            if (closed) return
            closed = true
        }
        stateExecutor.shutdownNow()
        cleanupExecutor.shutdownNow()
        executor.shutdownNow()
        val exports = synchronized(stateLock) { pending.values.toList() }
        exports.forEach { complete(it, ReportRecordingStatus.UNDETERMINED, "Game server is stopping") }
        synchronized(stateLock) {
            pending.clear()
            timeoutTasks.values.forEach { it.cancel(false) }
            timeoutTasks.clear()
            retryTasks.values.forEach { it.cancel(false) }
            retryTasks.clear()
            stoppedMatches.clear()
            // runningLocks are released by each process finally, after its actual exit.
        }
        scope.cancel()
        awaitTermination(stateExecutor)
        awaitTermination(cleanupExecutor)
        awaitTermination(executor)
        if (!executor.isTerminated) return
        if (!Files.isDirectory(workRoot)) return
        val temporary = Files.walk(workRoot).use { paths ->
            paths.filter(Files::isRegularFile).filter {
                it.fileName.toString().startsWith(".report-") && it.fileName.toString().endsWith(".tmp")
            }.toList()
        }
        temporary.forEach { Files.deleteIfExists(it) }
    }

    private fun awaitTermination(executor: java.util.concurrent.ExecutorService) {
        try {
            executor.awaitTermination(CLOSE_WAIT_SECONDS, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun snapshotSource(original: Path, recordingId: UUID): RecoverySource {
        val normalized = original.toAbsolutePath().normalize()
        if (normalized.startsWith(sourceRoot)) {
            val hash = sha256File(normalized)
            val size = Files.size(normalized)
            val totalTicks = readMetadata(normalized).second
            return RecoverySource(normalized.toString(), size, hash, totalTicks, closed = true)
        }
        val configuredRoot = Path.of(settings.recordingsDir).toAbsolutePath().normalize()
        val realOriginal = normalized.toRealPath()
        val realRoot = configuredRoot.toRealPath()
        require(realOriginal.startsWith(realRoot)) { "Recording source is outside reportArchive.recordingsDir" }
        val hash = sha256File(realOriginal)
        val size = Files.size(realOriginal)
        val target = sourceRoot.resolve("$recordingId-$hash.zip")
        Files.createDirectories(sourceRoot)
        if (!Files.exists(target)) {
            try {
                Files.createLink(target, realOriginal)
            } catch (_: Exception) {
                if (!Files.exists(target)) {
                    val temporary = Files.createTempFile(sourceRoot, ".source-", ".tmp")
                    try {
                        Files.copy(realOriginal, temporary, StandardCopyOption.REPLACE_EXISTING)
                        FileChannel.open(temporary, StandardOpenOption.WRITE).use { it.force(true) }
                        try {
                            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE)
                        } catch (_: FileAlreadyExistsException) {
                            // Another worker published the same content-addressed source first.
                        }
                    } finally {
                        Files.deleteIfExists(temporary)
                    }
                }
            }
        }
        require(Files.isRegularFile(target) && Files.size(target) == size && sha256File(target) == hash) {
            "Managed source does not match the closed recording"
        }
        val totalTicks = readMetadata(target).second
        return RecoverySource(target.toAbsolutePath().normalize().toString(), size, hash, totalTicks, closed = true)
    }

    private fun journalPath(export: ReportRecordingExport): Path =
        recoveryRoot.resolve("${export.request.reportId}.json")

    private fun newJournal(export: ReportRecordingExport, stage: String): RecoveryJob {
        val now = Instant.now().toString()
        return RecoveryJob(
            reportId = export.request.reportId,
            requestId = export.request.requestId,
            matchId = export.request.matchId,
            recordingId = export.capture.recordingId.toString(),
            recordTick = export.capture.tick,
            stage = stage,
            createdAt = now,
            updatedAt = now,
        )
    }

    private fun readJournalIfExists(export: ReportRecordingExport): RecoveryJob? {
        val path = journalPath(export)
        if (!Files.exists(path)) return null
        return readJournal(path)
    }

    private fun writeInitialJournal(export: ReportRecordingExport) {
        val path = journalPath(export)
        if (Files.exists(path)) {
            val existing = readJournal(path)
            requireSameExport(existing, export)
            return
        }
        val job = newJournal(export, "WAITING_SOURCE")
        try {
            atomicWrite(path, json.encodeToString(job), replace = false)
        } catch (_: FileAlreadyExistsException) {
            requireSameExport(readJournal(path), export)
        }
    }

    private fun readJournal(path: Path): RecoveryJob {
        val job = json.decodeFromString(RecoveryJob.serializer(), Files.readString(path))
        require(job.schemaVersion == 1) { "Unsupported archive journal version" }
        require(canonicalUuid(job.reportId) && canonicalUuid(job.requestId) &&
            canonicalUuid(job.matchId) && canonicalUuid(job.recordingId)) { "Invalid archive journal UUID" }
        require(path.fileName.toString() == "${job.reportId}.json") { "Archive journal reportId mismatch" }
        require(job.recordTick >= 0L && job.attempts >= 0) { "Invalid archive journal tick or attempts" }
        require(job.stage in JOURNAL_STAGES) { "Unknown archive journal stage" }
        if (job.sha256 != null) {
            require(SHA256_REGEX.matches(job.sha256)) { "Invalid archive journal hash" }
            require(job.sizeBytes != null && job.sizeBytes > 0L) { "Invalid archive journal size" }
        }
        if (job.finalPath != null) {
            val expected = workRoot.resolve(job.recordingId).resolve("${job.reportId}.zip")
            require(Path.of(job.finalPath).toAbsolutePath().normalize() == expected) { "Archive journal final path mismatch" }
        }
        if (job.sidecarPath != null) {
            val expected = workRoot.resolve(job.recordingId).resolve("${job.reportId}.zip.json")
            require(Path.of(job.sidecarPath).toAbsolutePath().normalize() == expected) { "Archive journal sidecar path mismatch" }
        }
        if (job.source != null) {
            require(job.source.closed) { "Archive journal source is not closed" }
            require(job.source.sizeBytes > 0L && job.source.totalTicks > 0L) { "Invalid archive journal source" }
            require(SHA256_REGEX.matches(job.source.sha256)) { "Invalid archive journal source hash" }
            require(isWithin(sourceRoot, Path.of(job.source.path))) { "Archive journal source is outside managed sources" }
            if (job.window != null) {
                val expected = ExportWindow.create(job.source.totalTicks, job.recordTick)
                require(job.window == RecoveryWindow(expected.startTick, expected.endTick, expected.markerTick)) {
                    "Archive journal window mismatch"
                }
            }
        } else {
            require(job.stage == "WAITING_SOURCE" || job.stage == "FAILED" || job.stage == "UNAVAILABLE") {
                "Archive journal stage requires a closed source"
            }
        }
        if (job.window != null) {
            require(job.source != null && job.finalPath != null && job.sidecarPath != null) {
                "Archive journal window is incomplete"
            }
        }
        if (job.stage == "PROCESSING" || job.stage == "LOCAL_READY" ||
            job.stage == "UPLOAD_UNCONFIRMED" || job.stage == "CONFIRMED"
        ) {
            require(job.source != null && job.window != null && job.finalPath != null && job.sidecarPath != null) {
                "Archive journal stage is incomplete"
            }
        }
        if (job.stage == "CONFIRMED") {
            require(job.sha256 != null && job.sizeBytes != null) { "Confirmed archive journal has no digest" }
        }
        return job
    }

    private fun requireSameExport(job: RecoveryJob, export: ReportRecordingExport) {
        if (job.reportId != export.request.reportId || job.requestId != export.request.requestId ||
            job.matchId != export.request.matchId || job.recordingId != export.capture.recordingId.toString() ||
            job.recordTick != export.capture.tick
        ) {
            throw JournalConflictException("Archive journal belongs to another export")
        }
    }

    private fun updateJournal(
        export: ReportRecordingExport,
        stage: String,
        source: RecoverySource? = null,
        window: RecoveryWindow? = null,
        finalPath: Path? = null,
        sidecarPath: Path? = null,
        sha256: String? = null,
        sizeBytes: Long? = null,
        message: String? = null,
        incrementAttempts: Boolean = false,
    ): RecoveryJob = synchronized(journalMutex) {
        val path = journalPath(export)
        val current = if (Files.exists(path)) readJournal(path) else newJournal(export, stage)
        requireSameExport(current, export)
        // The first acknowledgement starts retention, including across restarts.
        if (current.stage == "CONFIRMED") return current
        val attempts = when {
            incrementAttempts -> current.attempts + 1
            stage == "PROCESSING" -> 0
            else -> current.attempts
        }
        val updated = current.copy(
            stage = stage,
            updatedAt = Instant.now().toString(),
            attempts = attempts,
            source = source ?: current.source,
            window = window ?: current.window,
            finalPath = finalPath?.toAbsolutePath()?.normalize()?.toString() ?: current.finalPath,
            sidecarPath = sidecarPath?.toAbsolutePath()?.normalize()?.toString() ?: current.sidecarPath,
            sha256 = sha256 ?: current.sha256,
            sizeBytes = sizeBytes ?: current.sizeBytes,
            message = message,
        )
        atomicWrite(path, json.encodeToString(updated), replace = true)
        updated
    }

    private fun updateJournalForCompletion(
        export: ReportRecordingExport,
        status: ReportRecordingStatus,
        message: String?,
    ): RecoveryJob = synchronized(journalMutex) {
        val path = journalPath(export)
        val current = if (Files.exists(path)) readJournal(path) else newJournal(export, status.name)
        requireSameExport(current, export)
        val stage = when (status) {
            ReportRecordingStatus.READY -> "CONFIRMED"
            ReportRecordingStatus.UNDETERMINED -> {
                if (current.stage == "WAITING_SOURCE" || current.stage == "PROCESSING") current.stage
                else "UPLOAD_UNCONFIRMED"
            }
            else -> status.name
        }
        updateJournal(export, stage = stage, message = message?.let(::safeMessage))
    }

    private fun canonicalUuid(value: String): Boolean = try {
        UUID.fromString(value).toString() == value
    } catch (_: Exception) {
        false
    }

    private fun isWithin(root: Path, path: Path): Boolean {
        val normalizedRoot = root.toAbsolutePath().normalize()
        val normalized = path.toAbsolutePath().normalize()
        if (!normalized.startsWith(normalizedRoot)) return false
        return try {
            val realRoot = if (Files.exists(normalizedRoot)) normalizedRoot.toRealPath() else normalizedRoot
            val relative = normalizedRoot.relativize(normalized)
            val expected = realRoot.resolve(relative).normalize()
            if (!expected.startsWith(realRoot)) return false
            if (Files.exists(normalized)) normalized.toRealPath().startsWith(realRoot) else true
        } catch (_: Exception) {
            false
        }
    }

    private fun acquireLock(key: ExportKey): JobLock? {
        Files.createDirectories(lockRoot)
        val channel = FileChannel.open(
            lockRoot.resolve("${key.reportId}.lock"),
            StandardOpenOption.CREATE,
            StandardOpenOption.WRITE,
        )
        try {
            val lock = channel.tryLock() ?: run {
                channel.close()
                return null
            }
            return JobLock(channel, lock)
        } catch (_: OverlappingFileLockException) {
            channel.close()
            return null
        } catch (error: Exception) {
            channel.close()
            throw error
        }
    }

    private fun releaseLock(key: ExportKey) {
        val jobLock = synchronized(stateLock) { runningLocks.remove(key) } ?: return
        try {
            jobLock.lock.close()
        } finally {
            jobLock.channel.close()
        }
    }

    // Keep the journal as a durable receipt. Shared sources have a separate lifetime.
    internal fun cleanupConfirmed(now: Instant) {
        if (!settings.enabled || closed || !Files.isDirectory(recoveryRoot, NOFOLLOW_LINKS)) return
        val root = workRoot.toRealPath()
        if (recoveryRoot.toRealPath() != root.resolve("recovery")) return
        val cutoff = now.minusSeconds(24 * 60 * 60L)
        Files.newDirectoryStream(recoveryRoot, "*.json").use { paths ->
            for (path in paths) {
                if (closed || Thread.currentThread().isInterrupted) return
                try {
                    if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) continue
                    val job = readJournal(path)
                    if (job.stage != "CONFIRMED" || Instant.parse(job.updatedAt) > cutoff) continue
                    val dir = workRoot.resolve(job.recordingId)
                    val zip = dir.resolve("${job.reportId}.zip")
                    val meta = dir.resolve("${job.reportId}.zip.json")
                    if (!Files.isRegularFile(meta, NOFOLLOW_LINKS)) continue
                    if (dir.toRealPath() != root.resolve(job.recordingId)) continue
                    val key = ExportKey(job.matchId, UUID.fromString(job.recordingId), job.reportId)
                    val lease = acquireLock(key) ?: continue
                    lease.channel.use {
                        lease.lock.use {
                            if (readJournal(path) == job) removeConfirmedFragment(job, zip, meta)
                        }
                    }
                } catch (error: Exception) {
                    logger.warn("Skipping report fragment cleanup for {} ({})", path.fileName, error.javaClass.simpleName)
                }
            }
        }
    }

    private fun removeConfirmedFragment(job: RecoveryJob, zip: Path, meta: Path) {
        require(Files.isRegularFile(meta, NOFOLLOW_LINKS))
        val sidecar = json.decodeFromString(Sidecar.serializer(), Files.readString(meta))
        require(sidecar.status == "READY" && sidecar.reportId == job.reportId &&
            sidecar.recordingId == job.recordingId && sidecar.matchId == job.matchId &&
            sidecar.recordTick == job.recordTick && sidecar.sha256 == job.sha256 &&
            sidecar.sizeBytes == job.sizeBytes)
        // A crash between deletes leaves only the verified sidecar for the next sweep.
        if (!Files.notExists(zip, NOFOLLOW_LINKS)) {
            require(Files.isRegularFile(zip, NOFOLLOW_LINKS) && Files.size(zip) == job.sizeBytes)
            require(sha256File(zip) == job.sha256)
            if (closed) return
            Files.delete(zip)
        }
        Files.delete(meta)
    }

    private fun restoreInterrupted() {
        if (closed) return
        synchronized(stateLock) {
            if (restoreStarted) return
            restoreStarted = true
        }
        if (!Files.isDirectory(recoveryRoot)) return
        val paths = try {
            Files.newDirectoryStream(recoveryRoot, "*.json").use { it.toList() }
        } catch (error: Exception) {
            logger.warn("Cannot scan archive recovery journals ({})", error.javaClass.simpleName)
            return
        }
        for (path in paths) {
            if (closed) return
            val job = try {
                readJournal(path)
            } catch (error: Exception) {
                logger.warn("Invalid archive journal {} ({})", path.fileName, error.javaClass.simpleName)
                quarantineJournal(path)
                continue
            }
            try {
                restoreJob(job)
            } catch (error: Exception) {
                // A structurally valid journal is evidence. Keep it for the next restart.
                logger.warn("Cannot schedule archive job {} ({})",
                    job.reportId, error.javaClass.simpleName)
            }
        }
    }

    private fun restoreJob(job: RecoveryJob) {
        if (job.stage in setOf("CONFIRMED", "FAILED", "UNAVAILABLE")) {
            val export = restoredExport(job, CompletableFuture.completedFuture(null))
            if (job.stage == "CONFIRMED" && job.sha256 != null) {
                val finalPath = workRoot.resolve(job.recordingId).resolve("${job.reportId}.zip")
                if (!Files.exists(finalPath)) {
                    if (runCatching { Instant.parse(job.updatedAt).plusSeconds(86400) > Instant.now() }.getOrDefault(true)) {
                        logger.warn("Confirmed archive report {} has no local ZIP; keeping confirmed state", job.reportId)
                    }
                } else {
                    runCatching {
                        require(sha256File(finalPath) == job.sha256 && Files.size(finalPath) == job.sizeBytes) {
                            "Confirmed archive changed on disk"
                        }
                    }.onFailure {
                        logger.warn("Confirmed archive report {} changed on disk; keeping confirmed state", job.reportId)
                    }
                }
            }
            val status = when (job.stage) {
                "CONFIRMED" -> ReportRecordingStatus.READY
                "FAILED" -> ReportRecordingStatus.FAILED
                else -> ReportRecordingStatus.UNAVAILABLE
            }
            complete(export, status, job.message)
            return
        }
        if (job.source == null) {
            val export = restoredExport(job, CompletableFuture.completedFuture(null))
            completeWithClientAsync(export, ReportRecordingStatus.UNAVAILABLE, "Recording was not closed before restart")
            return
        }
        val output = CompletableFuture.completedFuture(
            RestoredOutput(
                UUID.fromString(job.recordingId),
                RestoredOutputStatus.SAVED,
                Path.of(job.source.path),
                job.source.sizeBytes,
                null,
            ),
        )
        submitInternal(restoredExport(job, output), job)
    }

    private fun restoreValidFragment(export: ReportRecordingExport, job: RecoveryJob): VerifiedFragment? {
        val source = job.source ?: return null
        val window = job.window ?: return null
        val finalPath = workRoot.resolve(job.recordingId).resolve("${job.reportId}.zip")
        if (!Files.isRegularFile(finalPath)) return null
        val sidecarPath = finalPath.resolveSibling(finalPath.fileName.toString() + ".json")
        val expected = Sidecar(
            recordingId = job.recordingId,
            reportId = job.reportId,
            matchId = job.matchId,
            recordTick = job.recordTick,
            sourceTotalTicks = source.totalTicks,
            startTick = window.startTick,
            endTick = window.endTick,
            markerTick = window.markerTick,
            status = "PROCESSING",
            sourcePath = source.path,
            sourceSha256 = source.sha256,
            sourceSizeBytes = source.sizeBytes,
        )
        val verified = try {
            reuseVerified(finalPath, sidecarPath, expected)
        } catch (error: Exception) {
            logger.warn("Quarantining invalid archive fragment for report {} ({})",
                job.reportId, error.javaClass.simpleName)
            quarantineArtifact(finalPath, sidecarPath)
            return null
        } ?: return null
        if (job.sha256 != null &&
            (verified.sha256 != job.sha256 || verified.sizeBytes != job.sizeBytes)
        ) {
            logger.warn("Quarantining archive fragment that does not match journal for report {}", job.reportId)
            quarantineArtifact(finalPath, sidecarPath)
            return null
        }
        return VerifiedFragment(finalPath, verified)
    }

    private fun validateManagedSource(job: RecoveryJob) {
        val source = job.source ?: throw IOException("Archive journal has no closed source")
        val path = Path.of(source.path)
        require(isWithin(sourceRoot, path)) { "Recovery source is outside managed sources" }
        require(Files.isRegularFile(path) && Files.size(path) == source.sizeBytes && sha256File(path) == source.sha256) {
            "Recovery source is missing or changed"
        }
        val totalTicks = readMetadata(path).second
        require(totalTicks == source.totalTicks) { "Recovery source tick count mismatch" }
        val expected = ExportWindow.create(totalTicks, job.recordTick)
        require(job.window == RecoveryWindow(expected.startTick, expected.endTick, expected.markerTick)) {
            "Recovery window mismatch"
        }
    }

    private fun restoredExport(job: RecoveryJob, output: CompletableFuture<*>): ReportRecordingExport =
        ReportRecordingExport(
            request = ReportRecordingRequest(
                requestId = job.requestId,
                reportId = job.reportId,
                matchId = job.matchId,
                recordingId = job.recordingId,
                tick = job.recordTick,
            ),
            capture = ReportRecordingCapture(Unit, UUID.fromString(job.recordingId), job.recordTick),
            output = output,
            result = CompletableFuture(),
            markerStatus = ReportRecordingStatus.MARKED,
        )

    private fun quarantineArtifact(finalPath: Path, sidecarPath: Path) {
        val directory = recoveryRoot.resolve("quarantine")
        Files.createDirectories(directory)
        val suffix = System.nanoTime()
        for (path in listOf(finalPath, sidecarPath)) {
            if (Files.exists(path)) {
                Files.move(path, directory.resolve("${path.fileName}.$suffix"), StandardCopyOption.ATOMIC_MOVE)
            }
        }
    }

    private fun quarantineJournal(path: Path) {
        runCatching {
            val directory = recoveryRoot.resolve("quarantine")
            Files.createDirectories(directory)
            Files.move(path, directory.resolve("${path.fileName}.${System.nanoTime()}"), StandardCopyOption.ATOMIC_MOVE)
        }.onFailure { error ->
            logger.warn("Cannot quarantine archive journal {} ({})", path, error.javaClass.simpleName)
        }
    }

    private data class PreparedExport(
        val export: ReportRecordingExport,
        val source: RecoverySource,
        val window: ExportWindow,
        val finalPath: Path,
        val sidecarPath: Path,
        val expected: Sidecar,
    )

    private class PermanentArchiveException(
        val status: ReportRecordingStatus,
        message: String,
    ) : IOException(message)

    private data class JobLock(val channel: FileChannel, val lock: FileLock)

    private enum class RestoredOutputStatus { SAVED }

    private data class RestoredOutput(
        val recordingId: UUID,
        val status: RestoredOutputStatus,
        val path: Path?,
        val sizeBytes: Long,
        val message: String?,
    )

    private data class ExportKey(val matchId: String, val recordingId: UUID, val reportId: String)

    private data class OutputInfo(
        val status: String,
        val path: Path?,
        val sizeBytes: Long,
        val message: String?,
    )

    private data class VerifiedFile(val sha256: String, val sizeBytes: Long)

    private data class VerifiedFragment(val path: Path, val verified: VerifiedFile)

    private class JournalConflictException(message: String) : IllegalStateException(message)

    private data class ExportWindow(
        val startTick: Long,
        val endTick: Long,
        val markerTick: Long,
    ) {
        companion object {
            fun create(totalTicks: Long, tick: Long): ExportWindow {
                require(tick >= 0L && tick < totalTicks) { "Report tick is outside the recording" }
                val start = maxOf(0L, tick - 2_400L)
                val end = minOf(totalTicks, tick + 1_200L)
                return ExportWindow(start, end, tick - start)
            }
        }
    }

    private companion object {
        const val MAX_METADATA_BYTES = 16L * 1024L * 1024L
        const val MAX_LOCK_RETRIES = 40
        const val LOCK_RETRY_DELAY_MS = 200L
        const val CLOSE_WAIT_SECONDS = 5L
        val SHA256_REGEX = Regex("[0-9a-f]{64}")
        val JOURNAL_STAGES = setOf(
            "WAITING_SOURCE",
            "PROCESSING",
            "LOCAL_READY",
            "UPLOAD_UNCONFIRMED",
            "CONFIRMED",
            "FAILED",
            "UNAVAILABLE",
        )
    }
}

@Serializable
private data class Sidecar(
    val recordingId: String,
    val reportId: String,
    val matchId: String? = null,
    val recordTick: Long,
    val sourceTotalTicks: Long,
    val startTick: Long,
    val endTick: Long,
    val markerTick: Long,
    val status: String,
    val sha256: String? = null,
    val sizeBytes: Long? = null,
    val sourcePath: String? = null,
    val sourceSha256: String? = null,
    val sourceSizeBytes: Long? = null,
)

@Serializable
private data class RecoveryJob(
    val schemaVersion: Int = 1,
    val reportId: String,
    val requestId: String,
    val matchId: String,
    val recordingId: String,
    val recordTick: Long,
    val stage: String,
    val createdAt: String,
    val updatedAt: String,
    val attempts: Int = 0,
    val source: RecoverySource? = null,
    val window: RecoveryWindow? = null,
    val finalPath: String? = null,
    val sidecarPath: String? = null,
    val sha256: String? = null,
    val sizeBytes: Long? = null,
    val message: String? = null,
)

@Serializable
private data class RecoverySource(
    val path: String,
    val sizeBytes: Long,
    val sha256: String,
    val totalTicks: Long,
    val closed: Boolean,
)

@Serializable
private data class RecoveryWindow(
    val startTick: Long,
    val endTick: Long,
    val markerTick: Long,
)

data class ReportFlashbackExportResult(
    val sourceTotalTicks: Long,
    val startTick: Long,
    val endTick: Long,
    val markerTick: Long,
    val durationTicks: Long,
    val reportId: String,
)

fun interface ReportFlashbackExporter {
    fun export(input: Path, complaintTick: Long, reportId: String, output: Path): ReportFlashbackExportResult
}

/** Lazy optional reflection bridge; no Neoplay class is loaded until an export is attempted. */
private class ReflectiveReportFlashbackExporter : ReportFlashbackExporter {
    private val method = lazy {
        Class.forName("com.miofeather.neoplay.util.flashback.FlashbackExporter").getMethod(
            "export",
            Path::class.java,
            Long::class.javaPrimitiveType,
            String::class.java,
            Path::class.java,
        )
    }

    fun ensureAvailable() {
        method.value
    }

    override fun export(
        input: Path,
        complaintTick: Long,
        reportId: String,
        output: Path,
    ): ReportFlashbackExportResult {
        val result = try {
            method.value.invoke(null, input, complaintTick, reportId, output)
        } catch (error: InvocationTargetException) {
            throw error.targetException
        }
        return ReportFlashbackExportResult(
            sourceTotalTicks = result.javaClass.getMethod("getSourceTotalTicks").invoke(result) as Long,
            startTick = result.javaClass.getMethod("getStartTick").invoke(result) as Long,
            endTick = result.javaClass.getMethod("getEndTick").invoke(result) as Long,
            markerTick = result.javaClass.getMethod("getMarkerTick").invoke(result) as Long,
            durationTicks = result.javaClass.getMethod("getDurationTicks").invoke(result) as Long,
            reportId = result.javaClass.getMethod("getReportId").invoke(result) as String,
        )
    }
}

private fun ReportRecordingRequest.reportId(): UUID = UUID.fromString(reportId)

private fun safeMessage(value: String): String = buildString(value.length) {
    for (char in value) append(if (Character.isISOControl(char)) ' ' else char)
}.trim().take(1_000)
