package dev.svocraft.test

import com.mojang.brigadier.CommandDispatcher
import com.velocitypowered.api.command.CommandSource
import com.velocitypowered.api.proxy.*
import com.velocitypowered.api.proxy.server.RegisteredServer
import com.velocitypowered.api.proxy.server.ServerInfo
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.slf4j.LoggerFactory
import redis.clients.jedis.JedisPooled
import ru.lavafrai.svogame.shared.models.*
import ru.lavafrai.svogame.shared.models.game.status.SvoGameStatus
import ru.lavafrai.svogame.shared.models.match.*
import ru.lavafrai.svogame.shared.models.responses.GameFinishedResponse
import ru.lavafrai.svogame.shared.redis.RedisPaths
import ru.lavafrai.svogame.velocity.SvoVelocityPlugin
import ru.lavafrai.svogame.velocity.connector.GameServerConnector
import java.lang.reflect.Proxy
import java.net.InetSocketAddress
import java.util.Optional
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap

private inline fun <reified T> mock(crossinline call: (String, Array<out Any?>) -> Any?): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { self, method, args ->
        when (method.name) {
            "hashCode" -> System.identityHashCode(self)
            "equals" -> self === args?.firstOrNull()
            "toString" -> "test/" + T::class.java.simpleName
            else -> call(method.name, args ?: emptyArray())
        }
    } as T

private fun await(description: String, seconds: Int = 15, condition: () -> Boolean) {
    val end = System.nanoTime() + seconds * 1_000_000_000L
    while (!condition()) {
        check(System.nanoTime() < end) { "Timed out: $description" }
        Thread.sleep(60)
    }
    println("FLOW PASS $description")
}

/** Real plugin JAR, Koin, Velocity command tree, Redis, HTTP and event server.
 * Only the Velocity player connections, message sinks and server registry are test doubles. */
