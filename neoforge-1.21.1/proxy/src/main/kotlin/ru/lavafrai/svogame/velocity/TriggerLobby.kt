package ru.lavafrai.svogame.velocity

import com.velocitypowered.api.command.CommandSource
import com.velocitypowered.api.proxy.Player
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import ru.lavafrai.svogame.shared.models.*
import ru.lavafrai.svogame.shared.models.game.status.SvoGameStatus
import ru.lavafrai.svogame.shared.models.match.*
import ru.lavafrai.svogame.velocity.backend.SquadBackendClient
import ru.lavafrai.svogame.velocity.connector.GameServerConnector
import ru.lavafrai.svogame.velocity.matchmaking.MatchmakingResult
import ru.lavafrai.svogame.velocity.matchmaking.TeamMatchmaker
import ru.lavafrai.svogame.velocity.matchmaking.TriggerMatchmaker
import java.util.UUID

/** Lobby commands and a staged roster. All HTTP and Redis work runs outside Velocity's event loop. */
class TriggerLobby(private val plugin: SvoVelocityPlugin) : KoinComponent {
    private val backend: SquadBackendClient by inject()
    private val connector: GameServerConnector by inject()
    @Volatile private var draft: MatchRoster? = null
    private val fixed = mutableMapOf<PlayerId, String>()
    @Volatile private var labels = emptyMap<String, String>()
    @Volatile private var membership = emptyMap<PlayerId, String>()
    @Volatile private var busy = false
    val pending get() = busy

    fun roster(): MatchRoster? {
        val active = plugin.getStatus() as? SvoGameStatus.InGame
        return if (active == null) draft else active.ongoingGame.takeIf { it.modeId == GameModeIds.TRIGGER }
            ?.matchBootSpec?.roster
    }

    fun side(id: UUID): String? = roster()?.sideOrObserver(id.toPlayerId())

    fun boot(map: MapId): MatchBootSpec {
        check(!busy) { "Дождитесь обновления состава" }
        return TriggerMatchmaker.boot(checkNotNull(draft) { "Сначала выполните /svo mm trigger 2 или 3" }, map)
    }

    fun started() {
        draft = null
        fixed.clear()
    }

    fun reset() {
        draft = null
        fixed.clear()
        labels = emptyMap()
        membership = emptyMap()
    }

    /** Before matchmaking, remember an operator's instruction without touching the old CTF slots. */
    fun pin(source: CommandSource, name: String, preferred: String): Int = synchronized(plugin) {
        if (!plugin.isIdle() || busy) return@synchronized error(source, "Дождитесь окончания операции")
        if (preferred !in TriggerSides.names && preferred !in setOf(TriggerSides.OBSERVER, "auto"))
            return@synchronized error(source, "Неизвестная сторона $preferred")
        val id = plugin.server.getPlayer(name).orElse(null)?.uniqueId?.toPlayerId()
            ?: return@synchronized error(source, "Игрок $name не найден")
        if (preferred == "auto") fixed.remove(id) else fixed[id] = preferred
        // Do not start a previous roster after changing its inputs.
        draft = null
        source.sendMessage(Component.text("$name → $preferred. Выполните /svo mm trigger 2 или 3.", NamedTextColor.YELLOW))
        1
    }

    fun clear(source: CommandSource) = synchronized(plugin) {
        if (!plugin.isIdle() || busy) return@synchronized error(source, "Сейчас нельзя сбросить состав")
        reset()
        source.sendMessage(Component.text("Состав trigger сброшен", NamedTextColor.YELLOW))
        1
    }

    fun waitForEdit(source: CommandSource) = error(source, "Дождитесь завершения предыдущей операции с составом")

    private fun error(source: CommandSource, text: String): Int {
        source.sendMessage(Component.text(text, NamedTextColor.RED))
        return 0
    }

