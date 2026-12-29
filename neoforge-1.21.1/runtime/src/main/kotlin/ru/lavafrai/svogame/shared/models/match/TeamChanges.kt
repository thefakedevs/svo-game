package ru.lavafrai.svogame.shared.models.match

import ru.lavafrai.svogame.shared.models.PlayerId
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.requests.AddPlayerRequest

fun MatchRoster.without(player: PlayerId): MatchRoster = copy(
    sides = sides.map { it.copy(players = it.players - player,
        squads = it.squads.mapValues { (_, members) -> members - player }.filterValues { it.isNotEmpty() }) },
    spectators = spectators - player,
)

fun MatchRoster.validateCtf() {
    require(sides.size == 2 && sides.map { it.id }.toSet() == setOf("attack", "defense")) { "Нужны attack и defense" }
    require(participants().distinct().size == participants().size) { "Дублирование игрока" }
}

fun OngoingGame.ctfRoster() = matchBootSpec?.roster ?: MatchRoster(listOf(
    MatchSide("attack", "Атака", attackTeam), MatchSide("defense", "Оборона", defenseTeam)
), spectatorTeam)

/** New CTF commands are scoped to a match. Keep the legacy add-only request for old clients. */
fun OngoingGame.applyCtfChange(request: AddPlayerRequest): OngoingGame {
    require(modeId == GameModeIds.CTF && result == null)
    val existing = request.player in players
    if (request.matchId == null) {
        require(!existing && !request.remove && !request.transfer && request.sideId == null)
    } else {
        require(request.matchId == gameId.toString() && existing == request.transfer) { "Состав матча изменился" }
    }
    val target = when (request.team) {
        SvoTeam.Attack -> "attack"
        SvoTeam.Defense -> "defense"
        SvoTeam.Spectators -> "spectators"
    }
    require(request.remove || request.sideId == null || request.sideId == target)
    val id = request.player
    val cleared = ctfRoster().without(id)
    val next = when {
        request.remove -> cleared
        target == "spectators" -> cleared.copy(spectators = cleared.spectators + id)
        else -> cleared.copy(sides = cleared.sides.map {
            if (it.id != target) it else {
                val key = request.squadId
                val squads = if (key == null) it.squads else it.squads + (key to (it.squads[key].orEmpty() + id))
                it.copy(players = it.players + id, squads = squads)
            }
        })
    }
    next.validateCtf()
    return copy(players = next.participants(), attackTeam = next.sides.single { it.id == "attack" }.players,
        defenseTeam = next.sides.single { it.id == "defense" }.players, spectatorTeam = next.spectators,
        matchBootSpec = matchBootSpec?.copy(roster = next))
}
