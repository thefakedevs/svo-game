package ru.lavafrai.svogame.gameMod.trigger

import kotlinx.datetime.Clock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerBossEvent
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.BossEvent
import net.minecraft.world.scores.ScoreHolder
import net.neoforged.neoforge.common.NeoForge
import ru.lavafrai.svogame.gameMod.common.map.CommonMapServerState
import ru.lavafrai.svogame.gameMod.shared.api.MapZone
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.MatchState
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.runtime.TriggerPayoutEvent
import ru.lavafrai.svogame.shared.models.MapId
import ru.lavafrai.svogame.shared.models.MapInfoResult
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.toPlayerId
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.match.*
import ru.lavafrai.svogame.shared.models.requests.AddPlayerRequest
import ru.lavafrai.svogame.shared.models.requests.PrepareGameRequest
import kotlin.time.Duration.Companion.seconds

/** One instance per match. Mutated only on the Minecraft server thread. */
class TriggerMatch private constructor(
    private val server: MinecraftServer,
    initial: OngoingGame,
    private val round: TriggerRound,
) : AutoCloseable {
    private var game = initial
    private val spec get() = requireNotNull(game.matchBootSpec)
    private val map = validateTriggerMap(game.mapInfo, spec.roster)
    private val teams = TriggerTeams(server, map, spec.roster)
    private val eligibility = TriggerEligibility(game.mapInfo)
    private val counts = round.scores.mapValuesTo(linkedMapOf()) { 0 }
    private val bar = ServerBossEvent(Component.empty(), BossEvent.BossBarColor.BLUE, BossEvent.BossBarOverlay.PROGRESS)
    private var provider: AutoCloseable? = null
    val preparing get() = round.preparing
    val phase get() = round.phase
    val status get() = "$phase · ${(round.remaining + SECOND - 1) / SECOND} с · " +
        round.scores.entries.joinToString("   ") { (side, score) -> "$side $score/${round.rules.scoreLimit} (${counts[side]})" }

    init {
        round.rules.validate()
        require(round.scores.keys == teams.roster.sides.map { it.id }.toSet()) { "Состав не совпадает со счётом" }
        require(round.ticks in 0 until round.rules.timeoutSeconds * SECOND && round.preparationLeft >= 0)
    }

    fun open() {
        provider = teams.install()
        for (player in server.playerList.players.toList()) join(player)
        updateTimer()
    }

    fun join(player: ServerPlayer) = attach(player, spawn = true)

    private fun attach(player: ServerPlayer, spawn: Boolean) {
        teams.assign(player, spawn)
        sendHud(hud(), player)
        if (round.timerVisible) bar.addPlayer(player)
    }

    fun leave(player: ServerPlayer) {
        round.presence[player.stringUUID]?.interrupt()
        eligibility.remove(player.uuid)
        bar.removePlayer(player)
    }

    internal fun respawnTarget(player: ServerPlayer) = teams.target(player)

    fun teleportToSpawn(player: ServerPlayer) = teams.teleport(player)

    fun afterRespawn(player: ServerPlayer) {
        leave(player)
        // The new entity has already been placed by PlayerRespawnPositionEvent.
        attach(player, spawn = false)
    }

    /** /team join uses the same side transition as Velocity, once per online player.
     * Scoreboard entries for other objectives, mobs and offline names are left alone. */
    fun joinScoreboardTeam(team: String, targets: Collection<ScoreHolder>): Boolean {
        val side = when {
            team == TeamManager.SPECTATOR_TEAM_NAME -> TriggerSides.OBSERVER
            team.startsWith(TeamManager.TRIGGER_TEAM_PREFIX) -> team.removePrefix(TeamManager.TRIGGER_TEAM_PREFIX)
                .takeIf { id -> teams.roster.sides.any { it.id == id } } ?: return false
            else -> return false
        }
        var changed = false
        val board = server.overworld().scoreboard
        for (target in targets) {
            val player = server.playerList.getPlayerByName(target.scoreboardName) ?: continue
            if (board.getPlayersTeam(player.scoreboardName)?.name != team) continue
            val id = player.uuid.toPlayerId()
            val previous = teams.roster.sideOf(player.uuid)
                ?: TriggerSides.OBSERVER.takeIf { id in teams.roster.spectators }
            if (previous == side) continue
            updateRoster(AddPlayerRequest(id, player.scoreboardName, SvoTeam.Spectators, side,
                game.gameId.toString(), transfer = id in game.players))
            changed = true
        }
        return changed
    }

    fun updateRoster(request: AddPlayerRequest) {
        val id = request.player
        val oldSide = teams.roster.sideOf(id.uuid)
        game = game.applyTriggerChange(request)
        teams.roster = spec.roster
        if (oldSide != teams.roster.sideOf(id.uuid)) {
            round.presence[id.uuid.toString()]?.interrupt()
            eligibility.remove(id.uuid)
        }
        server.playerList.getPlayer(id.uuid)?.let { player ->
            // Changing active sides must never kill, heal, or teleport the player.
            teams.assign(player, spawn = oldSide == null)
            sendHud(hud(), player)
        }
        CommonMapServerState.markersChanged()
    }

    fun snapshot(result: MatchResult? = null): GameServerState.InGame {
        val payload = checkpointJson.encodeToJsonElement(round).jsonObject
        val state = GameServerState.InGame(MatchState(game.copy(result = result), GameModeIds.TRIGGER, payload))
        updateMap(state)
        return state
    }

    fun updateMap(state: GameServerState.InGame) {
        val p = round.position
        state.mapZone = MapZone(map.centerX, map.centerZ, map.areaSize, p.x, p.z, map.triggerSize)
    }

    fun skipPreparation() {
        check(preparing) { "Бой уже начался" }
        round.preparationLeft = 0
        val now = Clock.System.now()
        game = game.copy(expectedPreparationsEnd = now, expectedEnd = now + round.rules.timeoutSeconds.seconds)
        announceStart()
    }

    fun tick(state: GameServerState.InGame): MatchResult? {
        if (preparing) {
            round.preparationLeft--
            if (!preparing) announceStart()
            else if (round.preparationLeft % SECOND == 0) {
                updateTimer()
                broadcastHud(hud())
            }
            return null
        }
        round.position.move(map)
        updateMap(state)
        counts.replaceAll { _, _ -> 0 }
        for (side in teams.roster.sides) {
            for (id in side.players) {
                val player = server.playerList.getPlayer(id.uuid)
                if (player == null) {
                    // A clean server restart can restore a roster before the participants return.
                    round.presence[id.uuid.toString()]?.interrupt()
                    continue
                }
                val time = round.presence.getOrPut(player.stringUUID) { TriggerPresence() }
                if (!eligibility.inside(player, side.id)) {
                    time.interrupt()
                    continue
                }
                val inside = round.position.contains(map, player.x, player.z)
                if (inside) counts[side.id] = counts.getValue(side.id) + 1
                val rate = time.inside(side.id, inside, round.rules.payoutSeconds * SECOND)
                if (rate != null) NeoForge.EVENT_BUS.post(
                    TriggerPayoutEvent(player, game.gameId, rate, round.rules.payoutSeconds)
                )
            }
        }
        val result = round.scoreTick(counts)
        // Even a long custom HUD interval must not let the clock stall or the panel time out.
        if (round.ticks % round.rules.hudIntervalTicks == 0 || round.ticks % SECOND == 0 || result != null)
            broadcastHud(hud())
        if (round.ticks % SECOND == 0) {
            updateTimer()
            if (round.rules.warningSeconds > 0 && round.remaining == round.rules.warningSeconds * SECOND) broadcast("До окончания боя ${round.rules.warningSeconds} с")
        }
        return result
    }

    fun publishPresence() {
        if (round.presence.isEmpty()) return
        val players = round.presence.mapValues { (_, time) -> time.bySide.mapValues { it.value.copy() } }
        NeoForge.EVENT_BUS.post(TriggerPresenceEvent(game.gameId, round.ticks, players))
    }

    val checkpointInterval get() = round.rules.checkpointTicks

    fun manualResult(winner: String?): MatchResult {
        require(winner == null || winner in round.scores) { "Неизвестная сторона" }
        return round.result("manual", winner)
    }

    fun cancelled() = round.result("cancelled")

    private fun hud() = TriggerHudPacket(game.gameId, round.ticks, round.rules.scoreLimit,
        round.scores.map { (id, score) -> TriggerHudPacket.Row(id, counts.getValue(id), score) },
        shift = if (preparing) null else round.position.shift(map))

    private fun sendHud(packet: TriggerHudPacket, player: ServerPlayer) {
        val own = if (packet.rows.isEmpty() || player.isSpectator) null else teams.roster.sideOf(player.uuid)
        val zone = if (own == null || !player.isAlive) TriggerZone.OUTSIDE
            else round.presence[player.stringUUID]?.zone ?: TriggerZone.OUTSIDE
        packet.copy(own = own, zone = zone).send(player)
    }

    private fun broadcastHud(packet: TriggerHudPacket) =
        server.playerList.players.forEach { sendHud(packet, it) }

    private fun announceStart() {
        broadcast("Бой начался. Цель — ${round.rules.scoreLimit} очков.")
        updateTimer()
        broadcastHud(hud())
    }

    private fun broadcast(text: String) = server.playerList.broadcastSystemMessage(Component.literal(text), false)

    private fun updateTimer() {
        if (!round.timerVisible) {
            bar.removeAllPlayers()
            return
        }
        val seconds = (round.remaining + SECOND - 1) / SECOND
        val remaining = "%02d:%02d".format(seconds / 60, seconds % 60)
        bar.name = if (preparing) Component.translatableWithFallback(TriggerHudPacket.PREPARATION_KEY, "Подготовка   %s", remaining)
            else Component.translatableWithFallback(TriggerHudPacket.BATTLE_KEY, "До конца боя   %s", remaining)
        bar.color = if (preparing) BossEvent.BossBarColor.BLUE else BossEvent.BossBarColor.YELLOW
        val duration = if (preparing) round.rules.preparationSeconds else minOf(round.rules.timerSeconds, round.rules.timeoutSeconds)
        bar.progress = (round.remaining.toFloat() / (duration * SECOND)).coerceIn(0f, 1f)
        server.playerList.players.forEach(bar::addPlayer)
    }

    override fun close() {
        provider?.close()
        provider = null
        bar.removeAllPlayers()
        broadcastHud(TriggerHudPacket(game.gameId, round.ticks, round.rules.scoreLimit, emptyList()))
    }

    companion object {
        private val checkpointJson = Json { encodeDefaults = true }

        fun create(server: MinecraftServer, request: PrepareGameRequest, info: MapInfoResult.Success, rules: TriggerRules): TriggerMatch {
            require(request.modeId == GameModeIds.TRIGGER)
            rules.validate()
            TriggerMode.validateStart(MapId(info.mapId), request.matchBootSpec).getOrThrow()
            val spec = requireNotNull(request.matchBootSpec)
            require(spec.matchId == request.gameId) { "Несовпадение ID матча" }
            val players = spec.roster.participants()
            require(players.toSet() == request.players.toSet() && request.players.size == players.size) {
                "Список игроков не совпадает с составами"
            }
            val map = requireNotNull(info.trigger) { "У карты ${info.mapId} нет секции trigger" }
            val now = Clock.System.now()
            val start = now + rules.preparationSeconds.seconds
            val game = OngoingGame(
                gameId = request.gameId, modeId = GameModeIds.TRIGGER, startTime = now,
                expectedPreparationsEnd = start, expectedEnd = start + rules.timeoutSeconds.seconds,
                players = players, attackTeam = emptyList(), defenseTeam = emptyList(),
                spectatorTeam = spec.roster.spectators, mapInfo = info, matchBootSpec = spec,
            )
            val scores = spec.roster.sides.associateTo(linkedMapOf()) { it.id to 0 }
            return TriggerMatch(server, game, TriggerRound(rules, scores, TriggerPosition.atStart(map)))
        }

        fun restore(server: MinecraftServer, state: GameServerState.InGame) =
            TriggerMatch(server, state.game, Json.decodeFromJsonElement<TriggerRound>(state.match.payload))
    }
}
