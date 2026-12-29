package ru.lavafrai.svogame.shared.models.match

import kotlinx.serialization.Serializable
import ru.lavafrai.svogame.shared.models.PlayerId
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.requests.AddPlayerRequest
import java.util.UUID

/** Shared by the lobby and event server. Squad membership never determines the winning side. */
object TriggerSides {
    val names = linkedMapOf("blue" to "Синие", "red" to "Красные", "green" to "Зелёные")
    const val OBSERVER = "spectators"

    fun roster(count: Int): MatchRoster {
        require(count in 2..3) { "В trigger должно быть две или три стороны" }
        return MatchRoster(names.entries.take(count).map { MatchSide(it.key, it.value) })
    }

    fun validate(roster: MatchRoster) {
        val ids = roster.sides.map { it.id }
        require(ids.size in 2..3 && ids.toSet() == names.keys.take(ids.size).toSet()) {
            "Ожидаются blue, red и опционально green"
        }
        val players = roster.participants()
        require(players.distinct().size == players.size) { "Игрок указан несколько раз" }
        val squads = mutableSetOf<String>()
        for (side in roster.sides) {
            val assigned = mutableSetOf<PlayerId>()
            for ((id, members) in side.squads) {
                require(id.isNotBlank() && squads.add(id)) { "Сквад $id указан на нескольких сторонах" }
                require(members.isNotEmpty() && members.all { it in side.players && assigned.add(it) }) {
                    "Проверьте состав сквада $id"
                }
            }
        }
    }

    /** Explicit administrative transfer. Never reassign the rest of the squad. */
    fun assign(roster: MatchRoster, player: PlayerId, sideId: String, squad: String? = null): MatchRoster {
        require(sideId == OBSERVER || roster.sides.any { it.id == sideId }) { "Сторона $sideId не участвует" }
        require(squad == null || sideId != OBSERVER) { "Наблюдатель не может состоять в скваде" }
        if (squad == null && roster.sideOf(player.uuid) == sideId) {
            validate(roster)
            return roster
        }
        val sides = roster.sides.map { side ->
            val groups = side.squads.mapValues { it.value - player }.filterValues { it.isNotEmpty() }.toMutableMap()
            if (side.id == sideId && squad != null) groups[squad] = groups[squad].orEmpty() + player
            val remaining = side.players - player
            side.copy(players = if (side.id == sideId) remaining + player else remaining, squads = groups)
        }
        val others = roster.spectators - player
        return MatchRoster(sides, if (sideId == OBSERVER) others + player else others).also(::validate)
    }
}

fun MatchRoster.participants(): List<PlayerId> = sides.flatMap { it.players } + spectators

fun MatchRoster.sideOf(id: UUID): String? =
    sides.firstOrNull { side -> side.players.any { it.uuid == id } }?.id

/** Same immutable roster transition on Velocity and the server. The server validates it again. */
fun OngoingGame.applyTriggerChange(request: AddPlayerRequest): OngoingGame {
    require(modeId == GameModeIds.TRIGGER && gameId.toString() == request.matchId && result == null) { "Матч уже сменился" }
    val spec = requireNotNull(matchBootSpec)
    val existing = request.player in players
    require(existing == request.transfer) {
        if (existing) "Игрок уже в матче, используйте смену стороны" else "Участник не найден, используйте добавление"
    }
    val side = requireNotNull(request.sideId) { "Не указана сторона" }
    val roster = if (request.remove) spec.roster.without(request.player).also(TriggerSides::validate)
        else TriggerSides.assign(spec.roster, request.player, side, request.squadId)
    return copy(players = roster.participants(), spectatorTeam = roster.spectators, matchBootSpec = spec.copy(roster = roster))
}

/** Final outcome in the same stable identifiers as the roster. A null winner is a draw or cancellation. */
@Serializable
data class MatchResult(
    val winnerId: String?,
    val scores: Map<String, Int>,
    val reason: String,
)
