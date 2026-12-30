package ru.lavafrai.svogame.velocity.match

import com.velocitypowered.api.proxy.Player
import net.kyori.adventure.text.Component
import kotlinx.coroutines.*
import kotlinx.coroutines.future.await
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ru.lavafrai.svogame.shared.models.*
import ru.lavafrai.svogame.shared.models.configs.*
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.match.*
import ru.lavafrai.svogame.shared.models.match.ServerPhase.*
import ru.lavafrai.svogame.shared.models.responses.GameFinishedResponse
import ru.lavafrai.svogame.shared.redis.RedisPaths
import ru.lavafrai.svogame.velocity.*
import ru.lavafrai.svogame.velocity.connector.*
import ru.lavafrai.svogame.velocity.matchmaking.*
import ru.lavafrai.svogame.velocity.util.*
import java.util.UUID

/** Commands, lobby requests, timers and server replies share a single order of state changes.
 * Slow world replacement runs outside the lock. Check its ID again when it completes. */
class MatchCoordinator(val plugin: SvoVelocityPlugin) {
    val flow = PublicFlow(plugin.configHolder.config)
    internal val lobbyEndpoint = LobbyEndpoint(this)
    val presets = PresetStore()
    val config get() = flow.config
    val catalog get() = plugin.eventServerCatalog.capabilities()
    val scope get() = plugin.pluginScope
    val connector get() = plugin.connector
    val logger get() = plugin.logger
    val draft get() = checkNotNull(flow.draft) { "Нет состава" }
    val lobby get() = plugin.lobbyServer.playersConnected.map { it.toPlayerId() }
    val membership get() = plugin.server.allPlayers.mapNotNull { p ->
        plugin.squads.getSquadId(p.uniqueId)?.let { p.toPlayerId() to it }
    }.toMap()
    val editor = MapEditor(this)
    private val lock = Mutex()
    private val store = SessionStore(plugin.jedisHolder)
    private var synced = false
    private val transfers = java.util.concurrent.ConcurrentHashMap<UUID, Job>()
    private var launchJob: Job? = null
    private var spec: MatchBootSpec? = null
    private var game: OngoingGame? = null
    private var startedAt = 0L
    private var prepareSent = false
    private var cancelRequested = false
    private var finishAt: Long? = null
    private var internalPhase: String?
        get() = flow.internalPhase
        set(value) { flow.internalPhase = value }
    private var initialized = false
    @Volatile var view = MatchView()
        private set
    @Volatile var lastError: String? = null
        private set

    private fun updateView() {
        val before = view
        val after = snapshot()
        view = after
        plugin.pictures.refresh(flow, presets.entries)
        val draft = after.draft ?: return
        if (draft.preset.mode == "extraction" || after.phase !in setOf(DRAFT, STARTING, IN_GAME)) return
        if (!before.synced || before.draft?.roster === draft.roster) return
        // Only committed changes reach this point. A preview, status poll or reconnect must stay silent.
        val old = before.draft?.roster
        val roster = draft.roster
        for (id in roster.participants()) {
            if (old?.sideOrObserver(id) == roster.sideOrObserver(id) && before.draft?.preset?.mode == draft.preset.mode) continue
            val player = plugin.server.getPlayer(id.uuid).orElse(null) ?: continue
            val label = TeamLabel.resolve(id, roster)
            runCatching { player.sendMessage(Component.text("Ваша сторона — ${label.name}", label.color)) }
                .onFailure { logger.warn("Cannot notify player {} of assignment", id.uuid, it) }
        }
    }

    fun snapshot() = MatchView(flow.phase, flow.draft, flow.ready.toSet(), flow.ballot, flow.matchId,
            game, editor.current, flow.last != null, flow.undo != null, internalPhase, synced)

    suspend fun <T> serial(block: suspend MatchCoordinator.() -> T): T = lock.withLock {
        try { block() } finally { updateView() }
    }

