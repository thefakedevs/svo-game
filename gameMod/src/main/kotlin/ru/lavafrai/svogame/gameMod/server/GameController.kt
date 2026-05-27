package ru.lavafrai.svogame.gameMod.server

import com.mojang.logging.LogUtils
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.minecraft.core.registries.Registries
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerBossEvent
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.BossEvent
import net.minecraft.world.entity.EntityType
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import net.minecraftforge.common.MinecraftForge
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import ru.lavafrai.svogame.gameMod.api.events.FlagStandUpdatedEvent
import ru.lavafrai.svogame.gameMod.api.events.GameEndedEvent
import ru.lavafrai.svogame.gameMod.api.events.GamePhaseChangedEvent
import ru.lavafrai.svogame.gameMod.api.events.GameResumedEvent
import ru.lavafrai.svogame.gameMod.api.events.GameStartedEvent
import ru.lavafrai.svogame.gameMod.mc.entity.FlagUtils
import org.koin.core.context.startKoin
import ru.lavafrai.svogame.gameMod.NotificationManager
import ru.lavafrai.svogame.gameMod.SvoGameMod
import ru.lavafrai.svogame.gameMod.data.GameConstants
import ru.lavafrai.svogame.gameMod.data.GamePhase
import ru.lavafrai.svogame.gameMod.data.GameServerState
import ru.lavafrai.svogame.gameMod.data.TeamManager
import ru.lavafrai.svogame.gameMod.di.gameModule
import ru.lavafrai.svogame.gameMod.mc.entity.FlagEntity
import ru.lavafrai.svogame.gameMod.network.EventServerCommand
import ru.lavafrai.svogame.gameMod.restarter.ServerRestarter
import ru.lavafrai.svogame.gameMod.startup.StartupConnector
import ru.lavafrai.svogame.gameMod.util.randomOne
import ru.lavafrai.svogame.shared.models.Coordinates
import ru.lavafrai.svogame.shared.models.MapInfoResult
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.requests.AddPlayerRequest
import ru.lavafrai.svogame.shared.models.requests.PregameWipeRequest
import ru.lavafrai.svogame.shared.models.requests.PrepareGameRequest
import kotlinx.datetime.Clock
import net.minecraft.world.level.GameType
import ru.lavafrai.svogame.gameMod.listeners.OvertimeGameListener
import ru.lavafrai.svogame.gameMod.listeners.SafezoneListener
import ru.lavafrai.svogame.gameMod.listeners.ServerGameListener
import ru.lavafrai.svogame.gameMod.listeners.TeamListener
import ru.lavafrai.svogame.gameMod.mode.ActiveModeGuard
import ru.lavafrai.svogame.gameMod.network.NetworkConnector
import ru.lavafrai.svogame.gameMod.util.toCoordinates
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Duration.Companion.milliseconds

