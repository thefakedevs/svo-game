package dev.svocraft.test

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import ru.lavafrai.svogame.shared.models.*
import ru.lavafrai.svogame.shared.models.match.*
import ru.lavafrai.svogame.shared.models.configs.*
import ru.lavafrai.svogame.velocity.match.*
import java.time.Instant
import java.util.UUID

internal fun checkLobbyChannel() {
    val player = UUID.randomUUID()
    val now = Instant.parse("2026-12-29T12:59:59Z").toEpochMilli()
    val request = LobbyChannel.command("""{"action":"READY","playerId":"forged","ready":true}""", player, now)
    check(request.playerId == player.toString() && request.ready == true && request.issuedAtMs == now)
    check(LobbyChannel.command("""{"action":"JOIN","matchId":"m","team":"red"}""", player, now).team == "red")
    for (bad in listOf("""{"action":"ADMIN"}""", """{"action":"READY"}""",
        """{"action":"VOTE","preset":"a"}""", """{"action":"JOIN"}""", """{"action":"VOTE","votingId":"v","preset":""}"""))
        check(runCatching { LobbyChannel.command(bad, player, now) }.isFailure)
    check(LobbyChannel.nextOpening(PublicSchedule(), now) == now + 1000)
    check(LobbyChannel.nextOpening(PublicSchedule(), now + 1000 * 3600 * 8) == now + 86401000)

    val id = player.toPlayerId()
    val watcher = UUID.randomUUID().toPlayerId()
    val flow = PublicFlow(SvoVelocityConfig())
    flow.manualOpen = true
    flow.ready.add(id)
    flow.phase = ServerPhase.VOTING
    flow.ballot = Ballot("v", testPresets.filterKeys { it == "a" || it == "b" }, now + 30000, false)
    flow.cast(id, "v", "b", now)
    val raw = flow.state(watcher, now)
    val visible = LobbyChannel.displayState(flow, raw)
    check(raw.options.isEmpty() && raw.voteCounts.isEmpty())
    check(visible.options.size == 2 && visible.voteCounts["b"] == 1 && visible.selected == null)
    check(LobbyAction.VOTE !in visible.actions && LobbyAction.READY in visible.actions)
    check(runCatching { flow.cast(watcher, "v", "b", now) }.isFailure)
    check(LobbyChannel.displayState(flow, flow.state(id, now)).selected == "b")
    val name = Component.text("Alpha").append(Component.text(" ●"))
    check(LobbyChannel.prefix(name, "Alpha") == null)
    val line = Component.text("🌧 ", NamedTextColor.AQUA).append(name)
    val badge = LobbyChannel.prefix(line, "Alpha")
    check(badge == ("🌧" to "#55ffff")) { "Unexpected badge $badge" }
    println("PASS SvoLobby authenticated identity, malformed commands, schedule, public board, voter permissions and TAB badge")
}