    private fun edit(source: CommandSource, work: suspend () -> Unit): Int = synchronized(plugin) {
        if (!source.hasAnyPermission(Permission.TEAM_MANAGE)) return@synchronized error(source, "Недостаточно прав")
        if (busy) return@synchronized error(source, "Дождитесь завершения предыдущей операции с составом")
        busy = true
        plugin.pluginScope.launch {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                plugin.logger.warn("Trigger roster update rejected: {}", e.message)
                error(source, e.message ?: "Не удалось изменить состав")
            } finally {
                busy = false
            }
        }
        1
    }

    /** Both modes share the edit guard. Only retire a live draft after successful CTF matchmaking. */
    fun formClassic(source: CommandSource, report: (MatchmakingResult) -> Unit) = edit(source) {
        check(plugin.isIdle()) { "Матч уже запускается или идёт" }
        val classic: TeamMatchmaker by inject()
        val result = classic.run(plugin)
        reset()
        report(result)
    }

    fun form(source: CommandSource, count: Int) = edit(source) {
        check(plugin.isIdle()) { "Матч уже запускается или идёт" }
        val players = plugin.lobbyServer.playersConnected.map { it.uniqueId.toPlayerId() }
        check(players.isNotEmpty()) { "В лобби нет игроков" }
        val previous = draft
        val spectators = previous?.spectators ?: plugin.teamManager.spectatorsTeam.toList()
        // The first pass imports the old /team slots. Repeated MM fills vacancies in the current draft.
        val locked = buildMap {
            if (previous == null) {
                plugin.teamManager.attackTeam.forEach { put(it, "red") }
                plugin.teamManager.defenseTeam.forEach { put(it, "blue") }
            } else if (previous.sides.size == count) {
                previous.sides.forEach { side -> side.players.forEach { put(it, side.id) } }
            }
            putAll(fixed)
        }
        val playing = players.filterNot { locked[it]?.let { side -> side == TriggerSides.OBSERVER } ?: (it in spectators) }
        // Never silently split a squad when the backend is offline.
        val response = if (playing.isEmpty()) emptyList() else backend.getSquadsByUsers(playing.map { it.uuid })
        val squads = TriggerMatchmaker.membership(playing, response)
        val result = TriggerMatchmaker.distribute(count, players, spectators, squads, fixed = locked)
        synchronized(plugin) {
            check(plugin.isIdle()) { "Матч уже запускается" }
            fixed.keys.retainAll(players.toSet())
            labels = response.associate { it.squad.id to it.squad.name }
            membership = squads
            draft = result
        }
        list(source)
        for (side in result.sides) {
            for (id in side.players) plugin.server.getPlayer(id.uuid).ifPresent {
                it.sendMessage(Component.text("Ваша сторона — ${side.displayName}", color(side.id)))
            }
        }
    }

    private fun changeDraft(source: CommandSource, change: (MatchRoster) -> MatchRoster): Int = synchronized(plugin) {
        if (!source.hasAnyPermission(Permission.TEAM_MANAGE)) return@synchronized error(source, "Недостаточно прав")
        if (busy) return@synchronized error(source, "Дождитесь завершения предыдущей операции с составом")
        if (!plugin.isIdle()) return@synchronized error(source, "Во время игры используйте /svo team join или /svo team add")
        val current = draft ?: return@synchronized error(source, "Нет состава trigger")
        draft = TriggerMatchmaker.regroup(change(current), membership)
        list(source)
    }

    fun remove(source: CommandSource, player: Player) = changeDraft(source) { current ->
        val id = player.uniqueId.toPlayerId()
        fixed.remove(id)
        source.sendMessage(Component.translatable(if (source === player) "team.leave" else "team.remove",
            Component.text(player.username)).color(NamedTextColor.YELLOW))
        if (source !== player) player.sendMessage(Component.translatable("team.removed"))
        current.copy(sides = current.sides.map { it.copy(players = it.players - id) },
            spectators = current.spectators - id)
    }

    fun wipe(source: CommandSource, notify: Boolean) = changeDraft(source) { current ->
        fixed.clear()
        if (notify) current.participants().forEach { id ->
            plugin.server.getPlayer(id.uuid).ifPresent { it.sendMessage(Component.translatable("team.removed")) }
        }
        source.sendMessage(Component.text("Состав очищен. Снято игроков: ${current.participants().size}", NamedTextColor.YELLOW))
        TriggerSides.roster(current.sides.size)
    }

    fun swap(source: CommandSource) = changeDraft(source) { current ->
        val next = TriggerMatchmaker.rotation(current)
        val result = TriggerMatchmaker.rotate(current)
        fixed.replaceAll { _, side -> next[side] ?: side }
        source.sendMessage(Component.text((next.keys.toList() + next.keys.first()).joinToString(" → ") { display(it) },
            NamedTextColor.YELLOW))
        result
    }

    fun shuffle(source: CommandSource) = changeDraft(source) { current ->
        val assigned = current.participants().toSet()
        val free = plugin.lobbyServer.playersConnected.filterNot { it.uniqueId.toPlayerId() in assigned }
        free.shuffled().fold(current) { roster, player ->
            val side = roster.sides.minBy { it.players.size }
            player.sendMessage(Component.text("Ваша сторона — ${side.displayName}", color(side.id)))
            TriggerSides.assign(roster, player.uniqueId.toPlayerId(), side.id)
        }
    }

    enum class Assignment { ADD, SWITCH, JOIN }

    fun assign(source: CommandSource, name: String, preferred: String, operation: Assignment) = edit(source) {
        val preference = when (preferred.lowercase()) {
            "attack" -> "red"
            "defense" -> "blue"
            else -> preferred.lowercase()
        }
        val before = plugin.getStatus()
        val active = (before as? SvoGameStatus.InGame)?.ongoingGame
        check(before is SvoGameStatus.Idle || active?.modeId == GameModeIds.TRIGGER) { "Нельзя менять состав сейчас" }
        val current = checkNotNull(roster()) { "Сначала выполните /svo mm trigger 2 или 3" }
        val player = plugin.server.getPlayer(name).orElseThrow { IllegalArgumentException("Игрок $name не найден") }
        val id = player.uniqueId.toPlayerId()
        // Resolve team join/add against the same roster revision as the outgoing change.
        // The explicit trigger add/switch commands still reject a mismatched request.
        val transfer = when (operation) {
            Assignment.ADD -> false
            Assignment.SWITCH -> true
            Assignment.JOIN -> id in current.participants()
        }
        // Explicit moves must work without HTTP, including an override of a squad's current side.
        val squad = if (preference == "auto") {
            TriggerMatchmaker.membership(listOf(id), backend.getSquadsByUsers(listOf(id.uuid)))[id]
        } else membership[id]
        val directory = if (squad != null) membership + (id to squad) else membership
        val intact = squad?.takeUnless { it in TriggerMatchmaker.broken(current, directory) }
        val req = TriggerMatchmaker.request(current, active?.gameId, id, player.username, preference, transfer, intact)
        val side = checkNotNull(req.sideId)
        if (active == null) {
            val moved = TriggerSides.assign(current, id, side, req.squadId)
            val result = TriggerMatchmaker.regroup(moved, directory)
            synchronized(plugin) {
                check(plugin.getStatus() === before) { "Матч уже сменился" }
                if (preference != "auto") fixed[id] = side else fixed.remove(id)
                membership = directory
                draft = result
            }
        } else {
            val next = active.applyTriggerChange(req)
            check(plugin.getStatus() === before) { "Матч уже сменился" }
            connector.changeTriggerPlayer(req).getOrThrow()
            synchronized(plugin) {
                check(plugin.getStatus() === before) { "Матч уже завершён" }
                membership = directory
                plugin.updateGameStatus(SvoGameStatus.InGame(next))
                if (player.currentServer.orElse(null)?.server != plugin.gameServer)
                    player.createConnectionRequest(plugin.gameServer).fireAndForget()
            }
        }
        val message = Component.text("${player.username} → ${display(side)}", color(side))
        source.sendMessage(message)
        if (player !== source) player.sendMessage(message)
        if (active == null) list(source)
    }

    fun list(source: CommandSource): Int {
        val current = roster() ?: return error(source, "Состав trigger ещё не сформирован")
        fun names(members: List<PlayerId>) = members.map {
            plugin.server.getPlayer(it.uuid).map { p -> p.username }.orElse("офлайн")
        }.sorted().joinToString(", ")
        for (side in current.sides) {
            val groups = side.squads.map { (id, members) -> "[${labels[id] ?: id.take(8)}] ${names(members)}" }
            val solo = side.players - side.squads.values.flatten().toSet()
            val line = (groups + listOfNotNull(names(solo).takeIf { it.isNotBlank() })).joinToString("   ·   ").ifEmpty { "—" }
            source.sendMessage(Component.text("${side.displayName} (${side.players.size})  $line", color(side.id)))
        }
        if (current.spectators.isNotEmpty()) source.sendMessage(Component.text(
            "Наблюдатели (${current.spectators.size})  ${names(current.spectators)}", NamedTextColor.GRAY))
        val split = TriggerMatchmaker.broken(current, membership)
        if (split.isNotEmpty()) source.sendMessage(Component.text(
            "Разбитые сквады: " + split.map { labels[it] ?: it.take(8) }.sorted().joinToString(", "), NamedTextColor.YELLOW))
        if (plugin.isIdle()) {
            val assigned = current.participants().toSet()
            val free = plugin.lobbyServer.playersConnected.filterNot { it.uniqueId.toPlayerId() in assigned }
                .map { it.username }.sorted()
            if (free.isNotEmpty()) source.sendMessage(Component.text(
                "Без команды (${free.size})  " + free.joinToString(", "), NamedTextColor.GRAY))
        }
        return 1
    }

    companion object {
        fun display(id: String) = TriggerSides.names[id] ?: "Наблюдатели"
        fun color(id: String) = when (id) {
            "blue" -> NamedTextColor.BLUE
            "red" -> NamedTextColor.RED
            "green" -> NamedTextColor.GREEN
            else -> NamedTextColor.GRAY
        }
    }
}