class GameController(
    mod: SvoGameMod,
    val server: MinecraftServer,
): KoinComponent {
    private val logger = LogUtils.getLogger()
    private val scope = mod.gameModScope
    private val restarter by inject<ServerRestarter>()
    private val startup by inject<StartupConnector>()
    private val network by inject<NetworkConnector>()
    lateinit var state: GameServerState
    val teams = TeamManager(server)
    val notification by inject<NotificationManager>()

    private var phaseJob: Job? = null
    private var endJob: Job? = null
    private var overtimeJob: Job? = null
    // Храним ссылки на BossBar, чтобы избежать наложения при переключении фаз
    private var prepBoss: ServerBossEvent? = null
    private var gameBoss: ServerBossEvent? = null
    private var overtimeBoss: ServerBossEvent? = null

    // SafezoneListener для защиты безопасных зон
    private lateinit var safezoneListener: SafezoneListener

    fun isStateInitialized(): Boolean {
        return this::state.isInitialized
    }

    fun isCtfActive(): Boolean = ActiveModeGuard.isCtfActive()

    init {
        instance = this

        startKoin {
            modules(gameModule(this@GameController, server))
        }

        logger.info("[${SvoGameMod.MOD_ID}] GameController initialized")
        MinecraftForge.EVENT_BUS.register(this)
        MinecraftForge.EVENT_BUS.register(ServerGameListener(this))
        MinecraftForge.EVENT_BUS.register(OvertimeGameListener(this))
        MinecraftForge.EVENT_BUS.register(TeamListener(this))
        
        try {
            safezoneListener = SafezoneListener(this)
            MinecraftForge.EVENT_BUS.register(safezoneListener)
            logger.info("[${SvoGameMod.MOD_ID}] SafezoneListener registered successfully")
        } catch (e: Exception) {
            logger.error("[${SvoGameMod.MOD_ID}] Failed to register SafezoneListener", e)
        }

        scope.launch {
            val redisConnector by inject<NetworkConnector>()
            redisConnector.events.consumeEach { event ->
                when (event) {
                    is EventServerCommand.WipeRequest -> { onWipeRequest(event.request) }
                    is EventServerCommand.PrepareGame -> { onPrepareGame(event.request) }
                    is EventServerCommand.AddPlayer -> { onAddPlayer(event.request) }
                }
            }
        }

        onServerStarting()
    }

    fun onServerStarting() {
        logger.info("Server starting event received")

        val loadedState = network.loadStateOrNull()
        this.state = loadedState
        ActiveModeGuard.setFromState(loadedState)
        logger.info("Loaded saved state: $loadedState")
        when (loadedState) {
            is GameServerState.AwaitingWipe -> {
                logger.info("Server was awaiting pregame wipe response. Requesting wipe and restarting.")
                network.respondWipeCompleted()
                turnState(GameServerState.Idle)
            }
            is GameServerState.InGame -> {
                // Re-arm timers according to the saved game timeline
                logger.info("Game was restored from storage. Firing GameResumedEvent.")
                MinecraftForge.EVENT_BUS.post(GameResumedEvent(loadedState.game))
                scheduleJobsForCurrentState()
            }
            else -> {}
        }
    }

    fun onWipeRequest(request: PregameWipeRequest) {
        logger.info("Received wipe request $request")
        startup.requestWipe(request.map)
        turnState(GameServerState.AwaitingWipe(request.map))
        restarter.requestRestart()
    }

    fun onPrepareGame(request: PrepareGameRequest) {
        logger.info("Received prepare game request: $request")
        if (state !is GameServerState.Idle) {
            logger.warn("Cannot prepare game while not in Idle state, current state: $state")
            network.respondGamePrepared(success = false, message = "Server is not in Idle state", ongoingGame = null)
            return
        }
        val now = Clock.System.now()
        val mapInfo = startup.loadMapInfo()
        if (mapInfo !is MapInfoResult.Success) {
            logger.warn("Cannot prepare game, map info load failed: $mapInfo")
            network.respondGamePrepared(success = false, message = "Map info load failed: ${(mapInfo as MapInfoResult.Error).errorMessage}", ongoingGame = null)
            return
        }
        val ongoingGame = OngoingGame(
            gameId = request.gameId,
            startTime = now,
            players = request.players,
            attackTeam = request.attackTeam,
            defenseTeam = request.defenseTeam,
            spectatorTeam = request.spectatorTeam,
            expectedEnd = now + GameConstants.TOTAL_GAME_DURATION,
            expectedPreparationsEnd = now + GameConstants.PREPARATIONS_PHASE_DURATION,
            mapInfo = mapInfo,
        )
        network.respondGamePrepared(success = true, message = null, ongoingGame = ongoingGame)
        prepareWorld()
        // Start the game in Preparation phase by default
        turnState(GameServerState.InGame(ongoingGame, GamePhase.Preparation))
    }

    fun onAddPlayer(request: AddPlayerRequest) {
        logger.info("Received add player request: $request")
        val currentState = state
        if (currentState !is GameServerState.InGame) {
            logger.warn("Cannot add player while not in InGame state, current state: $currentState")
            network.respondAddPlayer(success = false, message = "Server is not in InGame state")
            return
        }

        val game = currentState.game
        val playerId = request.player
        val team = request.team

        // Check if player is already in the game
        if (game.players.any { it.uuid == playerId.uuid }) {
            logger.warn("Player ${playerId.uuid} is already in the game")
            network.respondAddPlayer(success = false, message = "Player is already in the game")
            return
        }

        // Add player to the appropriate team list
        val updatedGame = when (team) {
            SvoTeam.Attack -> game.copy(
                players = game.players + playerId,
                attackTeam = game.attackTeam + playerId
            )
            SvoTeam.Defense -> game.copy(
                players = game.players + playerId,
                defenseTeam = game.defenseTeam + playerId
            )
            SvoTeam.Spectators -> game.copy(
                players = game.players + playerId,
                spectatorTeam = game.spectatorTeam + playerId
            )
        }

        // Update state with the new game — must go through turnState() to keep timers alive.
        // Direct assignment would create a new game object reference, breaking all coroutine
        // loop guards that check `st.game == game` (data class structural equality).
        val updatedState = currentState.copy(game = updatedGame)
        turnState(updatedState)

        // Always assign the scoreboard team by name — works even before the player joins,
        // so all listeners that check team membership see the correct team on first join event.
        teams.addPlayerToTeamByName(request.playerName, team)
        logger.info("Player ${request.playerName} pre-assigned to scoreboard team ${team.name}")

        // If player is already online, fully prepare and teleport them
        val player = server.playerList.getPlayer(playerId.uuid)
        if (player != null) {
            preparePlayer(player)
            teleportPlayerToSpawn(player)
            logger.info("Player ${player.name.string} prepared and teleported to spawn for team ${team.name}")
        } else {
            logger.info("Player ${request.playerName} added to game but is not online yet — team pre-assigned, will be prepared on join")
        }

        network.respondAddPlayer(success = true, message = null)
        logger.info("Player ${playerId.uuid} successfully added to team ${team.name}")
    }

    fun beginGameOrTechnicalDefeat(game: OngoingGame) {
        val st = state as? GameServerState.InGame
        val stand = st?.defenseFlagStand
        if (stand == null) {
            logger.warn("Defense flag stand is not placed by game start — awarding technical victory to Attack.")
            finishGame(SvoTeam.Attack)
            return
        }

        val now = Clock.System.now()
        val adjustedGame = if (now < game.expectedPreparationsEnd) {
            val newExpectedEnd = now + GameConstants.GAME_PHASE_DURATION
            logger.info("Preparation ended early. Adjusting game end time from ${game.expectedEnd} to $newExpectedEnd")
            game.copy(expectedEnd = newExpectedEnd)
        } else {
            game
        }

        turnState(GameServerState.InGame(adjustedGame, GamePhase.Game, stand))
        teleportAttackPlayersIfTooFar(adjustedGame)
        notification.notifyGameEndTime(adjustedGame.expectedEnd)
        notification.notifyGameStarted()
    }

    private fun turnState(state: GameServerState) {
        val oldState = this.state
        logger.info("Transitioning to state: $state")
        ActiveModeGuard.setFromState(state)

        // Event Firing Logic
        if (oldState !is GameServerState.InGame && state is GameServerState.InGame) {
             // Started a new game
             MinecraftForge.EVENT_BUS.post(GameStartedEvent(state.game))
        }

        if (oldState is GameServerState.InGame && state is GameServerState.InGame) {
            if (oldState.phase != state.phase) {
                MinecraftForge.EVENT_BUS.post(GamePhaseChangedEvent(state.game, oldState.phase, state.phase))
            }
        }

        this.state = state
        if (state is GameServerState.Idle) {
            network.clearState()
            teams.clearAllSvoTeams()
        } else network.storeState(state)

        cancelTimers()
        scheduleJobsForCurrentState()

        // Если вошли в фазу Game — спавним флаг на стенде (если он задан и флаг ещё не в мире)
        if (state is GameServerState.InGame && state.phase == GamePhase.Game) {
            spawnFlagAtDefenseStandIfAvailable()
        }
    }

    private fun scheduleJobsForCurrentState() {
        val current = state
        if (current !is GameServerState.InGame) return

        val now = Clock.System.now()
        val game = current.game

        // Phase switch handling
        if (now >= game.expectedPreparationsEnd && current.phase != GamePhase.Game && current.phase != GamePhase.Overtime) {
            logger.info("Preparation phase is over. Switching to Game phase.")
            beginGameOrTechnicalDefeat(game)
            return
        }
        if (current.phase == GamePhase.Preparation) {
            val untilPrepEnd: Duration = game.expectedPreparationsEnd - now
            if (untilPrepEnd.isPositive()) {
                logger.info("Scheduling preparation phase end in $untilPrepEnd (with BossBar countdown)")
                phaseJob = scope.launch {
                    showPreparationCountdownBossBar(game, untilPrepEnd)
                    val st = state
                    if (st is GameServerState.InGame && st.game == game && st.phase == GamePhase.Preparation) {
                        logger.info("Preparation phase ended by timer. Switching to Game phase.")
                        beginGameOrTechnicalDefeat(game)
                    }
                }
            } else {
                // overdue, switch immediately
                beginGameOrTechnicalDefeat(game)
                return
            }
        }

        // Auto-finish handling — планируем таймер только если мы уже в основной фазе Game.
        if (current.phase == GamePhase.Game) {
            val untilEnd: Duration = game.expectedEnd - now
            if (untilEnd.isPositive()) {
                logger.info("Scheduling game end in $untilEnd (phase=Game)")
                endJob = scope.launch {
                    phaseJob?.join()
                    delay(300.milliseconds)
                    phaseJob?.join()

                    // НОВОЕ: ждём до момента, когда останется 30 минут
                    val remaining = game.expectedEnd - Clock.System.now()
                    if (remaining > 30.minutes) {
                        val waitTime = remaining - 30.minutes
                        logger.info("Waiting $waitTime before showing game BossBar (30 min threshold)")
                        delay(waitTime)
                    }

                    // Показываем BossBar только если осталось 30 минут или меньше
                    showGameCountdownBossBar(game)

                    val st = state
                    if (st is GameServerState.InGame && st.game == game) {
                        logger.info("Game time exceeded. Checking for overtime conditions.")
                        // Проверяем, держит ли игрок атаки флаг
                        if (isFlagCarriedByAttackTeam()) {
                            logger.info("Attack team carrier has flag. Starting overtime.")
                            startOvertime(game)
                        } else {
                            logger.info("Attack team does not have flag. Defense wins by timeout.")
                            finishGame(SvoTeam.Defense)
                            notification.notifyDefenseWinByTimeout()
                        }
                    }
                }
            } else {
                logger.info("Game end time already exceeded at startup. Auto-finishing with Defense victory immediately.")
                finishGame(SvoTeam.Defense)
                notification.notifyDefenseWinByTimeout()
            }
        }

        // Overtime phase handling
        if (current.phase == GamePhase.Overtime && current.overtimeStartTime != null) {
            logger.info("Scheduling overtime monitoring (indefinite until flag is delivered or not picked up)")
            overtimeJob = scope.launch {
                while (true) {
                    val st = state
                    if (st !is GameServerState.InGame || st.game != game || st.phase != GamePhase.Overtime) break

                    // Проверяем, держит ли атака флаг
                    val attackHasFlag = isFlagCarriedByAttackTeam()

                    if (!attackHasFlag) {
                        // Флаг больше не в руках атаки - проверяем, был ли он доставлен или упал
                        val stFinal = state
                        if (stFinal is GameServerState.InGame && stFinal.phase == GamePhase.Overtime) {
                            logger.info("Flag no longer with attack team during overtime.")
                            // Если флаг был сброшен и таймер запущен, он будет в flagDroppedTime
                            // Если флаг был доставлен, уже будет вызван onFlagDelivered()
                            // Если просто потеряли флаг - это ошибка, но защита побеждает
                            if (stFinal.flagDroppedTime == null) {
                                // Флаг потерян, не был сброшен - защита побеждает
                                logger.info("Flag lost without being dropped. Defense wins.")
                                finishGame(SvoTeam.Defense)
                            }
                        }
                        break
                    }

                    delay(1.seconds)
                }
            }
        }
    }

    private fun cancelTimers() {
        logger.info("Cancelling existing phase and end timers")
        phaseJob?.cancel()
        phaseJob = null
        endJob?.cancel()
        endJob = null
        overtimeJob?.cancel()
        overtimeJob = null
    }

    private fun prepareWorld() {
        teams.prepareTeams()
    }

    fun preparePlayer(player: ServerPlayer) {
        player.heal(20.0f)
        player.foodData.foodLevel = 20
        player.removeAllEffects()
        addPlayerToTeamIfRequired(player)
        if (teams.getPlayerTeam(player) == SvoTeam.Spectators) {
            player.setGameMode(GameType.SPECTATOR)
        }
    }

    private fun addPlayerToTeamIfRequired(player: ServerPlayer) {
        if (teams.getPlayerTeam(player) != null) return
        val game = getOngoingGameOrNull() ?: return
        when {
            game.attackTeam.any { it.uuid == player.uuid } -> teams.addPlayerToTeam(player, SvoTeam.Attack)
            game.defenseTeam.any { it.uuid == player.uuid } -> teams.addPlayerToTeam(player, SvoTeam.Defense)
            game.spectatorTeam.any { it.uuid == player.uuid } -> teams.addPlayerToTeam(player, SvoTeam.Spectators)
            else -> teams.addPlayerToTeam(player, SvoTeam.Spectators)
        }
    }

    fun finishGame(wonTeam: SvoTeam?) {
        when (wonTeam) {
            SvoTeam.Attack -> notification.notifyTeamVictory(SvoTeam.Attack)
            SvoTeam.Defense -> notification.notifyTeamVictory(SvoTeam.Defense)
            SvoTeam.Spectators -> notification.sendGenericMessage("Spectators cannot win")
            null -> notification.sendGenericMessage("Game ended in a draw")
        }

        if (state !is GameServerState.InGame) {
            logger.warn("Cannot finish game while not in InGame state, current state: $state")
            return
        }
        val game = (state as GameServerState.InGame).game
        MinecraftForge.EVENT_BUS.post(GameEndedEvent(game, wonTeam))

        logger.info("Finishing game, won team: $wonTeam")
        turnState(GameServerState.Idle)
        scope.launch {
            delay(10.seconds)
            network.respondGameFinished(wonTeam, game)
        }
    }

    fun getOngoingGameOrNull(): OngoingGame? {
        return (state as? GameServerState.InGame)?.game
    }

    fun teleportPlayerToSpawn(player: ServerPlayer) {
        val game = getOngoingGameOrNull() ?: return
        val team = teams.getPlayerTeam(player) ?: return
        val spawnPos = when (team) {
            SvoTeam.Attack -> game.mapInfo.attackRespawn
            SvoTeam.Defense -> game.mapInfo.defenseRespawn
            SvoTeam.Spectators -> toCoordinates(server.overworld(), server.overworld().sharedSpawnPos)
        }
        val level = server.overworld() // TODO: support multiple dimensions
        player.teleportTo(
            level,
            spawnPos.x.toDouble() + 0.5,
            spawnPos.y.toDouble() + 0.5,
            spawnPos.z.toDouble() + 0.5,
            player.yRot,
            player.xRot
        )
    }

    /**
     * Телепортирует игроков атаки на спавн, если они находятся дальше 20 блоков от attackRespawnZone
     */
    private fun teleportAttackPlayersIfTooFar(game: OngoingGame) {
        val attackRespawnZone = game.mapInfo.attackRespawnZone
        val maxDistance = 20.0

        for (playerId in game.players) {
            val player = server.playerList.getPlayer(playerId.uuid) ?: continue

            if (teams.getPlayerTeam(player) != SvoTeam.Attack) {
                continue
            }

            val playerX = player.x
            val playerY = player.y
            val playerZ = player.z

            // Вычисляем расстояние до ближайшей точки attackRespawnZone
            val closestX = playerX.coerceIn(attackRespawnZone.minX.toDouble(), attackRespawnZone.maxX.toDouble())
            val closestY = playerY.coerceIn(attackRespawnZone.minY.toDouble(), attackRespawnZone.maxY.toDouble())
            val closestZ = playerZ.coerceIn(attackRespawnZone.minZ.toDouble(), attackRespawnZone.maxZ.toDouble())

            val distanceSquared = (playerX - closestX) * (playerX - closestX) +
                                  (playerY - closestY) * (playerY - closestY) +
                                  (playerZ - closestZ) * (playerZ - closestZ)

            if (distanceSquared > maxDistance * maxDistance) {
                logger.info("Attack player ${player.name.string} is too far from attackRespawnZone (distance=${kotlin.math.sqrt(distanceSquared)}). Teleporting to spawn.")
                teleportPlayerToSpawn(player)
            }
        }
    }

    // === New logic for defense flag stand ===
    fun updateDefenseFlagStand(coords: Coordinates?) {
        val st = state
        if (st is GameServerState.InGame) {
            val updated = st.copy(defenseFlagStand = coords)
            logger.info("Updating defense flag stand position: $coords")
            // Сохраняем стейт и перезапускаем таймеры без изменения фазы
            this.state = updated
            network.storeState(updated)
            MinecraftForge.EVENT_BUS.post(FlagStandUpdatedEvent(coords))
        }
    }

    private fun spawnFlagAtDefenseStandIfAvailable() {
        val st = state as? GameServerState.InGame ?: return
        val stand = st.defenseFlagStand ?: run {
            logger.info("Defense flag stand not set — skipping flag spawn")
            return
        }
        val levelKey: ResourceKey<Level> = ResourceLocation.tryParse(stand.dimension)
            ?.let { rl -> ResourceKey.create(Registries.DIMENSION, rl) }
            ?: Level.OVERWORLD
        val serverLevel: ServerLevel = server.getLevel(levelKey) ?: run {
            logger.warn("Dimension ${stand.dimension} not found, falling back to overworld.")
            server.overworld()
        }

        // Проверим, нет ли уже флага рядом со стендом, чтобы не дублировать
        val aabb = AABB(
            stand.x - 2.0, stand.y - 2.0, stand.z - 2.0,
            stand.x + 2.0, stand.y + 4.0, stand.z + 2.0
        )
        val existing = serverLevel.getEntitiesOfClass(FlagEntity::class.java, aabb)
        if (existing.isNotEmpty()) {
            logger.info("Flag already exists near the stand, skipping spawn")
            return
        }

        val entityType: EntityType<FlagEntity> = SvoGameMod.Companion.Entities.FLAG.get()
        val flag: FlagEntity = entityType.create(serverLevel) ?: run {
            logger.error("Failed to create FlagEntity instance")
            return
        }
        val spawnX = stand.x.toDouble() + 0.5
        val spawnY = stand.y.toDouble() + 1.0
        val spawnZ = stand.z.toDouble() + 0.5
        flag.moveTo(spawnX, spawnY, spawnZ, 0f, 0f)
        val added = serverLevel.addFreshEntity(flag)
        logger.info("Flag spawn ${if (added) "succeeded" else "failed"} at ($spawnX, $spawnY, $spawnZ) in ${serverLevel.dimension().location()}")
    }

    // Показ обратного отсчета до конца подготовки через BossBar. Обновляет прогресс и время каждую секунду.
    private suspend fun showPreparationCountdownBossBar(game: OngoingGame, initialRemaining: Duration) {
        val boss = ServerBossEvent(
            Component.translatable("bossbar.preparation.text"),
            BossEvent.BossBarColor.BLUE,
            BossEvent.BossBarOverlay.PROGRESS
        )
        // Сохраняем ссылку, чтобы можно было явно скрыть при необходимости
        prepBoss = boss
        boss.isVisible = true

        val totalMs = initialRemaining.inWholeMilliseconds.coerceAtLeast(1)
        var fiveMinNotified = initialRemaining < 5.minutes
        try {
            while (true) {
                val st = state
                if (st !is GameServerState.InGame || st.game != game || st.phase != GamePhase.Preparation) break

                val now = Clock.System.now()
                val remaining = game.expectedPreparationsEnd - now
                if (!remaining.isPositive()) break

                // Добавляем всех текущих игроков к BossBar (на случай, если кто-то присоединился)
                server.playerList.players.forEach { player ->
                    boss.addPlayer(player)
                }

                // Обновляем прогресс и подпись
                val prog = (remaining.inWholeMilliseconds.toDouble() / totalMs.toDouble())
                    .coerceIn(0.0, 1.0)
                    .toFloat()
                boss.progress = prog
                boss.name = Component.translatable("bossbar.preparation.text_replace", formatDurationMMSS(remaining))

                if (!fiveMinNotified && remaining <= 5.minutes) {
                    notification.notifyFiveMinutesToPreparationEnd()
                    fiveMinNotified = true
                }

                delay(1.seconds)
            }
        } finally {
            // Скрываем/очищаем BossBar при переходе фазы/отмене
            boss.isVisible = false
            server.playerList.players.forEach { player ->
                boss.removePlayer(player)
            }
            if (prepBoss === boss) prepBoss = null
        }
    }

    // Показ обратного отсчета до конца игры через BossBar. Обновляет прогресс и время каждую секунду.
    private suspend fun showGameCountdownBossBar(game: OngoingGame) {
        // Сначала ждём явного перехода в фазу Game. Не показываем BossBar во время подготовки.
        while (true) {
            val stNow = state
            if (stNow !is GameServerState.InGame || stNow.game != game) {
                return
            }
            if (stNow.phase == GamePhase.Game) break
            delay(250)
        }

        val remaining = game.expectedEnd - Clock.System.now()
        if (remaining > 30.minutes) {
            logger.info("Game has more than 30 minutes remaining, not showing BossBar yet")
            return
        }

        // Убедимся, что подготовительный BossBar полностью скрыт (на всякий случай)
        prepBoss?.let { pb ->
            try {
                pb.isVisible = false
                server.playerList.players.forEach { player -> pb.removePlayer(player) }
            } finally {
                if (prepBoss === pb) prepBoss = null
            }
        }

        // На данном этапе мы в фазе Game для нужной игры — создаём BossBar и запускаем отсчёт,
        // который считает прогресс относительно длительности основной фазы (без подготовки).
        val boss = ServerBossEvent(
            Component.translatable("bossbar.game.text"),
            BossEvent.BossBarColor.YELLOW,
            BossEvent.BossBarOverlay.PROGRESS
        )
        gameBoss = boss
        boss.isVisible = true

        val totalDisplayDuration = 30.minutes.inWholeMilliseconds.coerceAtLeast(1)
        var fiveMinNotified = remaining <= 5.minutes
        try {
            while (true) {
                val st = state
                if (st !is GameServerState.InGame || st.game != game || st.phase != GamePhase.Game) break

                val now = Clock.System.now()
                val remainingNow = game.expectedEnd - now
                if (!remainingNow.isPositive()) break

                // Добавляем всех текущих игроков к BossBar
                server.playerList.players.forEach { player ->
                    boss.addPlayer(player)
                }

                // Прогресс от 30 минут (100%) до 0 (0%)
                val prog = (remainingNow.inWholeMilliseconds.toDouble() / totalDisplayDuration.toDouble())
                    .coerceIn(0.0, 1.0)
                    .toFloat()
                boss.progress = prog
                boss.name = Component.translatable("bossbar.game.text_replace", formatDurationMMSS(remainingNow))

                if (!fiveMinNotified && remainingNow <= 5.minutes) {
                    notification.notifyFiveMinutesToGameEnd()
                    fiveMinNotified = true
                }

                delay(1.seconds)
            }
        } finally {
            boss.isVisible = false
            server.playerList.players.forEach { player ->
                boss.removePlayer(player)
            }
            if (gameBoss === boss) gameBoss = null
        }
    }

    private fun startOvertime(game: OngoingGame) {
        val current = state as? GameServerState.InGame ?: return
        logger.info("Starting overtime phase")

        val overtimeStart = Clock.System.now()
        val newState = current.copy(
            phase = GamePhase.Overtime,
            overtimeStartTime = overtimeStart,
            flagDroppedTime = null
        )

        turnState(newState)
        notification.broadcastChat(Component.translatable("overtime.started"))

        // Запускаем боссбар в корутине (turnState уже запустил scheduleJobsForCurrentState)
        scope.launch {showOvertimeBossBar(game)}
    }

    private suspend fun showOvertimeBossBar(game: OngoingGame) {
        val st = state
        if (st !is GameServerState.InGame || st.phase != GamePhase.Overtime) {
            return
        }

        // Скрываем игровой BossBar
        gameBoss?.let { gb ->
            try {
                gb.isVisible = false
                server.playerList.players.forEach { player -> gb.removePlayer(player) }
            } finally {
                if (gameBoss === gb) gameBoss = null
            }
        }

        val boss = ServerBossEvent(
            Component.translatable("bossbar.overtime.text"),
            BossEvent.BossBarColor.RED,
            BossEvent.BossBarOverlay.PROGRESS
        )
        overtimeBoss = boss
        boss.isVisible = true
        boss.progress = 1.0f // Полная шкала, так как время не ограничено

        try {
            while (true) {
                val stateCurrent = state
                if (stateCurrent !is GameServerState.InGame || stateCurrent.game != game || stateCurrent.phase != GamePhase.Overtime) break

                // Добавляем всех текущих игроков к BossBar
                server.playerList.players.forEach { player ->
                    boss.addPlayer(player)
                }

                // Обновляем прогресс и текст в зависимости от состояния флага
                val flagDroppedTime = stateCurrent.flagDroppedTime
                if (flagDroppedTime != null) {
                    // Флаг сброшен - показываем прогресс 10-секундного таймера
                    val timePassed = Clock.System.now() - flagDroppedTime
                    val timeRemaining = GameConstants.FLAG_PICKUP_TIMEOUT - timePassed

                    if (timeRemaining.isPositive()) {
                        // Вычисляем прогресс от 100% к 0%
                        val progress = (timeRemaining.inWholeMilliseconds.toDouble() /
                                       GameConstants.FLAG_PICKUP_TIMEOUT.inWholeMilliseconds.toDouble())
                            .coerceIn(0.0, 1.0)
                            .toFloat()
                        boss.progress = progress
                        boss.name = Component.translatable("bossbar.overtime.text")
                    } else {
                        // Таймер истёк
                        boss.progress = 0.0f
                        boss.name = Component.translatable("bossbar.overtime.time_ended")
                    }
                } else {
                    // Флаг в руках - полная шкала
                    boss.progress = 1.0f
                    boss.name = Component.translatable("bossbar.overtime.text")
                }

                delay(100.milliseconds)
            }
        } finally {
            boss.isVisible = false
            server.playerList.players.forEach { player ->
                boss.removePlayer(player)
            }
            if (overtimeBoss === boss) overtimeBoss = null
        }
    }

    fun onFlagDropped() {
        val st = state as? GameServerState.InGame ?: return
        if (st.phase != GamePhase.Overtime) return
        if (st.flagDroppedTime != null) return // Уже был сброшен

        logger.info("Flag was dropped during overtime. Starting overtime countdown.")
        val nowDropped = Clock.System.now()
        val newState = st.copy(flagDroppedTime = nowDropped)

        // Запускаем таймер на 10 секунд для поднятия флага
        scope.launch {
            delay(GameConstants.FLAG_PICKUP_TIMEOUT)

            val stCurrent = state as? GameServerState.InGame ?: return@launch
            if (stCurrent.phase != GamePhase.Overtime) return@launch
            if (stCurrent.flagDroppedTime == null) return@launch

            // Если флаг не был поднят за 10 секунд, атака проиграла
            val timePassed = Clock.System.now() - stCurrent.flagDroppedTime
            if (timePassed >= GameConstants.FLAG_PICKUP_TIMEOUT) {
                logger.info("Flag was not picked up within 10 seconds. Defense wins.")
                finishGame(SvoTeam.Defense)
            }
        }

        turnState(newState)
    }

    fun onFlagPickedUp() {
        val st = state as? GameServerState.InGame ?: return
        if (st.phase != GamePhase.Overtime) return

        logger.info("Flag was picked up during overtime. Resetting timeout.")
        val newState = st.copy(flagDroppedTime = null)
        turnState(newState)
    }

    fun onFlagDelivered() {
        val st = state as? GameServerState.InGame ?: return
        if (st.phase != GamePhase.Overtime) return

        logger.info("Flag was delivered to defense stand during overtime. Attack wins!")
        finishGame(SvoTeam.Attack)
    }

    private fun isFlagCarriedByAttackTeam(): Boolean {
        val st = state as? GameServerState.InGame ?: return false

        // Проверяем у каждого игрока атаки есть ли флаг
        for (attackPlayer in st.game.attackTeam) {
            val serverPlayer = server.playerList.getPlayer(attackPlayer.uuid) ?: continue
            if (FlagUtils.isCarryingFlag(serverPlayer)) {
                return true
            }
        }

        return false
    }

    private fun formatDurationMMSS(d: Duration): String {
        val totalSeconds = d.inWholeSeconds.coerceAtLeast(0)
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return "%d:%02d".format(minutes, seconds)
    }

    companion object {
        private var instance: GameController? = null

        fun getInstance(): GameController? {
            return instance
        }
    }
}
