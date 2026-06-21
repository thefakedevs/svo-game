package ru.lavafrai.svogame.velocity.duel

import com.velocitypowered.api.proxy.Player
import com.velocitypowered.api.proxy.ProxyServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.event.HoverEvent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.Style
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.title.Title
import org.slf4j.Logger
import java.time.Duration as JDuration
import ru.lavafrai.svogame.shared.models.duel.DuelMatchResult
import ru.lavafrai.svogame.shared.models.duel.DuelPitSnapshot
import ru.lavafrai.svogame.shared.models.game.status.SvoGameStatus
import ru.lavafrai.svogame.velocity.SvoVelocityPlugin
import ru.lavafrai.svogame.velocity.returning.ReturnToLobbyService
import ru.lavafrai.svogame.velocity.util.VelocityConfigHolder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.jvm.optionals.getOrNull
import kotlin.time.Duration.Companion.seconds

data class ActiveDuelMatch(
    val matchId: UUID,
    val playerA: UUID,
    val playerB: UUID,
)

private data class PendingDuelChallenge(
    val challenger: UUID,
    val target: UUID,
    val expiresAtMs: Long,
)

class DuelManager(
    private val plugin: SvoVelocityPlugin,
    private val server: ProxyServer,
    private val configHolder: VelocityConfigHolder,
    private val duelTransport: DuelTransport,
    private val duelGameStarter: DuelGameStarter,
    private val duelStats: DuelStatsStore,
    private val leaderboardPublisher: DuelLeaderboardPublisher,
    private val returnToLobbyService: ReturnToLobbyService,
    private val scope: CoroutineScope,
    private val logger: Logger,
) {
    private val config get() = configHolder.config

    private val duelMatchResultTitleTimes = Title.Times.times(
        JDuration.ofMillis(350),
        JDuration.ofSeconds(5),
        JDuration.ofMillis(600),
    )

    private val mutex = Mutex()

    private val activeMatchesById = ConcurrentHashMap<UUID, ActiveDuelMatch>()

    private var countdownJob: Job? = null

    @Volatile
    private var latestPitOrdered: List<UUID> = emptyList()

    /** challenger -> pending (один исходящий вызов на игрока) */
    private val outgoingChallengeByChallenger = mutableMapOf<UUID, PendingDuelChallenge>()

    /** target -> pending (один входящий вызов) */
    private val incomingChallengeByTarget = mutableMapOf<UUID, PendingDuelChallenge>()

    private var lastAnnouncedPitCount: Int = -1

    private var lastOvercrowdWarnAtMs: Long = 0L

    private val suppressPitCountdownUntilMs = ConcurrentHashMap<UUID, Long>()

    private fun shouldSuppressPitCountdown(uuid: UUID): Boolean {
        val until = suppressPitCountdownUntilMs[uuid] ?: return false
        if (System.currentTimeMillis() >= until) {
            suppressPitCountdownUntilMs.remove(uuid)
            return false
        }
        return true
    }

    fun getActiveMatch(): ActiveDuelMatch? = activeMatchesById.values.firstOrNull()

    fun findActiveMatch(matchId: UUID): ActiveDuelMatch? = activeMatchesById[matchId]

    fun findMatchForPlayer(player: UUID): ActiveDuelMatch? =
        activeMatchesById.values.firstOrNull { it.playerA == player || it.playerB == player }

    private fun isPlayerInActiveDuel(player: UUID): Boolean = findMatchForPlayer(player) != null

    fun shouldRouteToDuel(player: UUID): Boolean {
        return findMatchForPlayer(player) != null
    }

    private fun isBlockedForDuel(player: Player): Boolean {
        if (isPlayerInActiveDuel(player.uniqueId)) return true
        return when (val st = plugin.getStatus()) {
            is SvoGameStatus.PreparingGame -> true
            is SvoGameStatus.InGame -> {
                val g = st.ongoingGame
                val id = player.uniqueId
                g.players.any { it.uuid == id } ||
                    g.attackTeam.any { it.uuid == id } ||
                    g.defenseTeam.any { it.uuid == id } ||
                    g.spectatorTeam.any { it.uuid == id }
            }
            else -> false
        }
    }

    private fun clearChallengeMapsLocked(pending: PendingDuelChallenge) {
        outgoingChallengeByChallenger.remove(pending.challenger)
        incomingChallengeByTarget.remove(pending.target)
    }

    private fun removeAnyChallengeInvolvingLocked(uuid: UUID) {
        outgoingChallengeByChallenger.remove(uuid)?.let { incomingChallengeByTarget.remove(it.target) }
        incomingChallengeByTarget.remove(uuid)?.let { outgoingChallengeByChallenger.remove(it.challenger) }
    }

    /** Кликабельные «кнопки» в чате: выполняют `/duel accept` и `/duel deny`. */
    private fun duelAcceptDenyClickableLine(): Component {
        val acceptHover = Component.translatable("messages.duel.challenge.click.accept.hover")
        val denyHover = Component.translatable("messages.duel.challenge.click.deny.hover")
        val accept = Component.translatable("messages.duel.challenge.click.accept").style(
            Style.style(NamedTextColor.GREEN, TextDecoration.UNDERLINED)
                .clickEvent(ClickEvent.runCommand("/duel accept"))
                .hoverEvent(HoverEvent.showText(acceptHover)),
        )
        val deny = Component.translatable("messages.duel.challenge.click.deny").style(
            Style.style(NamedTextColor.RED, TextDecoration.UNDERLINED)
                .clickEvent(ClickEvent.runCommand("/duel deny"))
                .hoverEvent(HoverEvent.showText(denyHover)),
        )
        return Component.empty()
            .append(accept)
            .append(Component.text("  "))
            .append(deny)
    }

    suspend fun onDisconnectRemoveChallenges(uuid: UUID) = mutex.withLock {
        removeAnyChallengeInvolvingLocked(uuid)
    }

    private fun scheduleChallengeExpiry(pending: PendingDuelChallenge) {
        val delayMs = (pending.expiresAtMs - System.currentTimeMillis()).coerceAtLeast(0L)
        scope.launch {
            delay(delayMs)
            mutex.withLock {
                val still = outgoingChallengeByChallenger[pending.challenger] ?: return@withLock
                if (still.expiresAtMs != pending.expiresAtMs) return@withLock
                clearChallengeMapsLocked(still)
                val ch = server.getPlayer(still.challenger).orElse(null)
                val targetName = server.getPlayer(still.target).orElse(null)?.username ?: "?"
                ch?.sendMessage(
                    Component.translatable(
                        "messages.duel.challenge.expired-to-challenger",
                        Component.text(targetName),
                    ).color(NamedTextColor.GRAY),
                )
                val tg = server.getPlayer(still.target).orElse(null)
                tg?.sendMessage(Component.translatable("messages.duel.challenge.expired-to-target").color(NamedTextColor.GRAY))
            }
        }
    }

    suspend fun challengePlayer(challenger: Player, targetName: String) = mutex.withLock {
        if (!config.duel.enabled) {
            challenger.sendMessage(Component.translatable("messages.duel.challenge.disabled").color(NamedTextColor.RED))
            return@withLock
        }
        if (isBlockedForDuel(challenger)) {
            challenger.sendMessage(Component.translatable("messages.duel.challenge.blocked-in-game").color(NamedTextColor.RED))
            return@withLock
        }
        val target = resolvePlayerByName(targetName)
        if (target == null) {
            challenger.sendMessage(
                Component.translatable("messages.duel.challenge.not-found", Component.text(targetName)).color(NamedTextColor.RED),
            )
            return@withLock
        }
        if (target.uniqueId == challenger.uniqueId) {
            challenger.sendMessage(Component.translatable("messages.duel.challenge.self").color(NamedTextColor.RED))
            return@withLock
        }
        if (isBlockedForDuel(target)) {
            challenger.sendMessage(
                Component.translatable("messages.duel.challenge.target-busy", Component.text(target.username)).color(NamedTextColor.RED),
            )
            return@withLock
        }
        if (isPlayerInActiveDuel(target.uniqueId)) {
            challenger.sendMessage(
                Component.translatable("messages.duel.challenge.target-in-duel", Component.text(target.username)).color(NamedTextColor.RED),
            )
            return@withLock
        }
        if (incomingChallengeByTarget.containsKey(target.uniqueId)) {
            challenger.sendMessage(
                Component.translatable("messages.duel.challenge.target-has-pending", Component.text(target.username)).color(NamedTextColor.RED),
            )
            return@withLock
        }
        outgoingChallengeByChallenger[challenger.uniqueId]?.let { clearChallengeMapsLocked(it) }

        val ttlMs = config.duel.challengeTtlSeconds.coerceIn(15, 600) * 1000L
        val pending = PendingDuelChallenge(
            challenger = challenger.uniqueId,
            target = target.uniqueId,
            expiresAtMs = System.currentTimeMillis() + ttlMs,
        )
        outgoingChallengeByChallenger[challenger.uniqueId] = pending
        incomingChallengeByTarget[target.uniqueId] = pending
        scheduleChallengeExpiry(pending)

        challenger.sendMessage(
            Component.translatable("messages.duel.challenge.sent", Component.text(target.username)).color(NamedTextColor.GREEN),
        )
        val incoming = Component.translatable(
            "messages.duel.challenge.received",
            Component.text(challenger.username),
        ).color(NamedTextColor.YELLOW)
        target.sendMessage(
            Component.empty()
                .append(incoming)
                .append(Component.newline())
                .append(duelAcceptDenyClickableLine()),
        )
    }

    suspend fun acceptChallenge(player: Player) = mutex.withLock {
        if (!config.duel.enabled) return@withLock
        if (isBlockedForDuel(player)) {
            player.sendMessage(Component.translatable("messages.duel.challenge.blocked-in-game").color(NamedTextColor.RED))
            return@withLock
        }
        val pending = incomingChallengeByTarget[player.uniqueId] ?: run {
            player.sendMessage(Component.translatable("messages.duel.challenge.no-incoming").color(NamedTextColor.RED))
            return@withLock
        }
        val challenger = server.getPlayer(pending.challenger).orElse(null)
        if (challenger == null) {
            clearChallengeMapsLocked(pending)
            player.sendMessage(Component.translatable("messages.duel.challenge.challenger-offline").color(NamedTextColor.RED))
            return@withLock
        }
        if (isBlockedForDuel(challenger) || isPlayerInActiveDuel(challenger.uniqueId)) {
            clearChallengeMapsLocked(pending)
            player.sendMessage(Component.translatable("messages.duel.challenge.no-longer-available").color(NamedTextColor.RED))
            return@withLock
        }
        clearChallengeMapsLocked(pending)
        challenger.sendMessage(
            Component.translatable("messages.duel.challenge.accepted-to-challenger", Component.text(player.username)).color(NamedTextColor.GREEN),
        )
        player.sendMessage(
            Component.translatable("messages.duel.challenge.accepted-to-target", Component.text(challenger.username)).color(NamedTextColor.GREEN),
        )
        startMatch(pending.challenger, pending.target)
    }

    suspend fun denyChallenge(player: Player) = mutex.withLock {
        if (!config.duel.enabled) return@withLock
        val pending = incomingChallengeByTarget[player.uniqueId] ?: run {
            player.sendMessage(Component.translatable("messages.duel.challenge.no-incoming").color(NamedTextColor.RED))
            return@withLock
        }
        clearChallengeMapsLocked(pending)
        player.sendMessage(Component.translatable("messages.duel.challenge.denied-by-you").color(NamedTextColor.GRAY))
        server.getPlayer(pending.challenger).orElse(null)?.sendMessage(
            Component.translatable("messages.duel.challenge.denied-to-challenger", Component.text(player.username)).color(NamedTextColor.YELLOW),
        )
    }

    /**
     * Отмена своего исходящего вызова на прокси. Возвращает false, если отменять нечего — тогда можно переслать на бекенд ([com.velocitypowered.api.command.BrigadierCommand.FORWARD]).
     */
    suspend fun cancelOutgoingChallenge(player: Player): Boolean = mutex.withLock {
        if (!config.duel.enabled) return@withLock false
        val pending = outgoingChallengeByChallenger.remove(player.uniqueId) ?: return@withLock false
        incomingChallengeByTarget.remove(pending.target)
        player.sendMessage(Component.translatable("messages.duel.challenge.cancelled").color(NamedTextColor.GRAY))
        server.getPlayer(pending.target).orElse(null)?.sendMessage(
            Component.translatable("messages.duel.challenge.cancelled-to-target", Component.text(player.username)).color(NamedTextColor.GRAY),
        )
        true
    }

    private fun resolvePlayerByName(name: String): Player? {
        val exact = server.getPlayer(name).orElse(null)
        if (exact != null) return exact
        return server.allPlayers.find { it.username.equals(name, ignoreCase = true) }
    }

    suspend fun onPitSnapshot(snapshot: DuelPitSnapshot) = mutex.withLock {
        if (!config.duel.enabled) return@withLock

        val orderedUuids = buildList {
            val seen = mutableSetOf<UUID>()
            for (s in snapshot.playerUuids) {
                val u = runCatching { UUID.fromString(s) }.getOrNull() ?: continue
                if (seen.add(u)) add(u)
            }
        }
        latestPitOrdered = orderedUuids
        val n = orderedUuids.size

        if (n > 2) {
            val now = System.currentTimeMillis()
            if (now - lastOvercrowdWarnAtMs >= 5_000L) {
                lastOvercrowdWarnAtMs = now
                for (uuid in orderedUuids) {
                    server.getPlayer(uuid).orElse(null)?.sendMessage(
                        Component.translatable("messages.duel.pit.too-many").color(NamedTextColor.YELLOW),
                    )
                }
            }
        } else {
            lastOvercrowdWarnAtMs = 0L
        }

        when {
            n == 0 -> {
                countdownJob?.cancel()
                countdownJob = null
            }
            n == 1 -> {
                countdownJob?.cancel()
                countdownJob = null
                if (lastAnnouncedPitCount != 1) {
                    val p = server.getPlayer(orderedUuids[0]).orElse(null)
                    p?.sendMessage(Component.translatable("messages.duel.pit.need-second").color(NamedTextColor.YELLOW))
                }
            }
            n >= 3 -> {
                countdownJob?.cancel()
                countdownJob = null
            }
            n == 2 -> {
                val eligible = orderedUuids.filter {
                    !isPlayerInActiveDuel(it) && !shouldSuppressPitCountdown(it)
                }
                if (eligible.size != 2) return@withLock
                val a = eligible[0]
                val b = eligible[1]
                if (countdownJob?.isActive == true) {
                } else {
                    countdownJob = scope.launch {
                        val total = config.duel.pitReadyCountdownSeconds.coerceAtLeast(1)
                        for (remaining in total downTo 1) {
                            for (uuid in listOf(a, b)) {
                                val pl = server.getPlayer(uuid).orElse(null) ?: continue
                                pl.showTitle(
                                    Title.title(
                                        Component.translatable(
                                            "messages.duel.pit.countdown.title",
                                            Component.text(remaining),
                                        ).color(NamedTextColor.GOLD),
                                        Component.translatable("messages.duel.pit.countdown.subtitle")
                                            .color(NamedTextColor.GRAY),
                                    ),
                                )
                            }
                            delay(1.seconds)
                        }
                        mutex.withLock countDownEnd@{
                            val still = latestPitOrdered
                            val el = still.filter { !isPlayerInActiveDuel(it) && !shouldSuppressPitCountdown(it) }
                            if (el.size != 2) return@countDownEnd
                            startMatch(el[0], el[1])
                        }
                    }
                }
            }
        }
        lastAnnouncedPitCount = n
    }

    private fun startMatch(a: UUID, b: UUID) {
        val matchId = UUID.randomUUID()
        try {
            duelGameStarter.beginMatch(matchId, a, b)
        } catch (e: Exception) {
            logger.error("Duel beginMatch failed", e)
            listOf(a, b).forEach { id ->
                server.getPlayer(id).orElse(null)?.sendMessage(
                    Component.text(
                        "Не удалось начать дуэль: ${e.message ?: e.javaClass.simpleName}",
                        NamedTextColor.RED,
                    ),
                )
            }
            return
        }
        returnToLobbyService.registerMatch(matchId, listOf(a, b))
        activeMatchesById[matchId] = ActiveDuelMatch(matchId, a, b)
        listOf(a, b).forEach { id ->
            val player = server.getPlayer(id).orElse(null)
            if (player != null) {
                duelTransport.sendToDuelMatch(
                    player,
                    matchId,
                    if (id == a) b else a,
                )
            } else {
                logger.warn("Player {} not on proxy for duel start", id)
            }
        }
    }

    suspend fun clearDuelMatch(matchIdStr: String) = mutex.withLock {
        val mid = runCatching { UUID.fromString(matchIdStr) }.getOrNull() ?: return@withLock
        activeMatchesById.remove(mid) ?: return@withLock
        returnToLobbyService.discardMatch(mid)
    }

    suspend fun onMatchResult(result: DuelMatchResult) {
        var winner: UUID? = null
        var loser: UUID? = null
        var winnerUsername: String? = null
        var matchId: UUID? = null
        mutex.withLock {
            val w = runCatching { UUID.fromString(result.winner) }.getOrNull() ?: return@withLock
            val l = runCatching { UUID.fromString(result.loser) }.getOrNull() ?: return@withLock
            val mid = runCatching { UUID.fromString(result.matchId) }.getOrNull() ?: return@withLock
            val activeMatch = activeMatchesById.remove(mid)
            val trackedPlayers = returnToLobbyService.getTrackedPlayers(mid)
            if (activeMatch == null && trackedPlayers.isEmpty()) return@withLock
            matchId = mid
            countdownJob?.cancel()
            countdownJob = null
            val wName = server.getPlayer(w).orElse(null)?.username
            val lName = server.getPlayer(l).orElse(null)?.username
            duelStats.recordMatchFinished(w, l, wName, lName)
            winner = w
            loser = l
            winnerUsername = wName?.takeIf { it.isNotBlank() }
        }
        val wId = winner ?: return
        val lId = loser ?: return
        matchId?.let { mid ->
            returnToLobbyService.completeMatch(
                matchId = mid,
                fallbackPlayers = listOf(wId, lId),
                reason = "duel finished",
            )
        } ?: returnToLobbyService.requestLobbyReturn(listOf(wId, lId), "duel finished without tracked match")
        val winnerDisplayName = winnerUsername
            ?: duelStats.getStats(wId).lastKnownName?.takeIf { it.isNotBlank() }
            ?: "?"
        val suppressUntil = System.currentTimeMillis() + PIT_COUNTDOWN_SUPPRESS_AFTER_MATCH_MS
        suppressPitCountdownUntilMs[wId] = suppressUntil
        suppressPitCountdownUntilMs[lId] = suppressUntil
        server.getPlayer(wId).orElse(null)?.clearTitle()
        server.getPlayer(lId).orElse(null)?.clearTitle()
        leaderboardPublisher.publishSnapshot()
        val lobbyName = config.lobbyServerName
        val maxWaitMs = config.duel.matchResultTitleDelayMillis.let { if (it <= 0) 60_000L else it.toLong() }
        scope.launch {
            delay(7.seconds)
            val players = listOfNotNull(
                server.getPlayer(wId).orElse(null),
                server.getPlayer(lId).orElse(null),
            )
            plugin.showDuelFinishedMessage(players, winnerDisplayName)
        }
        scope.launch {
            waitAndShowDuelEndTitle(wId, lobbyName, maxWaitMs, isWinner = true)
        }
        scope.launch {
            waitAndShowDuelEndTitle(lId, lobbyName, maxWaitMs, isWinner = false)
        }
    }

    private suspend fun waitAndShowDuelEndTitle(
        playerUuid: UUID,
        lobbyName: String,
        maxWaitMs: Long,
        isWinner: Boolean,
    ) {
        val player = suspendUntilOnLobbyOrTimeout(playerUuid, lobbyName, maxWaitMs) ?: return
        player.clearTitle()
        if (isWinner) {
            showDuelEndTitleWinner(player, times = duelMatchResultTitleTimes)
            player.sendMessage(Component.translatable("messages.duel.match.won").color(NamedTextColor.GREEN))
        } else {
            showDuelEndTitleLoser(player, times = duelMatchResultTitleTimes)
            player.sendMessage(Component.translatable("messages.duel.match.lost").color(NamedTextColor.RED))
        }
    }

    private suspend fun suspendUntilOnLobbyOrTimeout(
        uuid: UUID,
        lobbyName: String,
        maxWaitMs: Long,
    ): Player? {
        val pollIntervalMs = 50L
        val deadline = System.currentTimeMillis() + maxWaitMs
        while (System.currentTimeMillis() < deadline) {
            val p = server.getPlayer(uuid).orElse(null) ?: return null
            val onLobby = p.currentServer.getOrNull()?.server?.serverInfo?.name == lobbyName
            if (onLobby) return p
            delay(pollIntervalMs)
        }
        return null
    }

    private fun showDuelEndTitleWinner(player: Player?, times: Title.Times? = null) {
        val p = player ?: return
        val titleComp = Component.translatable("messages.duel.match.title.won").color(NamedTextColor.GREEN)
        val subtitle = Component.translatable("messages.duel.match.subtitle.won").color(NamedTextColor.GRAY)
        val t = if (times != null) Title.title(titleComp, subtitle, times) else Title.title(titleComp, subtitle)
        p.showTitle(t)
    }

    private fun showDuelEndTitleLoser(player: Player?, times: Title.Times? = null) {
        val p = player ?: return
        val titleComp = Component.translatable("messages.duel.match.title.lost").color(NamedTextColor.RED)
        val subtitle = Component.translatable("messages.duel.match.subtitle.lost").color(NamedTextColor.GRAY)
        val t = if (times != null) Title.title(titleComp, subtitle, times) else Title.title(titleComp, subtitle)
        p.showTitle(t)
    }

    private companion object {
        private const val PIT_COUNTDOWN_SUPPRESS_AFTER_MATCH_MS = 60_000L
    }
}
