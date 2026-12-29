package ru.lavafrai.svogame.velocity.match

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import ru.lavafrai.svogame.shared.models.*
import ru.lavafrai.svogame.shared.models.match.*
import ru.lavafrai.svogame.velocity.matchmaking.Matchmaker
import ru.lavafrai.svogame.velocity.sideOrObserver
import java.util.UUID
import kotlin.random.Random

const val OBSERVERS = "spectators"

@Serializable
data class Draft(
    val preset: Preset,
    val initial: Preset = preset,
    val source: String? = null,
    val public: Boolean = false,
    val autoStartMs: Long? = null,
    val roster: MatchRoster,
    val pins: Map<String, String> = emptyMap(),
) {
    val teams get() = roster.sides.map { it.id } + OBSERVERS

    fun assign(id: PlayerId, team: String?, pin: Boolean = false): Draft {
        require(team == null || team in teams) { "Неизвестная команда $team" }
        val clean = roster.without(id)
        val next = when (team) {
            null -> clean
            OBSERVERS -> clean.copy(spectators = clean.spectators + id)
            else -> clean.copy(sides = clean.sides.map { side ->
                if (team == side.id) side.copy(players = side.players + id) else side
            })
        }
        val key = id.uuid.toString()
        return copy(roster = next, pins = if (pin && team != null) pins + (key to team) else pins - key)
    }

    fun resize(value: Preset, catalog: EventServerCapabilities): Draft {
        val empty = from(value, catalog)
        val old = roster.sides.associateBy { it.id }
        require(old.values.none { it.id !in empty.teams && it.players.isNotEmpty() }) {
            "Переведите игроков из исчезающих команд или выполните /svo team clear"
        }
        return copy(preset = value, roster = roster.copy(sides = empty.roster.sides.map { old[it.id] ?: it }))
    }

    fun rotate(first: String? = null, second: String? = null): Draft {
        val ids = roster.sides.map { it.id }
        require(ids.size > 1)
        val to = if (first == null && second == null) ids.zip(ids.drop(1) + ids.first()).toMap()
        else {
            require(first != null && second != null && first != second && first in ids && second in ids)
            mapOf(first to second, second to first)
        }
        val rotated = roster.sides.map { target ->
            val from = roster.sides.single { (to[it.id] ?: it.id) == target.id }
            target.copy(players = from.players, squads = from.squads)
        }
        return copy(roster = roster.copy(sides = rotated), pins = pins.mapValues { to[it.value] ?: it.value })
    }

    fun boot(matchId: UUID, catalog: EventServerCapabilities): MatchBootSpec {
        val current = preset.effective(catalog)
        require(current.sides(catalog) == roster.sides.map { it.id })
        require(roster.sides.any { it.players.isNotEmpty() }) { "В составе нет бойцов" }
        val players = roster.participants()
        require(players.distinct().size == players.size)
        when (current.mode) {
            "trigger" -> TriggerSides.validate(roster)
            "ctf" -> roster.validateCtf()
        }
        return MatchBootSpec(matchId, GameModeId(current.mode), MapId(current.map), roster, buildJsonObject {
            put("rules", current.rules)
            put("public", public)
        })
    }

    companion object {
        fun from(preset: Preset, catalog: EventServerCapabilities): Draft {
            preset.effective(catalog)
            val teams = preset.descriptor(catalog).teams.filter { it.matchmaking }.take(preset.teams)
            return Draft(preset, roster = MatchRoster(teams.map { MatchSide(it.id, it.name) }))
        }
    }
}

/** Only the supplied UUIDs can enter this distribution, even when a squad contains more people. */
fun Draft.distribute(
    participants: Collection<PlayerId>,
    membership: Map<PlayerId, String>,
    reroll: Boolean = false,
    splitSquads: Boolean = false,
    random: Random = Random.Default,
    previous: Map<String, String>? = null,
): Draft {
    val sides = roster.sides
    require(sides.isNotEmpty()) { "В этом режиме стороны формируются при запуске" }
    val pool = participants.distinct()
    val spectators = roster.spectators.filter { it in pool }
    val active = pool - spectators.toSet()
    val fixed = active.mapNotNull { id ->
        val side = if (reroll) pins[id.uuid.toString()] else roster.sideOrObserver(id)
        side?.let { id to it }
    }.toMap()
    return copy(roster = Matchmaker.distributeSides(sides, pool, spectators,
        if (splitSquads) emptyMap() else membership, random, fixed, previous))
}
