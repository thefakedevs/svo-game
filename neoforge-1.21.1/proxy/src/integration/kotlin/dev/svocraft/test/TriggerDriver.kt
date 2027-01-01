package dev.svocraft.test

import com.mojang.brigadier.CommandDispatcher
import com.velocitypowered.api.command.CommandSource
import com.velocitypowered.api.proxy.*
import com.velocitypowered.api.proxy.server.RegisteredServer
import com.velocitypowered.api.proxy.server.ServerInfo
import kotlinx.coroutines.*
import kotlinx.serialization.encodeToString
import ru.lavafrai.svogame.shared.redis.readRedisSubscription
import kotlinx.serialization.json.*
import org.slf4j.LoggerFactory
import redis.clients.jedis.JedisPooled
import ru.lavafrai.svogame.shared.models.*
import ru.lavafrai.svogame.shared.models.match.*
import ru.lavafrai.svogame.shared.models.responses.GameFinishedResponse
import ru.lavafrai.svogame.shared.redis.RedisPaths
import ru.lavafrai.svogame.shared.redis.VoiceSquads
import ru.lavafrai.svogame.velocity.SvoVelocityPlugin
import java.lang.reflect.Proxy
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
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
    val notices = java.util.concurrent.CopyOnWriteArrayList<Pair<UUID, String>>()
    val simulateFailedTransfer = java.util.concurrent.atomic.AtomicBoolean(true)
    val tolerantJson = Json { ignoreUnknownKeys = true }
    val online = java.util.concurrent.CopyOnWriteArrayList<Player>()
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
                "sendMessage" -> {
                    val message = (params.firstOrNull() as? net.kyori.adventure.text.TextComponent)?.content()
                    if (message?.startsWith("Ваша сторона — ") == true) notices.add(id to message)
                    null
                }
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
                "createConnectionRequest" -> mock<ConnectionRequestBuilder> connection@{ method, _ ->
                    if (method == "connect" && name == "Pilot10" && params[0] === game &&
                        simulateFailedTransfer.compareAndSet(true, false)) {
                        return@connection CompletableFuture.failedFuture<Any>(IllegalStateException("Test connection refused"))
                    }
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
    val logger = LoggerFactory.getLogger("TriggerDriver")
    val redisUrl = "redis://127.0.0.1:" + args[0].toInt()
    val redis = JedisPooled(redisUrl)
    val dispatcher = CommandDispatcher<CommandSource>()
    fun makePlugin(listen: Boolean): SvoVelocityPlugin {
        val p = SvoVelocityPlugin(proxy, logger)
        p.lobbyServer = lobby
        p.gameServer = game
        p.squads.start()
        p.matches.start(listen)
        await("sync with game and squad backend") {
            p.matches.view.synced && p.matches.catalog.maps.isNotEmpty() && p.squads.rows.isNotEmpty()
        }
        return p
    }
    var plugin = makePlugin(false)
    dispatcher.root.addChild(plugin.commands.buildCommand().node)
    fun closePlugin() {
        plugin.pluginScope.cancel()
        plugin.jedisHolder.pooled().close()
        org.koin.core.context.stopKoin()
    }
    fun restart(listen: Boolean = false) {
        closePlugin()
        plugin = makePlugin(listen)
    }
    val admin = online[4]
    fun cmd(s: String, ok: Boolean = true, source: CommandSource = console) {
        println("FLOW cmd $s")
        check(runBlocking { plugin.commands.execute(source, s) } == ok) { "Unexpected command result: $s" }
    }
    fun edit(action: String) = cmd("team $action", source = admin)
    fun suggestions(s: String, source: Player = admin) = dispatcher.getCompletionSuggestions(dispatcher.parse("svo $s", source))
        .join().list.map { it.text }.toSet()
    fun active() = plugin.matches.view.game?.takeIf { plugin.matches.view.phase == ServerPhase.IN_GAME }
    fun id(index: Int) = UUID(0,index.toLong())
    fun side(index: Int): String? {
        val roster = plugin.matches.view.draft?.roster ?: return null
        return roster.sideOf(id(index)) ?: TriggerSides.OBSERVER.takeIf { id(index).toPlayerId() in roster.spectators }
    }
    fun stored(): JsonObject? = redis.get(RedisPaths.SERVER_STATE_PATH)?.let { Json.parseToJsonElement(it).jsonObject }
    fun request(index: Int, action: LobbyAction = LobbyAction.STATUS, ready: Boolean? = null,
                vote: String? = null, preset: String? = null, match: String? = null) =
        LobbyRequest(UUID.randomUUID().toString(), id(index).toString(), action, System.currentTimeMillis(),
            ready, vote, preset, match)
    fun api(req: LobbyRequest, ok: Boolean = true): LobbyState? = runBlocking {
        val ready = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<String>()
        val reader = launch(Dispatchers.IO) {
            try {
                readRedisSubscription(redisUrl, listOf(RedisPaths.reply(RedisPaths.LOBBY_RESPONSE,req.requestId)),
                    onReady = { ready.complete(Unit) }) { _, text -> answer.complete(text) }
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                throw e
            }
        }
        try {
            withTimeout(12_000) {
                ready.await()
                check(redis.publish(RedisPaths.LOBBY_REQUEST, Json.encodeToString(req)) == 1L)
                val response = Json.decodeFromString<LobbyResponse>(answer.await())
                check(response.requestId == req.requestId && response.success == ok) { "$req -> $response" }
                response.state
            }
        } finally { reader.cancelAndJoin() }
    }
    val configPath = java.nio.file.Path.of("svo-velocity-config.json")
    val original = java.nio.file.Files.readString(configPath)
    try {
        if (args.getOrNull(2) == "extended") {
            plugin.matches.subscribeEvents()
            cmd("public close")
            cmd("reload catalog")
            cmd("setup trio")
            edit("add Pilot1 red")
            cmd("start")
            val cancelled = checkNotNull(plugin.matches.view.matchId).toString()
            await("accepted launch before cancellation") { stored()?.get("matchId")?.jsonPrimitive?.content == cancelled }
            cmd("cancel")
            check(plugin.matches.view.phase == ServerPhase.LOBBY && api(request(1))?.committed == false)
            await("cancelled boot cannot start a game",175) { plugin.matches.catalog.preparedMatchId == cancelled }
            check(active() == null && plugin.matches.view.phase == ServerPhase.LOBBY)
            cmd("setup extraction trigger_training")
            edit("add Pilot10 spectators")
            cmd("start")
            await("Extraction manual",175) { active()?.modeId == GameModeIds.EXTRACTION }
            check(active()!!.spectatorTeam == listOf(id(10).toPlayerId()))
            check(active()!!.matchBootSpec!!.roster.participants().size == 10)
            cmd("cancel")
            await("Extraction finished",40) { plugin.matches.view.phase == ServerPhase.LOBBY }
            cmd("edit start trigger_training extraction")
            fun editing(map: String) = plugin.matches.view.editor?.let {
                it.map == map && it.pending == null && !it.loading
            } == true
            await("editor open",175) { editing("trigger_training") }
            check(suggestions("edit switch ") == setOf("alternate"))
            cmd("edit switch alternate")
            await("editor switched") { editing("alternate") }
            cmd("edit save confirm",false)
            cmd("edit save")
            cmd("edit save confirm")
            await("editor saved",240) { editing("alternate") && plugin.matches.catalog.backups.size == 1 }
            val backup = plugin.matches.catalog.backups.single()
            cmd("edit saveas forked")
            await("editor forked",240) { editing("alternate") && plugin.matches.catalog.backups.size == 2 }
            check(plugin.matches.catalog.maps.single { it.id == "alternate" }.archivePath == "maps/forked.zip")
            check(plugin.matches.catalog.maps.single { it.id == "trigger_training" }.archivePath == "maps/trigger_training.zip")
            check(suggestions("edit switch ").isEmpty())
            cmd("edit stop")
            await("editor stopped") { plugin.matches.view.phase == ServerPhase.LOBBY }
            cmd("map restore trigger_training $backup")
            cmd("map restore trigger_training $backup confirm")
            await("archive restored",240) {
                plugin.matches.view.phase == ServerPhase.LOBBY && plugin.matches.catalog.backups.size == 3
            }
            cmd("setup flag")
            check(suggestions("setup rule flagStandSupply ") == setOf("PUBLIC", "ALWAYS", "MANUAL", "reset"))
            cmd("setup rule flagStandSupply BAD",false)
            cmd("setup rule flagStandSupply MANUAL")
            cmd("setup rule flagStandSupply reset")
            edit("add Pilot1 attack")
            edit("add Pilot2 defense")
            cmd("team swap")
            cmd("setup public true")
            cmd("mm undo")
            check(plugin.matches.view.draft!!.public)
            cmd("setup public false")
            cmd("setup rule preparationSeconds 5m")
            cmd("setup rule timeoutSeconds 3m")
            cmd("setup rule flagCaptureRadius 2.5")
            cmd("start")
            await("manual CTF",175) { active()?.modeId == GameModeIds.CTF }
            val flag = checkNotNull(active())
            check((flag.expectedEnd - flag.expectedPreparationsEnd).inWholeSeconds == 180L)
            check(flag.matchBootSpec!!.ruleOverrides().getValue("flagCaptureRadius").jsonPrimitive.double == 2.5)
            cmd("match finish defense")
            await("manual CTF return",45) { plugin.matches.view.phase == ServerPhase.LOBBY && lobby.playersConnected.size == 10 }
            cmd("public open")
            cmd("balance shuffle true")
            for (i in 1..6) api(request(i,LobbyAction.READY,true))
            val ballot = api(request(1))!!
            check(ballot.phase == ServerPhase.VOTING)
            api(request(1,LobbyAction.VOTE,vote=ballot.votingId,preset="trio"))
            api(request(6,LobbyAction.READY,false))
            await("natural vote and public Trigger",200) { active()?.modeId == GameModeIds.TRIGGER }
            await("only five volunteers") { game.playersConnected.size == 5 && lobby.playersConnected.size == 5 }
            val publicRoster = checkNotNull(active()!!.matchBootSpec).roster
            check(publicRoster.sides.map { it.players.size }.sorted() == listOf(1, 2, 2))
            check(side(1) == side(2) && side(3) == side(4) && side(1) != side(3))
            val choices = api(request(6))!!.joinableTeams
            check(choices == listOf(side(5)))
            api(request(6,LobbyAction.JOIN,match=active()!!.gameId.toString()).copy(team=choices.single()))
            await("public Trigger balances new arrival") { game.playersConnected.size == 6 }
            check(api(request(7))!!.joinableTeams.size == 3)
            cmd("match finish blue")
            await("public Trigger return",40) { plugin.matches.view.phase == ServerPhase.LOBBY && lobby.playersConnected.size == 10 }
            check(api(request(1))?.readyCount == 0)
            println("FLOW EXTENDED DONE")
            return
        }
        for (u in listOf(online.first(), online[5])) {
            for (s in listOf("help","status","balance shuffle true","ready add Pilot1","team join red","mm all","start","public open")) {
                check(runCatching { dispatcher.execute("svo $s", u) }.isFailure)
            }
            check(suggestions("team ",u).isEmpty())
            cmd("status", false, u)
        }
        check(suggestions("setup ").containsAll(setOf("ctf","trigger","trio","flag")))
        check(suggestions("setup trigger trigger_training ") == setOf("2","3"))
        check("team" !in suggestions(""))
        check(suggestions("balance shuffle ") == setOf("true","false","reset"))
        cmd("balance shuffle true")
        check(plugin.matches.flow.shuffle)
        cmd("balance shuffle reset")
        check(!plugin.matches.flow.shuffle)
        cmd("balance shuffle on", false)
        cmd("start", false)
        cmd("setup trigger trigger_training 4", false)
        cmd("public close")
        api(request(1,LobbyAction.READY,true), false)
        cmd("public open")
        val first = request(1,LobbyAction.READY,true)
        check(api(first) == api(first))
        api(first.copy(ready=false), false)
        api(request(1,LobbyAction.READY,true).copy(issuedAtMs=0), false)
        for (i in 2..9) check(api(request(i,LobbyAction.READY,true))?.phase == ServerPhase.LOBBY)
        val voting = api(request(10,LobbyAction.READY,true))!!
        check(voting.readyCount == 10 && voting.options.map { it.id } == listOf("trio","flag"))
        check(voting.phase == ServerPhase.VOTING)
        api(request(1,LobbyAction.VOTE,vote=voting.votingId,preset="trio"))
        check(api(request(1,LobbyAction.VOTE,vote=voting.votingId,preset="flag"))?.selected == "flag")
        api(request(1,LobbyAction.VOTE,vote="obsolete",preset="flag"), false)
        val config = Json.parseToJsonElement(original).jsonObject
        val changed = JsonObject(config + ("voting" to buildJsonObject {
            put("presets", buildJsonArray { add("flag"); add("trio") })
            put("durationSeconds",17)
        }))
        java.nio.file.Files.writeString(configPath, changed.toString())
        cmd("reload")
        check(api(request(1))?.options == voting.options)
        java.nio.file.Files.writeString(configPath, changed.toString().replace("\"flag\"","\"missing\""))
        cmd("reload",false)
        check(plugin.matches.config.voting.presets == listOf("flag","trio"))
        cmd("public close")
        check(api(request(1))?.phase == ServerPhase.LOBBY)
        java.nio.file.Files.writeString(configPath, original)
        cmd("reload")
        println("FLOW PASS permissions, ordered lobby vote, duplicate API, stale vote, atomic config reload")
        val late = online.removeAt(online.lastIndex)
        cmd("setup trigger trigger_training 2")
        cmd("start", false)
        val squadId = plugin.squads.getSquadId(id(1))!!
        cmd("squad add $squadId auto")
        check(side(1) != null && side(1) == side(2))
        edit("clear")
        notices.clear()
        edit("join spectators")
        cmd("mm preview")
        check(notices.toList() == listOf(id(5) to "Ваша сторона — Наблюдатели"))
        cmd("mm all")
        check(side(5) == TriggerSides.OBSERVER && notices.size == online.size)
        check(notices.map { it.first }.toSet() == online.map { it.uniqueId }.toSet())
        cmd("mm all")
        cmd("team list")
        check(notices.size == online.size)
        edit("clear")
        cmd("mm all")
        check(side(5) in setOf("blue", "red"))
        edit("join spectators")
        check(side(5) == TriggerSides.OBSERVER && notices.last() == (id(5) to "Ваша сторона — Наблюдатели"))
        cmd("mm reroll")
        check(side(5) == TriggerSides.OBSERVER)
        println("FLOW PASS personal assignment notices, no preview duplicates, spectators before and after MM")
        edit("clear")
        edit("add Pilot9 spectators")
        edit("pin Pilot1 red")
        cmd("mm all")
        check(side(1) == "red" && side(1) == side(2) && side(9) == TriggerSides.OBSERVER)
        check(suggestions("team ").containsAll(setOf("join","leave","add","remove","clear","swap","list")))
        edit("add Pilot2 blue")
        cmd("mm")
        check(side(1) == "red" && side(2) == "blue")
        check(plugin.matches.view.draft!!.roster.sides.none { s -> s.squads.values.flatten().any { it.uuid == id(1) } })
        edit("swap")
        cmd("mm")
        check(side(1) == "blue" && side(2) == "red" && side(9) == TriggerSides.OBSERVER)
        edit("leave")
        cmd("mm random")
        check(side(5) == null && side(1) == "blue")
        edit("remove Pilot2")
        check(side(2) == null)
        cmd("mm all")
        check(side(2) == side(1))
        edit("clear")
        check(plugin.matches.view.draft!!.roster.participants().isEmpty())
        cmd("team add Pilot1 defense",false)
        edit("add Pilot9 spectators")
        edit("add Pilot1 red")
        edit("list")
        cmd("setup teams 3")
        cmd("setup rule scoreLimit 400")
        cmd("setup rule scoreLimit -1",false)
        cmd("setup rule preparationSeconds 5m")
        cmd("preset save local")
        cmd("preset copy local other")
        cmd("preset delete other confirm",false)
        cmd("preset delete other")
        cmd("preset delete other confirm")
        cmd("setup rule scoreLimit reset")
        cmd("preset load local")
        cmd("mm all")
        val roster = checkNotNull(plugin.matches.view.draft?.roster)
        for (next in listOf("green","blue","red")) {
            edit("swap")
            check(side(1) == next && side(2) == next && side(9) == TriggerSides.OBSERVER)
        }
        check(plugin.matches.view.draft?.roster == roster)
        check(roster.participants().size == 9 && roster.sides.none { it.players.isEmpty() })
        check(side(1) == "red" && side(1) == side(2) && side(3) == side(4) && side(9) == TriggerSides.OBSERVER)
        check(side(10) == null)
        check(suggestions("team join ") == setOf("blue","red","green","spectators","auto"))
        println("FLOW PASS 3 sides, manual split, pinned assignments, swap, presets and explicit mm all")
        cmd("start")
        cmd("start",false)
        val sealed = api(request(1))!!
        check(sealed.committed && sealed.team == "red" && sealed.phase == ServerPhase.STARTING)
        check(redis.get(RedisPaths.PROXY_SESSION).contains(sealed.matchId!!))
        api(request(1,LobbyAction.READY,false),false)
        val dropped = online.removeAt(0)
        plugin.matches.disconnected(dropped)
        await("server accepted wipe") { stored()?.get("matchId")?.jsonPrimitive?.content == sealed.matchId }
        restart()
        online.add(0,dropped)
        check(plugin.matches.view.phase == ServerPhase.STARTING)
        check(api(request(1))?.team == "red")
        await("active after game server restart",175) { active() != null }
        val match = checkNotNull(active())
        check(match.matchBootSpec?.roster == roster && match.gameId.toString() == sealed.matchId)
        check(match.matchBootSpec!!.ruleOverrides().getValue("scoreLimit").jsonPrimitive.int == 400)
        await("roster transfer") { game.playersConnected.size == 9 }
        if (args.getOrNull(3) == "voice") runBlocking {
            val fixture = Path.of("voice-site.txt")
            val updates = kotlinx.coroutines.channels.Channel<VoiceSquads>(kotlinx.coroutines.channels.Channel.CONFLATED)
            val feed = launch(Dispatchers.IO) {
                try {
                    readRedisSubscription(redisUrl, listOf(RedisPaths.VOICE_SQUADS), onReady = {}) { _, payload ->
                        updates.trySend(Json.decodeFromString<VoiceSquads>(payload))
                    }
                } catch (e: Exception) {
                    currentCoroutineContext().ensureActive()
                    throw e
                }
            }
            suspend fun expect(map: Map<UUID, String>) = withTimeout(12_000L) {
                do {
                    val next = updates.receive()
                    check(next.matchId == match.gameId)
                } while (next.members != map)
            }
            try {
                val a = id(301).toString()
                val b = id(303).toString()
                val original = mapOf(id(1) to a, id(2) to a, id(3) to b, id(4) to b)
                expect(original)
                Files.writeString(fixture, "down")
                await("temporary squad service failure") { plugin.squads.lastError != null }
                check(plugin.squads.getSquadId(id(2)) == a)
                expect(original)
                Files.writeString(fixture, "move")
                expect(original + (id(2) to b))
                Files.writeString(fixture, "empty")
                expect(emptyMap())
                Files.writeString(fixture, "normal")
                expect(original)
                check(active()?.matchBootSpec == match.matchBootSpec)
                println("FLOW PASS voice directory survives outage, updates, clears and restores without changing teams")
            } finally {
                feed.cancelAndJoin()
                Files.deleteIfExists(fixture)
            }
        }
        check(plugin.selectPlayerInitialServer(online.first()) === game)
        check(plugin.selectPlayerInitialServer(late) === lobby)
        online.add(late)
        val current = CommandDispatcher<CommandSource>()
        current.root.addChild(plugin.commands.buildCommand().node)
        check(current.getCompletionSuggestions(current.parse("svo team add Pilot",admin)).join().list.map { it.text }.toSet() == players.values.toSet())
        api(request(10,LobbyAction.JOIN,match=sealed.matchId),false)
        check(api(request(10))!!.balanceSizes.isEmpty())
        cmd("match public true")
        val open = api(request(10))!!
        check(open.balanceSizes == mapOf("blue" to 3, "red" to 3, "green" to 2))
        check(open.joinableTeams == listOf("green") && api(request(9))!!.joinableTeams.isEmpty())
        val offlineRed = online.single { it.uniqueId == id(1) }
        online.remove(offlineRed)
        plugin.matches.disconnected(offlineRed)
        check(api(request(10))!!.balanceSizes == open.balanceSizes)
        val session = Json.parseToJsonElement(redis.get(RedisPaths.PROXY_SESSION)).jsonObject
        check(id(1).toString() in session.getValue("offlineSince").jsonObject)
        val immediate = JsonObject(config + ("balance" to buildJsonObject { put("reconnectGraceSeconds",0) }))
        java.nio.file.Files.writeString(configPath, immediate.toString())
        cmd("reload config")
        val expired = api(request(10))!!
        check(expired.joinableTeams == listOf("red", "green") && expired.teamSizes == open.teamSizes)
        online.add(0, offlineRed)
        check(plugin.selectPlayerInitialServer(offlineRed) === game && api(request(1))!!.team == "red")
        check(api(request(10))!!.joinableTeams == listOf("green"))
        java.nio.file.Files.writeString(configPath, original)
        cmd("reload config")
        cmd("balance")
        val join = request(10,LobbyAction.JOIN,match=sealed.matchId)
        api(join.copy(requestId=UUID.randomUUID().toString(),team="red"),false)
        api(join.copy(requestId=UUID.randomUUID().toString(),team="spectators"),false)
        check(api(join) == api(join))
        await("late auto refuses a larger squad side") { side(10) == "green" && routes[id(10)] === game }
        check(api(request(10,LobbyAction.JOIN,match=sealed.matchId).copy(team="red"))!!.team == "green")
        edit("remove Pilot10")
        await("reopen late slot") { routes[id(10)] === lobby }
        val thirdRed = roster.sides.single { it.id == "red" }.players.single { it.uuid !in setOf(id(1), id(2)) }
        edit("add ${players.getValue(thirdRed.uuid)} green")
        api(request(10,LobbyAction.JOIN,match=sealed.matchId).copy(team="green"),false)
        check(api(request(10))!!.joinableTeams == listOf("red"))
        api(request(10,LobbyAction.JOIN,match=sealed.matchId))
        await("late join on eligible squad side") { side(10) == side(1) && routes[id(10)] === game }
        check(!simulateFailedTransfer.get())
        println("FLOW PASS retry after refused connection")
        cmd("match public false")
        val firstSide = side(1)
        val newSide = roster.sides.first { it.id != firstSide }.id
        edit("add Pilot10 $newSide")
        edit("add Pilot10 $newSide")
        check(side(10) == newSide && side(1) == firstSide)
        edit("join spectators")
        check(side(5) == TriggerSides.OBSERVER)
        edit("join green")
        check(side(5) == "green")
        edit("add Pilot10 spectators")
        check(side(10) == TriggerSides.OBSERVER)
        edit("remove Pilot10")
        await("remove returns player") { routes[id(10)] === lobby && side(10) == null }
        edit("add Pilot10 $newSide")
        await("new assignment invalidates old return") { side(10) == newSide && routes[id(10)] === game }
        cmd("match skipprep")
        val state = checkNotNull(stored())
        val serialized = state["match"]!!.jsonObject["game"]!!.jsonObject
        val serverGame = tolerantJson.decodeFromJsonElement<ru.lavafrai.svogame.shared.models.game.status.OngoingGame>(serialized)
        check(serverGame.matchBootSpec == active()!!.matchBootSpec)
        check(serverGame.players.size == 10 && serverGame.spectatorTeam == listOf(id(9).toPlayerId()))
        check(runBlocking { plugin.connector.control(UUID.randomUUID(),"cancel") }.isFailure)
        restart()
        check(active()?.matchBootSpec == serverGame.matchBootSpec && side(10) == newSide)
        check(plugin.selectPlayerInitialServer(late) === game)
        routes[admin.uniqueId] = lobby
        Thread.sleep(1400)
        check(routes[admin.uniqueId] === lobby && side(5) == "green")
        routes[admin.uniqueId] = game
        println("FLOW PASS stale cancellation, server jump and proxy recovery")
        check(runBlocking { plugin.connector.control(match.gameId,"cancel") }.isSuccess)
        await("server closed and proxy received result",25) { stored() == null && plugin.matches.view.phase == ServerPhase.LOBBY }
        check(redis.get(RedisPaths.LAST_TRIGGER_RESULT) != null)
        println("FLOW PASS recovery without finish notification")
        plugin.matches.subscribeEvents()
        await("all players returned") { lobby.playersConnected.size == 10 && plugin.matches.view.draft == null }
        val offline = online.filter { it !== admin }
        online.removeAll(offline.toSet())
        check(lobby.playersConnected.single() === admin)
        cmd("public close")
        cmd("setup trigger $twoSideMap 2")
        cmd("setup rule preparationSeconds 2s")
        cmd("setup rule timeoutSeconds 7s")
        println("FLOW PASS next draft")
        edit("join spectators")
        cmd("start",false)
        edit("join blue")
        cmd("start")
        await("next game",175) { active()?.modeId == GameModeIds.TRIGGER }
        check(active()!!.gameId != match.gameId && active()!!.matchBootSpec!!.roster.sides.size == 2)
        val scores = stored()!!["match"]!!.jsonObject["payload"]!!.jsonObject["scores"]!!.jsonObject
        check(scores.keys == setOf("blue","red") && scores.values.all { it.jsonPrimitive.int == 0 })
        redis.publish(RedisPaths.GAME_FINISHED_CHANNEL,Json.encodeToString(GameFinishedResponse(null, match)))
        await("2 sides transferred") { game.playersConnected.singleOrNull() === admin }
        check(active()!!.players.size == 1)
        edit("join red")
        check(side(5) == "red")
        edit("join spectators")
        check(side(5) == TriggerSides.OBSERVER)
        edit("join blue")
        check(active()!!.players.size == 1 && active()!!.spectatorTeam.isEmpty())
        await("timeout and return",35) { plugin.matches.view.phase == ServerPhase.LOBBY && lobby.playersConnected.size == 1 }
        online.addAll(offline)
        check(plugin.matches.view.draft == null)
        cmd("public open")
        for (i in 1..9) check(api(request(i,LobbyAction.READY,true))?.phase == ServerPhase.LOBBY)
        val ballot = api(request(10,LobbyAction.READY,true))!!
        check(ballot.phase == ServerPhase.VOTING)
        for (i in 1..8) api(request(i,LobbyAction.VOTE,vote=ballot.votingId,preset="flag"))
        for (i in 9..10) api(request(i,LobbyAction.READY,false))
        cmd("vote stop")
        val ctfDraft = plugin.matches.view.draft!!
        check(ctfDraft.roster.participants().size == 8 && ctfDraft.roster.sides.all { it.players.isNotEmpty() })
        await("CTF automatic sealed start",15) { plugin.matches.view.phase == ServerPhase.STARTING }
        val ctf = api(request(9))!!
        check(ctf.match?.mode == "ctf" && !ctf.committed && ctf.joinableTeams.isEmpty())
        api(request(9,LobbyAction.JOIN,match=ctf.matchId).copy(team="attack"),false)
        api(request(9,LobbyAction.JOIN,match=sealed.matchId),false)
        check(api(request(9,LobbyAction.JOIN,match=ctf.matchId))!!.queued)
        cmd("public close")
        await("CTF after 2 Trigger games",175) { active()?.modeId == GameModeIds.CTF }
        await("CTF queue") { game.playersConnected.size == 9 }
        check(active()!!.matchBootSpec!!.ruleOverrides()["flagPickupSeconds"]?.jsonPrimitive?.int == 13)
        check("scoreLimit" !in active()!!.matchBootSpec!!.ruleOverrides())
        val selected = api(request(10))!!.joinableTeams.single()
        val larger = if (selected == "attack") "defense" else "attack"
        api(request(10,LobbyAction.JOIN,match=ctf.matchId).copy(team=larger),false)
        val preferred = request(10,LobbyAction.JOIN,match=ctf.matchId).copy(team=selected)
        check(api(preferred)!!.team == selected && api(preferred)!!.joinableTeams.isEmpty())
        await("CTF open after cutoff") { game.playersConnected.size == 10 }
        edit("add Pilot10 attack")
        edit("add Pilot10 defense")
        check(id(10).toPlayerId() in active()!!.defenseTeam)
        edit("remove Pilot10")
        await("CTF removal") { game.playersConnected.size == 9 }
        cmd("match public false")
        api(request(10,LobbyAction.JOIN,match=ctf.matchId), false)
        restart(true)
        check(active()?.players?.size == 9)
        check(api(request(10))!!.matchId == null)
        println("FLOW PASS CTF transfer")
        await("CTF return",35) { plugin.matches.view.phase == ServerPhase.LOBBY && lobby.playersConnected.size == 10 }
        check(api(request(1))?.readyCount == 0)
        val last = checkNotNull(plugin.matches.flow.last).roster
        check(plugin.matches.flow.previousTeams.size == 9)
        restart(true)
        check(plugin.matches.flow.previousTeams.size == 9)
        cmd("balance shuffle false")
        cmd("match rematch")
        check(plugin.matches.view.phase == ServerPhase.DRAFT && !plugin.matches.view.draft!!.public)
        check(plugin.matches.view.draft!!.roster == last)
        cmd("cancel")
        cmd("balance shuffle true")
        cmd("match rematch")
        val mixed = plugin.matches.view.draft!!.roster
        check(mixed.sides.map { it.players.size }.sorted() == listOf(4,5))
        check(mixed.sides.all { side -> side.players.map { last.sideOf(it.uuid) }.distinct().size == 2 })
        check(side(1) == side(2) && side(3) == side(4) && side(10) == null)
        cmd("mm undo")
        check(plugin.matches.view.draft!!.roster == last)
        cmd("cancel")
        println("FLOW PASS rematch toggle, previous roster recovery and undo")
        println("FLOW DONE")
    } finally {
        closePlugin()
        redis.close()
    }
}