fun main(args: Array<String>) {
    val twoSideMap = args.getOrNull(1) ?: "trigger_training"
    val players = (1..10).associate { UUID(0, it.toLong()) to "Pilot$it" }
    val routes = ConcurrentHashMap<UUID, RegisteredServer>()
    val online = mutableListOf<Player>()
    fun server(name: String, port: Int): RegisteredServer = mock { fn, _ ->
        when (fn) {
            "getServerInfo" -> ServerInfo(name, InetSocketAddress("127.0.0.1", port))
            "getPlayersConnected" -> online.filter { routes[it.uniqueId]?.serverInfo?.name == name }
            else -> null
        }
    }
    val lobby = server("lobby", 25150)
    val game = server("game", 25151)
    for ((id, name) in players) {
        routes[id] = lobby
        online.add(mock<Player> { fn, params ->
            when (fn) {
                "getUniqueId" -> id
                "getUsername" -> name
                "isActive" -> true
                "hasPermission" -> when (name) {
                    "Pilot5" -> params[0] == "svogame.admin"
                    "Pilot6" -> params[0] == "svogame.trusted"
                    else -> false
                }
                "getCurrentServer" -> Optional.of(mock<ServerConnection> { method, _ ->
                    when (method) {
                        "getServer" -> routes[id]
                        "getServerInfo" -> routes[id]!!.serverInfo
                        else -> null
                    }
                })
                "createConnectionRequest" -> mock<ConnectionRequestBuilder> { method, _ ->
                    if (method == "connect" || method == "fireAndForget") routes[id] = params[0] as RegisteredServer
                    if (method == "connect") CompletableFuture.completedFuture(null) else null
                }
                else -> null
            }
        })
    }
    val proxy = mock<ProxyServer> { fn, params ->
        when (fn) {
            "getAllPlayers" -> online
            "getPlayer" -> Optional.ofNullable(online.firstOrNull { it.username == params[0] || it.uniqueId == params[0] })
            "getAllServers" -> listOf(lobby,game)
            else -> null
        }
    }
    val console = mock<CommandSource> { fn, params ->
        when (fn) {
            "hasPermission" -> true
            "sendMessage" -> println("FLOW admin " + params.firstOrNull())
            else -> null
        }
    }
    val plugin = SvoVelocityPlugin(proxy, LoggerFactory.getLogger("TriggerDriver"))
    plugin.lobbyServer = lobby
    plugin.gameServer = game
    plugin.startTriggerRecovery()
    // Deliberately leave the first finish unread until Redis recovery has returned players.
    val redis = JedisPooled("redis://127.0.0.1:" + args[0].toInt())
    val dispatcher = CommandDispatcher<CommandSource>()
    dispatcher.root.addChild(plugin.commands.buildCommand().node)
    fun cmd(s: String) = dispatcher.execute("svo $s", console)
    val admin = online[4]
    fun playerCmd(s: String, source: Player = admin) = dispatcher.execute("svo $s", source)
    fun suggestions(s: String) = dispatcher.getCompletionSuggestions(dispatcher.parse("svo $s", admin))
        .join().list.map { it.text }.toSet()
    fun active() = (plugin.getStatus() as? SvoGameStatus.InGame)?.ongoingGame
    fun id(index: Int) = UUID(0, index.toLong())
    fun side(index: Int) = plugin.triggerLobby.side(id(index))
    fun stored(): JsonObject? = redis.get(RedisPaths.SERVER_STATE_PATH)?.let { Json.parseToJsonElement(it).jsonObject }
    try {
        check(runCatching { dispatcher.execute("svo mm trigger 3", online.first()) }.isFailure)
        check(runCatching { dispatcher.execute("svo mm ctf", online.first()) }.isFailure)
        check(suggestions("mm ") == setOf("trigger", "ctf"))
        check(suggestions("mm trigger ") == setOf("2", "3"))
        check(cmd("mm") == 1 && cmd("mm trigger") == 1 && !plugin.triggerLobby.pending)
        check(runCatching { playerCmd("team mm") }.isFailure)
        check("mm" !in suggestions("team "))
        println("FLOW PASS single /svo mm entry, mode and side suggestions, no accidental matchmaking")
        check(runCatching { dispatcher.execute("svo start trigger trigger_training", online.first()) }.isFailure)
        check(runCatching { cmd("mm trigger 4") }.isFailure)
        check(cmd("start trigger trigger_training") == 0)
        check(plugin.isIdle())
        println("FLOW PASS permissions, missing roster and invalid side count")
        val late = online.removeLast()
        plugin.teamManager.addToSpectators(id(9).toPlayerId())
        check(cmd("trigger pin Pilot1 red") == 1)
        check(cmd("mm trigger 2") == 1)
        await("2 sides") { !plugin.triggerLobby.pending && plugin.triggerLobby.roster()?.sides?.size == 2 }
        check(side(1) == "red" && side(1) == side(2) && side(9) == TriggerSides.OBSERVER)
        fun edit(s: String) {
            check(playerCmd("team $s") == 1) { s }
            await("team $s") { !plugin.triggerLobby.pending }
        }
        fun repeatMM() {
            check(playerCmd("mm trigger 2") == 1)
            await("repeat MM") { !plugin.triggerLobby.pending }
        }
        val subcommands = setOf("join", "leave", "add", "remove", "wipe", "swap", "list", "shuffle")
        check(suggestions("team ").containsAll(subcommands))
        edit("add Pilot2 blue")
        check(side(1) == "red" && side(2) == "blue")
        repeatMM()
        check(side(1) == "red" && side(2) == "blue")
        check(plugin.triggerLobby.roster()!!.sides.none { s -> s.squads.values.flatten().any { it.uuid == id(1) } })
        edit("swap")
        check(side(1) == "blue" && side(2) == "red" && side(9) == TriggerSides.OBSERVER)
        repeatMM()
        check(side(1) == "blue" && side(2) == "red")
        edit("leave")
        check(side(5) == null)
        edit("shuffle")
        check(side(5) != null && side(1) == "blue" && side(2) == "red")
        edit("remove Pilot2")
        check(side(2) == null)
        repeatMM()
        check(side(2) == side(1))
        edit("remove all")
        check(plugin.triggerLobby.roster()!!.participants().isEmpty())
        edit("add Pilot1 defense")
        edit("join attack")
        check(side(1) == "blue" && side(5) == "red")
        edit("wipe")
        check(plugin.triggerLobby.roster()!!.participants().isEmpty())
        edit("add Pilot9 spectators")
        edit("add Pilot1 red")
        edit("list")
        println("FLOW PASS original team subcommands, admin split, repeated MM, 2-way swap, empty draft")
        check(cmd("mm trigger 3") == 1)
        await("3 sides") { !plugin.triggerLobby.pending && plugin.triggerLobby.roster()?.sides?.size == 3 }
        val roster = checkNotNull(plugin.triggerLobby.roster())
        for (next in listOf("green", "blue", "red")) {
            edit("swap")
            check(side(1) == next && side(2) == next && side(9) == TriggerSides.OBSERVER)
        }
        check(plugin.triggerLobby.roster() == roster)
        println("FLOW PASS three-way cycle blue -> red -> green -> blue, observer stable")
        check(roster.participants().size == 9 && roster.sides.none { it.players.isEmpty() })
        check(side(1) == "red" && side(1) == side(2) && side(3) == side(4) && side(9) == TriggerSides.OBSERVER)
        check(side(10) == null)
        check(suggestions("team join ") == setOf("blue", "red", "green", "spectators", "auto"))
        check(runCatching { playerCmd("team join red", online[5]) }.isFailure)
        check(runCatching { playerCmd("team add Pilot4 blue", online[0]) }.isFailure)
        check(cmd("trigger list") == 1)
        check(cmd("start trigger trigger_training") == 1)
        check(cmd("start trigger trigger_training") == 0)
        await("active after game server restart", 175) { active() != null }
        val match = checkNotNull(active())
        check(match.matchBootSpec?.roster == roster && match.gameId == match.matchBootSpec!!.matchId)
        await("roster transfer") { game.playersConnected.size == 9 }
        check(plugin.selectPlayerInitialServer(online.first()) === game)
        check(plugin.selectPlayerInitialServer(late) === lobby)
        online.add(late)
        check(suggestions("team add Pilot") == players.values.toSet())
        check(runCatching { playerCmd("team join spectators", online[0]) }.isFailure)
        check(runCatching { playerCmd("team join red", online[5]) }.isFailure)
        check(playerCmd("team add Pilot10 auto") == 1)
        await("late join with squad") { !plugin.triggerLobby.pending && side(10) == side(1) && routes[id(10)] === game }
        val firstSide = side(1)
        val newSide = roster.sides.first { it.id != firstSide }.id
        check(playerCmd("team add Pilot10 $newSide") == 1)
        await("manual transfer") { !plugin.triggerLobby.pending && side(10) == newSide && side(1) == firstSide }
        check(playerCmd("team join spectators") == 1)
        await("admin to spectators") { !plugin.triggerLobby.pending && side(5) == TriggerSides.OBSERVER }
        check(playerCmd("team join green") == 1)
        await("admin back to green") { !plugin.triggerLobby.pending && side(5) == "green" }
        check(playerCmd("team add Pilot10 spectators") == 1)
        await("other player to spectators") { !plugin.triggerLobby.pending && side(10) == TriggerSides.OBSERVER }
        check(cmd("trigger switch Pilot10 $newSide") == 1)
        await("strict switch retained") { !plugin.triggerLobby.pending && side(10) == newSide }
        check(cmd("trigger add Pilot10 red") == 1)
        await("strict add rejects duplicates") { !plugin.triggerLobby.pending && side(10) == newSide }
        val state = checkNotNull(stored())
        val serialized = state["match"]!!.jsonObject["game"]!!.jsonObject
        val serverGame = Json { ignoreUnknownKeys = true }.decodeFromJsonElement<ru.lavafrai.svogame.shared.models.game.status.OngoingGame>(serialized)
        check(serverGame.matchBootSpec == active()!!.matchBootSpec)
        check(serverGame.players.size == 10 && serverGame.spectatorTeam == listOf(id(9).toPlayerId()))
        val connector = org.koin.core.context.GlobalContext.get().get<GameServerConnector>()
        check(runBlocking { connector.cancelTrigger(UUID.randomUUID()) }.isFailure)
        plugin.finishGame(GameFinishedResponse(null, match.copy(gameId = UUID.randomUUID())))
        check(active() != null && stored() != null)
        println("FLOW PASS stale cancellation and game finish ignored")
        plugin.updateGameStatus(SvoGameStatus.Idle())
        await("restore lost in-memory proxy state", 18) { active()?.matchBootSpec == serverGame.matchBootSpec }
        check(plugin.selectPlayerInitialServer(late) === game)
        check(side(10) == newSide)
        check(cmd("cancel") == 1)
        await("server closed and proxy received result", 25) { stored() == null && plugin.isIdle() }
        check(redis.get(RedisPaths.LAST_TRIGGER_RESULT) != null)
        println("FLOW PASS recovery without finish notification")
        plugin.listenForMatches()
        await("all players returned") { lobby.playersConnected.size == 10 && plugin.triggerLobby.roster() == null }
        val offline = online.filter { it !== admin }
        online.removeAll(offline.toSet())
        check(lobby.playersConnected.single() === admin)
        check(cmd("mm trigger 2") == 1)
        await("next draft") { !plugin.triggerLobby.pending && plugin.triggerLobby.roster()?.sides?.size == 2 }
        check(playerCmd("team join spectators") == 1)
        await("solo observing") { !plugin.triggerLobby.pending && side(5) == TriggerSides.OBSERVER }
        check(cmd("start trigger $twoSideMap") == 0 && plugin.isIdle())
        check(playerCmd("team join blue") == 1)
        await("solo fighter") { !plugin.triggerLobby.pending && side(5) == "blue" }
        check(cmd("start trigger $twoSideMap") == 1)
        await("next game", 175) { active()?.modeId == GameModeIds.TRIGGER }
        check(active()!!.gameId != match.gameId && active()!!.matchBootSpec!!.roster.sides.size == 2)
        val scores = stored()!!["match"]!!.jsonObject["payload"]!!.jsonObject["scores"]!!.jsonObject
        check(scores.keys == setOf("blue","red") && scores.values.all { it.jsonPrimitive.int == 0 })
        plugin.finishGame(GameFinishedResponse(null, match))
        check(active() != null)
        await("2 sides transferred") { game.playersConnected.singleOrNull() === admin }
        check(suggestions("team join ") == setOf("blue", "red", "spectators", "auto"))
        check(active()!!.players.size == 1)
        check(playerCmd("team join red") == 1)
        await("solo transfer to red") { !plugin.triggerLobby.pending && side(5) == "red" }
        check(playerCmd("team join spectators") == 1)
        await("solo live spectator") { !plugin.triggerLobby.pending && side(5) == TriggerSides.OBSERVER }
        check(playerCmd("team join blue") == 1)
        await("solo return from spectators") { !plugin.triggerLobby.pending && side(5) == "blue" }
        check(active()!!.players.size == 1 && active()!!.spectatorTeam.isEmpty())
        await("timeout and return", 35) { plugin.isIdle() && lobby.playersConnected.size == 1 }
        online.addAll(offline)
        check(plugin.triggerLobby.roster() == null)
        check(playerCmd("mm ctf") == 1)
        await("CTF matchmaking from /svo mm") {
            !plugin.triggerLobby.pending && plugin.teamManager.attackTeam.isNotEmpty() &&
                plugin.teamManager.defenseTeam.isNotEmpty() && plugin.triggerLobby.roster() == null
        }
        plugin.teamManager.clearAllTeams()
        plugin.teamManager.addToAttack(id(1).toPlayerId())
        plugin.teamManager.addToDefense(id(2).toPlayerId())
        check(cmd("start ctf $twoSideMap") == 1)
        await("CTF after 2 Trigger games", 175) { active()?.modeId == GameModeIds.CTF }
        check(active()!!.matchBootSpec == null && active()!!.players.size == 2 && active()!!.result == null)
        await("CTF transfer") { game.playersConnected.size == 2 }
        await("CTF return", 35) { plugin.isIdle() && lobby.playersConnected.size == 10 }
        println("FLOW DONE")
    } finally {
        plugin.pluginScope.cancel()
        redis.close()
    }
}
