package ru.lavafrai.svogame.velocity.match

import ru.lavafrai.svogame.shared.models.*
import ru.lavafrai.svogame.shared.models.configs.*
import ru.lavafrai.svogame.shared.models.match.*
import ru.lavafrai.svogame.shared.models.match.ServerPhase.*
import ru.lavafrai.svogame.velocity.sideOrObserver
import ru.lavafrai.svogame.velocity.matchmaking.JoinBalance
import java.time.Instant
import java.util.UUID
import kotlin.random.Random

data class Ballot(
    val id: String,
    val options: Map<String, Preset>,
    val until: Long,
    val manual: Boolean,
    val votes: Map<PlayerId, String> = emptyMap(),
) {
    fun winner(random: Random): String {
        val totals = options.keys.associateWith { key -> votes.values.count { it == key } }
        return totals.keys.filter { totals[it] == totals.values.max() }.random(random)
    }
}

/** Serialized by the coordinator. Dates are supplied so cutoff races can be tested without sleeping. */
class PublicFlow(
    var config: SvoVelocityConfig,
    private val random: Random = Random.Default,
) {
    var phase = LOBBY
    var manualOpen: Boolean? = null
    var minimumOverride: Int? = null
    var shuffleOverride: Boolean? = null
    val shuffle get() = shuffleOverride ?: config.balance.shuffleBetweenMatches
    var previousTeams: Map<String, String> = emptyMap()
    val rotationHistory get() = previousTeams.takeIf { shuffle }
    var offlineSince: Map<String, Long> = emptyMap()
    val minimum get() = minimumOverride ?: config.publicGames.minReadyPlayers
    val ready = linkedSetOf<PlayerId>()
    val waiting = linkedSetOf<PlayerId>()
    var ballot: Ballot? = null
    var draft: Draft? = null
    private var automaticPool: Set<PlayerId>? = null
    var undo: Draft? = null
    var matchId: UUID? = null
    var allowLateJoin = false
    var last: Draft? = null
    var result: MatchResult? = null
    var internalPhase: String? = null

    fun enabled(now: Long) = manualOpen ?: config.schedule.isOpen(Instant.ofEpochMilli(now))

    /** Count assigned players still on Velocity, including those transferring to Game.
     * /server is a server change, not a disconnect. Never restart a running grace timer. */
    fun observeConnections(online: Set<PlayerId>, now: Long): Boolean {
        val roster = draft?.roster ?: return false
        val absent = buildMap {
            for (side in roster.sides) for (id in side.players) if (id !in online) {
                val key = id.uuid.toString()
                put(key, offlineSince[key] ?: now)
            }
        }
        if (absent == offlineSince) return false
        offlineSince = absent
        return true
    }

    fun balance(now: Long): JoinBalance = JoinBalance.from(checkNotNull(draft).roster,
        offlineSince, now, config.balance.reconnectGraceSeconds)

    fun clear(keepReady: Boolean = false) {
        if (!keepReady) ready.clear()
        waiting.clear()
        offlineSince = emptyMap()
        ballot = null
        draft = null
        automaticPool = null
        undo = null
        matchId = null
        result = null
        internalPhase = null
        allowLateJoin = false
        phase = LOBBY
    }

    fun setReady(id: PlayerId, value: Boolean, now: Long) {
        require(phase == LOBBY || phase == VOTING ||
            phase == DRAFT && (draft?.public == true || !value && id in ready)) {
            "Набор завершён"
        }
        if (value) {
            require(enabled(now) || ballot?.manual == true || (phase == DRAFT && draft?.autoStartMs == null)) {
                "Публичные игры закрыты"
            }
            ready.add(id)
        } else {
            ready.remove(id)
            ballot = ballot?.let { it.copy(votes = it.votes - id) }
            if (phase == DRAFT) {
                draft = draft?.assign(id, null)
                undo = null
            }
        }
    }

    fun openVote(now: Long, entries: Map<String, Preset>, catalog: EventServerCapabilities, manual: Boolean) {
        require(phase == LOBBY)
        require(manual || (enabled(now) && ready.size >= minimum))
        val options = config.voting.presets.associateWith { id ->
            val preset = requireNotNull(entries[id]) { "Нет пресета $id" }
            require(preset.mode != "extraction")
            runCatching { preset.effective(catalog) }.getOrElse { error("$id.json: ${it.message}") }
        }
        require(options.isNotEmpty()) { "Заполните voting.presets" }
        ballot = Ballot(UUID.randomUUID().toString(), options, now + config.voting.durationSeconds * 1000L, manual)
        phase = VOTING
    }

    fun cast(player: PlayerId, voteId: String?, preset: String?, now: Long) {
        val active = requireNotNull(ballot) { "Голосование закрыто" }
        require(active.id == voteId && now < active.until && (active.manual || enabled(now))) { "Голосование закрыто" }
        require(player in ready && preset != null && preset in active.options) { "Недоступный вариант или игрок не готов" }
        ballot = active.copy(votes = active.votes + (player to preset))
    }

    fun closeVote(now: Long, catalog: EventServerCapabilities, selected: String? = null) {
        val vote = requireNotNull(ballot)
        if (!vote.manual && !enabled(now)) { clear(); return }
        val id = selected ?: vote.winner(random)
        val chosen = requireNotNull(vote.options[id]) { "Варианта $id нет в голосовании" }
        draft = Draft.from(chosen, catalog).copy(source = id, public = !vote.manual,
            autoStartMs = if (vote.manual) null else now + config.tuning.draftSeconds * 1000L)
        ballot = null
        automaticPool = if (vote.manual) null else emptySet()
        phase = DRAFT
    }

    fun keepAdminAssignments() { automaticPool = null }

    /** Fill vacancies first. Reconsider an automatic draft only if volunteers changed and
     * moving players would actually reduce the gap. A tick or a STATUS cannot reshuffle it. */
    fun fillDraft(membership: () -> Map<PlayerId, String>) {
        val current = checkNotNull(draft)
        if (current.preset.mode == "extraction") return
        val assigned = current.roster.participants()
        val missing = ready - assigned.toSet()
        val pool = automaticPool
        if (missing.isEmpty() && (pool == null || pool == ready)) return
        val groups = membership()
        val participants = assigned + missing
        var next = if (missing.isEmpty()) current else current.distribute(participants, groups,
            random = random, previous = rotationHistory)
        fun gap(d: Draft) = d.roster.sides.maxOf { it.players.size } - d.roster.sides.minOf { it.players.size }
        if (shuffle && !pool.isNullOrEmpty() && pool != ready && gap(next) > 1) {
            val revised = next.distribute(participants, groups, reroll = true, random = random, previous = rotationHistory)
            if (gap(revised) < gap(next)) next = revised
        }
        draft = next
        if (pool != null) automaticPool = ready.toSet()
    }

    /** Gate the start of voting once. Never rerun the minimum check on a running ballot. */
    fun tick(now: Long, catalog: EventServerCapabilities, entries: Map<String, Preset>) {
        if (!enabled(now)) {
            if (phase == LOBBY || ballot?.manual == false || (phase == DRAFT && draft?.autoStartMs != null)) clear()
            if (phase == LOBBY) return
        }
        if (phase == LOBBY && ready.size >= minimum && config.voting.presets.isNotEmpty() && catalog.runtimeEnabled) {
            openVote(now, entries, catalog, false)
        }
        if (phase == VOTING && now >= checkNotNull(ballot).until) closeVote(now, catalog)
        if (phase == DRAFT && draft?.autoStartMs != null && ready.isEmpty()) clear()
    }

    fun state(id: PlayerId, now: Long): LobbyState {
        val member = draft?.roster?.sideOrObserver(id)
        val allowed = enabled(now)
        val vote = ballot
        val committed = member != null && phase in setOf(STARTING, IN_GAME, FINISHING)
        val visible = draft?.takeIf { it.public || member != null }
        val actions = buildList {
            add(LobbyAction.STATUS)
            if (phase == LOBBY && allowed || phase == VOTING && (allowed || vote?.manual == true) ||
                phase == DRAFT && (visible?.public == true || id in ready)) add(LobbyAction.READY)
            if (phase == VOTING && vote != null && id in ready && now < vote.until) add(LobbyAction.VOTE)
            if (phase in setOf(STARTING, IN_GAME) && visible?.public == true && allowLateJoin &&
                member == null && id !in waiting) add(LobbyAction.JOIN)
        }
        val current = if (phase == IN_GAME && visible != null && allowLateJoin) balance(now) else null
        return LobbyState(phase, allowed, ready.size, minimum, id in ready, actions,
            vote?.id, vote?.until, vote?.options?.takeIf { id in ready }?.map { (key, p) -> p.option(key) }.orEmpty(),
            vote?.votes?.get(id), matchId?.takeIf { visible != null }?.toString(),
            visible?.preset?.option(visible.source.orEmpty()), member, committed, id in waiting,
            visible?.roster?.sides?.associate { it.id to it.players.size }.orEmpty(),
            visible?.public, visible?.autoStartMs, internalPhase.takeIf { visible != null },
            result.takeIf { visible != null }, vote?.options?.keys?.takeIf { id in ready }?.associateWith { key ->
                vote.votes.values.count { it == key }
            }.orEmpty(), balanceSizes = current?.sizes.orEmpty(),
            joinableTeams = current?.allowed.orEmpty().takeIf { LobbyAction.JOIN in actions }.orEmpty())
    }
}