    fun start(listenEvents: Boolean = true) {
        check(!initialized)
        initialized = true
        presets.install(presets.read(config) { logger.warn("Preset artwork: {}", it) })
        plugin.pictures.refresh(flow, presets.entries)
        if (listenEvents) subscribeEvents()
        lobbyEndpoint.start()
        startVoiceSquads()
        scope.launch {
            var nextSync = 0L
            var nextCatalog = 0L
            while (isActive) {
                try {
                    val now = System.currentTimeMillis()
                    if (now >= nextCatalog) {
                        plugin.eventServerCatalog.refresh()
                        nextCatalog = now + config.tuning.catalogRefreshSeconds * 1000L
                    }
                    serial {
                        if (!synced || now >= nextSync) {
                            reconcile()
                            nextSync = now + config.recovery.syncIntervalSeconds * 1000L
                        }
                        tick()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    report(e)
                }
                delay(config.tuning.clockIntervalMs.toLong())
            }
        }
    }

    fun subscribeEvents() = scope.launch {
        for (event in connector.eventChannel) {
            try {
                serial {
                    when (event) {
                        is GameServerEvent.GameFinished -> finish(event.event)
                        is GameServerEvent.RosterChanged -> if (flow.matchId?.toString() == event.matchId) reconcile()
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { report(e) }
        }
    }

    fun report(e: Throwable) {
        val message = e.message ?: e.javaClass.simpleName
        if (lastError != message) logger.warn("Match coordinator: {}", message, e)
        lastError = message
    }

    fun disconnected(player: Player) = scope.launch {
        serial {
            val id = player.toPlayerId()
            if (plugin.server.getPlayer(id.uuid).orElse(null)?.let { it !== player } == true) return@serial
            cancelTransfer(player.uniqueId)
            if (id in flow.ready) flow.setReady(id, false, System.currentTimeMillis())
            if (flow.waiting.remove(id)) persist()
        }
    }

    suspend fun reload(section: String) {
        require(section in setOf("all", "config", "schedule", "presets", "catalog"))
        if (section == "catalog") {
            connector.edit(ru.lavafrai.svogame.shared.models.requests.EditStopRequest(
                action = "refresh", requestId = UUID.randomUUID().toString())).getOrThrow()
            plugin.eventServerCatalog.refresh()
            return
        }
        val next = when (section) {
            "schedule" -> config.copy(schedule = tryToLoadConfig().schedule)
            "presets" -> config
            else -> tryToLoadConfig()
        }
        require(config.redisUrl == next.redisUrl && config.lobbyServerName == next.lobbyServerName &&
            config.gameServerName == next.gameServerName) { "Изменение Redis или имён серверов требует перезапуска Velocity" }
        val entries = if (section in setOf("all", "presets")) presets.read(next) else presets.entries
        next.voting.presets.forEach { id ->
            val selected = requireNotNull(entries[id]) { "Нет пресета $id" }
            require(selected.mode != "extraction") { "Extraction запускается вручную" }
        }
        if (catalog.runtimeEnabled) entries.forEach { (id, value) ->
            runCatching { value.effective(catalog) }.getOrElse { error("$id.json: ${it.message}") }
        }
        val reconnect = next.timeouts != config.timeouts
        if (reconnect) plugin.jedisHolder.reconfigure(next)
        plugin.configHolder.install(next)
        flow.config = next
        if (section in setOf("config", "all")) {
            flow.minimumOverride = null
            flow.shuffleOverride = null
        }
        presets.install(entries)
        lastError = null
        refreshPhase()
    }

    /** A broken map or preset must not prevent administrators from repairing the catalog. */
    fun refreshPhase() {
        try { tick() }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { report(e) }
    }

    private fun refreshPresence(now: Long) {
        if (flow.phase !in setOf(STARTING, IN_GAME) || !flow.allowLateJoin) return
        val online = plugin.server.allPlayers.mapTo(hashSetOf()) { it.toPlayerId() }
        if (flow.observeConnections(online, now)) persist()
    }

    fun tick() {
        if (!synced) return
        val now = System.currentTimeMillis()
        if (flow.phase == FINISHING && now >= (finishAt ?: Long.MAX_VALUE)) {
            release()
            return
        }
        if (flow.phase in setOf(STARTING, IN_GAME)) refreshPresence(now)
        if (flow.phase !in listOf(LOBBY, VOTING, DRAFT)) return
        if (flow.ready.isNotEmpty()) {
            val here = lobby.toSet()
            (flow.ready - here).forEach { flow.setReady(it, false, now) }
        }
        flow.tick(now, catalog, presets.entries)
        if (flow.phase == DRAFT) {
            flow.fillDraft { membership }
            if (now >= (draft.autoStartMs ?: Long.MAX_VALUE)) {
                try { launchMatch() }
                catch (e: Exception) {
                    if (flow.phase == DRAFT) flow.clear()
                    throw e
                }
            }
        }
    }

    fun setup(value: Preset, source: String? = null) {
        require(flow.phase == LOBBY || flow.phase == DRAFT)
        val next = if (flow.phase == LOBBY) Draft.from(value, catalog)
        else {
            val old = draft
            require(old.autoStartMs == null || value.mode != "extraction")
            if (old.preset.mode == value.mode) old.resize(value, catalog)
            else {
                val fresh = Draft.from(value, catalog).copy(public = old.public, autoStartMs = old.autoStartMs)
                if (value.mode == "extraction") fresh.copy(public = false)
                else fresh.copy(roster = fresh.roster.copy(spectators = old.roster.spectators))
                    .distribute(old.roster.participants(), membership, previous = flow.rotationHistory)
            }
        }
        if (flow.phase == LOBBY) flow.clear()
        else if (draft.roster != next.roster) flow.keepAdminAssignments()
        flow.phase = DRAFT
        flow.undo = null
        flow.draft = next.copy(initial = value, source = source)
    }

    fun replaceDraft(next: Draft, remember: Boolean = true) {
        require(flow.phase == DRAFT)
        if (remember) flow.undo = draft
        if (draft.roster != next.roster || draft.pins != next.pins) flow.keepAdminAssignments()
        flow.draft = next
    }

    fun rematch(available: Set<PlayerId>) {
        val previous = checkNotNull(flow.last)
        val base = previous.roster.participants().filterNot { it in available }
            .fold(previous.copy(public = false, autoStartMs = null)) { d, id -> d.assign(id, null) }
        val next = if (flow.shuffle && previous.preset.mode != "extraction") {
            base.distribute(base.roster.participants(), membership, reroll = true,
                previous = previous.roster.fighterTeams())
        } else base
        setup(previous.preset, previous.source)
        replaceDraft(next, false)
        if (next != base) flow.undo = base
    }

    fun distribution(action: String): Draft {
        val pool = (draft.roster.participants() + flow.ready + if (action == "all") lobby else emptyList()).distinct()
        return draft.distribute(pool, membership, action in setOf("reroll", "random"), action == "random",
            previous = flow.rotationHistory)
    }

    fun distribute(action: String) {
        require(flow.phase == DRAFT && draft.preset.mode != "extraction")
        if (action == "undo") {
            val previous = checkNotNull(flow.undo) { "Нет предыдущего распределения" }
            replaceDraft(draft.copy(roster = previous.roster, pins = previous.pins), false)
            flow.undo = null
            return
        }
        replaceDraft(distribution(action))
    }

    internal fun persist() {
        val durable = flow.phase in setOf(STARTING, IN_GAME, FINISHING, EDITING)
        store.save(SessionRecord(if (durable) flow.phase else LOBBY, spec, flow.draft.takeIf { durable },
            flow.waiting.toList(), startedAt, prepareSent, finishAt, editor.current, flow.last, cancelRequested,
            previousTeams = flow.previousTeams, offlineSince = flow.offlineSince))
    }

    fun launchMatch() {
        check(synced && flow.phase == DRAFT) { "Для запуска нужен драфт и связь с сервером" }
        val original = draft
        val prepared = if (draft.preset.mode == "extraction") {
            plugin.buildExtractionBootSpec(MapId(draft.preset.map), draft.roster.spectators)
                .also { require(it.roster.sides.isNotEmpty()) { "Нет участников Extraction" } }
        } else {
            val grouped = Matchmaker.groupSides(draft.roster, membership)
            draft.copy(roster = grouped).boot(UUID.randomUUID(), catalog)
        }
        val remote = store.remote().state
        check(remote.match == null && remote.map == null) { "Игровой сервер занят, выполните /svo status debug" }
        if (original.autoStartMs != null && !flow.enabled(System.currentTimeMillis())) { flow.clear(); return }
        val frozen = draft.copy(preset = draft.preset.effective(catalog), roster = prepared.roster, autoStartMs = null)
        val now = System.currentTimeMillis()
        store.save(SessionRecord(STARTING, prepared, frozen, startedAt = now, last = flow.last,
            previousTeams = flow.previousTeams))
        flow.clear()
        spec = prepared
        flow.phase = STARTING
        flow.matchId = prepared.matchId
        flow.draft = frozen
        flow.allowLateJoin = frozen.preset.descriptor(catalog).lateJoin
        startedAt = now
        frozen.roster.participants().forEach { plugin.returns.reserve(it.uuid) }
        logger.info("Starting {} {} with {} participants", prepared.modeId, prepared.matchId, prepared.roster.participants().size)
        launchJob = scope.launch {
            val result = connector.pregameWipe(prepared.modeId, prepared.mapId.id, prepared)
            serial {
                if (flow.matchId != prepared.matchId || flow.phase != STARTING) return@serial
                if (result.isFailure) {
                    report(result.exceptionOrNull()!!)
                    if (result.exceptionOrNull() is DomainErrors.PregameWipeFailed ||
                        result.exceptionOrNull() is IllegalStateException) abortStart()
                    else reconcile()
                } else {
                    val confirmed = plugin.eventServerCatalog.refresh()
                    if (confirmed.preparedMatchId == prepared.matchId.toString()) prepare(prepared)
                    else reconcile()
                }
            }
        }
    }

    private fun prepare(boot: MatchBootSpec) {
        if (prepareSent || cancelRequested) return
        prepareSent = true
        try { persist() } catch (e: Exception) { prepareSent = false; throw e }
        launchJob = scope.launch {
            val result = connector.prepareGame(boot.modeId,
                boot.roster.sides.firstOrNull { it.id == "attack" }?.players.orEmpty(),
                boot.roster.sides.firstOrNull { it.id == "defense" }?.players.orEmpty(),
                boot.roster.spectators, boot)
            serial {
                if (flow.phase != STARTING || flow.matchId != boot.matchId) return@serial
                result.fold({ activate(it) }, {
                    report(it)
                    if (it is DomainErrors.PrepareGameFailed && store.remote().state.match == null) abortStart()
                    else reconcile()
                })
            }
        }
    }

    private fun abortStart() {
        check(flow.phase == STARTING)
        val id = flow.matchId
        logger.info("Start {} aborted", id)
        reset()
    }

    private fun reset() {
        store.save(SessionRecord(LOBBY, last = flow.last, previousTeams = flow.previousTeams))
        flow.clear()
        startedAt = 0
        game = null
        spec = null
        finishAt = null
        cancelRequested = false
        prepareSent = false
        internalPhase = null
        launchJob = null
    }

    private suspend fun activate(current: OngoingGame) {
        require(flow.matchId == null || flow.matchId == current.gameId) { "Игровой сервер подтвердил другой матч" }
        val boot = current.matchBootSpec ?: MatchBootSpec(current.gameId, current.modeId, MapId(current.mapInfo.mapId),
            current.ctfRoster())
        require(current.modeId == boot.modeId && current.gameId == boot.matchId)
        if (spec != null) require(boot.mapId == spec!!.mapId && boot.modeId == spec!!.modeId)
        if (boot.modeId == GameModeIds.TRIGGER) TriggerSides.validate(boot.roster)
        if (boot.modeId == GameModeIds.CTF) boot.roster.validateCtf()
        require(current.players.toSet() == boot.roster.participants().toSet())
        val before = game?.players.orEmpty().toSet()
        val previous = flow.draft?.takeIf { flow.matchId == current.gameId }
        val value = previous?.preset ?: Preset(boot.mapId.id, boot.mapId.id, boot.modeId.value,
            boot.roster.sides.size, boot.ruleOverrides())
        val restored = previous ?: Draft(value, public = boot.isPublic(), roster = boot.roster)
        flow.draft = restored.copy(roster = boot.roster)
        flow.phase = IN_GAME
        flow.matchId = current.gameId
        flow.allowLateJoin = catalog.installedModes.singleOrNull { it.id == current.modeId }?.lateJoin == true
        game = current
        spec = boot
        flow.waiting.removeAll(current.players.toSet())
        internalPhase = if (current.expectedPreparationsEnd.toEpochMilliseconds() > System.currentTimeMillis())
            "Preparation" else "Game"
        persist()
        if (cancelRequested) { control("cancel"); return }
        logger.info("Active {} {} with {} participants", current.modeId, current.gameId, current.players.size)
        val added = current.players - before
        val removed = before - current.players.toSet()
        removed.forEach { cancelTransfer(it.uuid) }
        if (removed.isNotEmpty()) plugin.returns.request(current.gameId, removed.map { it.uuid })
        added.forEach { plugin.returns.reserve(it.uuid) }
        if (added.isNotEmpty()) sendToGame(current.gameId, added)
        drainQueue()
    }

    fun cancelTransfer(id: UUID) {
        transfers.remove(id)?.cancel()
    }

    /** Retry a failed initial connection only. A successful manual /server ends the ticket too. */
    private fun sendToGame(id: UUID, players: Collection<PlayerId>) {
        val settings = config
        val expected = players.toSet()
        val ctf = draft.preset.mode == "ctf"
        for (player in plugin.lobbyServer.playersConnected) {
            val user = player.toPlayerId()
            if (user !in expected) continue
            val job = scope.launch(start = CoroutineStart.LAZY) {
                delay(settings.tuning.transferDelayMs.toLong())
                repeat(settings.recovery.transferAttempts) { attempt ->
                    if (attempt > 0) delay(settings.recovery.transferRetrySeconds * 1000L)
                    try {
                        val request = serial {
                            if (flow.phase != IN_GAME || flow.matchId != id || user !in draft.roster.participants() ||
                                plugin.server.getPlayer(user.uuid).orElse(null) !== player ||
                                player.currentServer.orElse(null)?.server != plugin.lobbyServer) return@serial null
                            if (ctf) runCatching {
                                plugin.jedisHolder.pooled().setex(RedisPaths.DUEL_LOBBY_SPAWN_TELEPORT_PREFIX + user.uuid,
                                    settings.recovery.spawnTeleportSeconds.toLong(), "1")
                            }.onFailure { report(it) }
                            player.createConnectionRequest(plugin.gameServer).connect()
                        } ?: return@launch
                        val result = withTimeoutOrNull(settings.timeouts.connectSeconds * 1000L) { request.await() }
                        if (result?.isSuccessful == true || player.currentServer.orElse(null)?.server == plugin.gameServer)
                            return@launch
                    } catch (e: CancellationException) {
                        currentCoroutineContext().ensureActive()
                    } catch (e: Exception) {
                        logger.warn("Transfer {} to {} failed ({})", user.uuid, id, e.javaClass.simpleName)
                    }
                }
                report(IllegalStateException("Не удалось подключить ${player.username} к матчу $id"))
            }
            transfers.put(user.uuid, job)?.cancel()
            job.invokeOnCompletion { transfers.remove(user.uuid, job) }
            job.start()
        }
    }

    fun initialLobbyConnection(player: Player) = scope.launch {
        serial {
            val current = flow.matchId ?: return@serial
            val id = player.toPlayerId()
            if (flow.phase == IN_GAME && id in draft.roster.participants()) sendToGame(current, setOf(id))
        }
    }

    fun setAccess(value: Boolean) {
        require(flow.phase in setOf(STARTING, IN_GAME) && flow.allowLateJoin) { "Вход недоступен" }
        val previous = draft
        val queue = flow.waiting.toList()
        flow.draft = draft.copy(public = value)
        if (!value) flow.waiting.clear()
        try { persist() } catch (e: Exception) {
            flow.draft = previous
            flow.waiting.addAll(queue)
            throw e
        }
    }

    suspend fun join(id: PlayerId, matchId: String?, preferred: String? = null) {
        require(flow.matchId != null && flow.matchId.toString() == matchId && flow.phase in setOf(STARTING, IN_GAME))
        if (id in draft.roster.participants() || id in flow.waiting) return
        require(draft.public && flow.allowLateJoin && id in lobby && !cancelRequested) { "Вход закрыт" }
        if (flow.phase == STARTING) {
            require(preferred == null || preferred == "auto") { "Выбор команды доступен после запуска матча" }
            flow.waiting.add(id)
            try { persist() } catch (e: Exception) { flow.waiting.remove(id); throw e }
        } else change(id, preferred ?: "auto", publicJoin = true)
    }

    private suspend fun drainQueue() {
        if (flow.waiting.isEmpty() || flow.phase != IN_GAME || cancelRequested) return
        for (id in flow.waiting.toList()) {
            if (draft.public && flow.allowLateJoin && id in lobby && id !in draft.roster.participants()) {
                try { change(id, "auto", publicJoin = true) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { report(e); break }
            }
            flow.waiting.remove(id)
        }
        persist()
    }

    suspend fun change(id: PlayerId, team: String?, pin: Boolean = false, publicJoin: Boolean = false) {
        require(flow.phase in setOf(DRAFT, IN_GAME))
        val current = draft.roster.sideOrObserver(id)
        require(!publicJoin || (flow.phase == IN_GAME && current == null && team != null))
        val squad = if ((team == "auto" || publicJoin) && current == null) plugin.squads.forAssignment(id.uuid)
            else membership[id]
        val player = plugin.server.getPlayer(id.uuid).orElse(null)
        require(current != null || player != null) { "Игрок вне сети" }
        if (flow.phase == DRAFT) {
            val target = when {
                team != "auto" -> team
                current != null -> current
                draft.preset.mode == "extraction" -> null
                else -> draft.roster.sides.firstOrNull { squad in it.squads }?.id
                    ?: JoinBalance.from(draft.roster).choose(null)
            }
            val assigned = draft.assign(id, target, pin || id.uuid.toString() in draft.pins)
            val grouped = Matchmaker.groupSides(assigned.roster, membership)
            if (target == null) {
                flow.ready.remove(id)
                flow.undo = null
            }
            replaceDraft(assigned.copy(roster = grouped), target != null)
            return
        }
        val active = requireNotNull(game)
        require(active.modeId != GameModeIds.EXTRACTION)
        if (current == team || (team == "auto" && current != null)) return
        if (publicJoin) require(id in lobby) { "Игрок вне лобби" }
        val now = System.currentTimeMillis()
        refreshPresence(now)
        val change = Matchmaker.request(draft.roster, active.gameId, id, player?.username ?: id.uuid.toString(),
            team ?: OBSERVERS, current != null, squad, flow.balance(now), publicJoin).copy(remove = team == null)
        val next = if (active.modeId == GameModeIds.TRIGGER) active.applyTriggerChange(change) else active.applyCtfChange(change)
        connector.changePlayer(change).getOrThrow()
        game = next
        spec = next.matchBootSpec
        flow.draft = draft.copy(roster = next.matchBootSpec?.roster ?: next.ctfRoster())
        flow.waiting.remove(id)
        if (team == null) {
            cancelTransfer(id.uuid)
            plugin.returns.request(active.gameId, listOf(id.uuid))
        } else {
            plugin.returns.reserve(id.uuid)
            if (current == null) sendToGame(active.gameId, listOf(id))
        }
        persist()
    }

    suspend fun cancel() {
        when (flow.phase) {
            VOTING, DRAFT -> flow.clear()
            STARTING -> {
                if (!prepareSent) {
                    launchJob?.cancel()
                    abortStart()
                } else {
                    cancelRequested = true
                    persist()
                    reconcile()
                }
            }
            IN_GAME -> control("cancel")
            else -> error("Нет запуска или матча")
        }
    }

    suspend fun control(action: String, winner: String? = null) {
        check(flow.phase == IN_GAME)
        val id = checkNotNull(flow.matchId)
        if (winner != null) require(draft.roster.sides.any { it.id == winner }) { "Неизвестная сторона" }
        connector.control(id, action, winner).getOrThrow()
        cancelRequested = false
        if (action == "skipprep") {
            internalPhase = "Game"
        } else {
            val result = store.remote().result?.takeIf { it.game.gameId == id }
            finish(result ?: GameFinishedResponse(null, checkNotNull(game),
                System.currentTimeMillis() + config.tuning.resultsSeconds * 1000L))
        }
    }

    private fun finish(result: GameFinishedResponse) {
        if (flow.matchId != result.game.gameId || flow.phase !in setOf(STARTING, IN_GAME, FINISHING)) return
        if (flow.phase != FINISHING) {
            flow.phase = FINISHING
            draft.roster.participants().forEach { cancelTransfer(it.uuid) }
            flow.waiting.clear()
            game = result.game
            flow.result = result.game.result
            finishAt = result.returnAfterMs
            flow.last = flow.draft
            if (flow.result?.reason != "cancelled" && draft.preset.mode != "extraction") {
                flow.previousTeams = (result.game.matchBootSpec?.roster ?: draft.roster).fighterTeams()
            }
            persist()
            plugin.showGameFinishedMessage(result.winner, result.game.result, draft.roster, draft.public)
        }
        if (System.currentTimeMillis() >= checkNotNull(finishAt)) release()
    }

    private fun release() {
        val id = requireNotNull(flow.matchId)
        val players = draft.roster.participants().map { it.uuid }
        reset()
        plugin.returns.request(id, players)
        logger.info("Released {} participants of {}", players.size, id)
    }

    internal suspend fun reconcile() {
        val remote = store.remote()
        if (!synced) {
            val record = store.load()
            if (record != null) {
                flow.phase = record.phase
                flow.draft = presets.restore(record.draft)
                flow.last = presets.restore(record.last)
                flow.previousTeams = record.previousTeams ?: record.last?.takeUnless { it.preset.mode == "extraction" }
                    ?.roster?.fighterTeams().orEmpty()
                flow.offlineSince = record.offlineSince
                flow.waiting.addAll(record.queued)
                spec = record.spec
                flow.matchId = spec?.matchId
                flow.allowLateJoin = catalog.installedModes.any { it.id == spec?.modeId && it.lateJoin }
                // A restart may fall between persisting the intent and publishing PREPARE.
                // The same match ID is idempotent on Game. Never wipe a prepared world twice.
                prepareSent = record.prepareSent && (remote.state.match != null || record.cancelRequested)
                cancelRequested = record.cancelRequested
                startedAt = record.startedAt
                finishAt = record.finishAt
                editor.restore(record.editor)
            }
            synced = true
        }
        val id = flow.matchId
        val active = remote.state.match
        if (id != null && id == remote.result?.game?.gameId) {
            finish(remote.result)
            return
        }
        if (active != null) {
            if (active.game.gameId != id && id != null) {
                error("ID игры на сервере отличается от сохранённого. Проверьте /svo status debug")
            }
            if (flow.phase == FINISHING) return
            if (active.game.result != null) return
            if (active.game != game || flow.phase != IN_GAME) activate(active.game)
            if (flow.phase == IN_GAME) {
                internalPhase = active.stage() ?: internalPhase
                if (cancelRequested) control("cancel") else drainQueue()
            }
            return
        }
        if (flow.phase == EDITING || remote.state.editSessionId != null) {
            editor.reconcile(remote.state)
            return
        }
        if (flow.phase == STARTING) {
            if (!prepareSent && catalog.preparedMatchId == id?.toString()) prepare(checkNotNull(spec))
            else if (remote.state.matchId == null && !isLaunching() &&
                System.currentTimeMillis() - startedAt > config.recovery.startupGraceSeconds * 1000L) {
                report(IllegalStateException("Нет подтверждения запуска $id, игровой сервер свободен"))
                abortStart()
            }
        }
        if (flow.phase == IN_GAME && game == null)
            report(IllegalStateException("На игровом сервере нет состояния $id, ожидается подтверждение завершения"))
    }

    private fun isLaunching() = launchJob?.isActive == true
}
