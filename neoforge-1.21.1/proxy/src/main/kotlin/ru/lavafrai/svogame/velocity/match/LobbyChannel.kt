package ru.lavafrai.svogame.velocity.match

import com.velocitypowered.api.event.Subscribe
import com.velocitypowered.api.event.connection.PluginMessageEvent
import com.velocitypowered.api.proxy.Player
import com.velocitypowered.api.proxy.ServerConnection
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextComponent
import ru.lavafrai.svogame.shared.models.configs.PublicSchedule
import ru.lavafrai.svogame.shared.models.match.*
import ru.lavafrai.svogame.shared.models.toPlayerId
import java.time.*
import java.util.UUID

/** An authenticated lobby connection relays physical radio interactions. Client plugin
 * messages on this channel are consumed unconditionally, including malformed ones. */
internal class LobbyChannel(private val matches: MatchCoordinator) {
    private val plugin = matches.plugin
    private val channel = MinecraftChannelIdentifier.from("svolobby:bridge")
    private val json = Json { encodeDefaults = true }

    fun register() {
        plugin.server.channelRegistrar.register(channel)
        plugin.server.eventManager.register(plugin, this)
        plugin.logger.info("SvoLobby bridge v1 registered for {}", plugin.lobbyServer.serverInfo.name)
    }

    private fun current(connection: ServerConnection, player: Player) =
        connection.server == plugin.lobbyServer && connection.player === player &&
            player.isActive && player.currentServer.orElse(null) === connection

    @Subscribe fun onMessage(event: PluginMessageEvent) {
        if (event.identifier != channel) return
        event.result = PluginMessageEvent.ForwardResult.handled()
        val connection = event.source as? ServerConnection ?: return
        val player = event.target as? Player ?: return
        if (!current(connection, player) || event.data.size !in 1..1024) return
        val raw = event.data.decodeToString()
        val request = runCatching { command(raw, player.uniqueId, System.currentTimeMillis()) }.getOrNull() ?: return
        matches.scope.launch {
            if (!current(connection, player)) return@launch
            try {
                val outcome = if (request.action == LobbyAction.STATUS) null else matches.lobbyEndpoint.handle(request)
                val response = matches.serial {
                    if (!view.synced || !current(connection, player)) return@serial null
                    // Public board totals never grant permission to vote. The per-player API
                    // remains authoritative for actions, private matches, queue and balance.
                    val now = System.currentTimeMillis()
                    val state = displayState(flow, flow.state(player.uniqueId.toPlayerId(), now))
                    buildJsonObject {
                        put("now", now)
                        put("state", json.encodeToJsonElement(state))
                        if (outcome?.success == false) put("error", outcome.message ?: "Действие недоступно")
                        if (!state.publicGamesEnabled && flow.manualOpen == null && config.schedule.enabled)
                            put("opening", nextOpening(config.schedule, now))
                        if (state.match != null && state.matchPublic == true) {
                            put("teams", roster(flow.draft?.roster))
                        }
                    }
                } ?: return@launch
                val bytes = response.toString().encodeToByteArray()
                if (bytes.size <= 131072 && current(connection, player)) player.sendPluginMessage(channel, bytes)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                plugin.logger.warn("Cannot update SvoLobby display ({})", e.javaClass.simpleName)
            }
        }
    }

    /** Player and squad UUIDs stay on Velocity. Group numbers are local to this one response. */
    private fun roster(roster: MatchRoster?) = buildJsonArray {
        val directory = plugin.squads.directory
        val names = directory.rows.associate { it.squad.id to it.squad.name.take(80) }
        val groups = mutableMapOf<String, Int>()
        for (side in roster?.sides.orEmpty().take(3)) addJsonObject {
            put("id", side.id)
            put("name", side.displayName.take(48))
            putJsonArray("players") {
                for (id in side.players) {
                    val member = plugin.server.getPlayer(id.uuid).orElse(null) ?: continue
                    val squad = directory.byUser[id.uuid]
                    val badge = member.tabList.getEntry(id.uuid).orElse(null)?.displayNameComponent?.orElse(null)
                        ?.let { prefix(it, member.username) }
                    addJsonObject {
                        put("nick", member.username)
                        if (squad != null && names[squad] != null) putJsonObject("squad") {
                            put("id", groups.getOrPut(squad) { groups.size }.toString())
                            put("name", names.getValue(squad))
                        }
                        if (badge != null) putJsonObject("badge") {
                            put("symbol", badge.first)
                            put("color", badge.second)
                        }
                    }
                }
            }
        }
    }

    companion object {
        internal fun command(raw: String, uuid: UUID, now: Long): LobbyRequest {
            val input = Json.parseToJsonElement(raw).jsonObject
            fun arg(name: String) = input[name]?.jsonPrimitive?.contentOrNull?.also { require(it.length in 1..128) }
            val action = LobbyAction.valueOf(requireNotNull(arg("action")))
            return LobbyRequest(UUID.randomUUID().toString(), uuid.toString(), action, now,
                ready = if (action == LobbyAction.READY) requireNotNull(input["ready"]?.jsonPrimitive?.booleanOrNull) else null,
                votingId = if (action == LobbyAction.VOTE) requireNotNull(arg("votingId")) else null,
                preset = if (action == LobbyAction.VOTE) requireNotNull(arg("preset")) else null,
                matchId = if (action == LobbyAction.JOIN) requireNotNull(arg("matchId")) else null,
                team = if (action == LobbyAction.JOIN) arg("team") else null)
        }

        internal fun displayState(flow: PublicFlow, state: LobbyState): LobbyState {
            val vote = flow.ballot ?: return state
            if (state.phase != ServerPhase.VOTING || state.options.isNotEmpty()) return state
            return state.copy(options = vote.options.map { (id, preset) -> preset.option(id) },
                voteCounts = vote.options.keys.associateWith { key -> vote.votes.values.count { it == key } })
        }

        internal fun nextOpening(schedule: PublicSchedule, now: Long): Long {
            val instant = Instant.ofEpochMilli(now).atZone(ZoneId.of(schedule.timezone))
            val today = instant.with(LocalTime.parse(schedule.open))
            return (if (today.isAfter(instant)) today else today.plusDays(1)).toInstant().toEpochMilli()
        }

        /** Read the rendered prefix, including inherited colours, without a hard LuckPerms dependency. */
        internal fun prefix(root: Component, username: String): Pair<String, String>? {
            val line = StringBuilder()
            var badge: Pair<String, String>? = null
            var end = -1
            fun visit(c: Component, inherited: String) {
                val color = c.color()?.asHexString()?.lowercase() ?: inherited
                if (c is TextComponent) {
                    val text = c.content()
                    if (badge == null) {
                        val i = text.indexOfFirst { !it.isWhitespace() && !it.isLetterOrDigit() && it !in "[]()<>_.-|" }
                        if (i >= 0) {
                            badge = String(Character.toChars(text.codePointAt(i))) to color
                            end = line.length + i
                        }
                    }
                    line.append(text)
                }
                c.children().forEach { visit(it, color) }
            }
            visit(root, "#ffffff")
            return badge?.takeIf { end >= 0 && end < line.indexOf(username) }
        }
    }
}
