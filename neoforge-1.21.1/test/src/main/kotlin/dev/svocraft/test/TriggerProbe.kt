package dev.svocraft.test

import com.mojang.authlib.GameProfile
import net.minecraft.client.KeyMapping
import net.minecraft.client.Minecraft
import net.minecraft.client.Screenshot
import net.minecraft.client.gui.screens.DeathScreen
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.players.PlayerList
import net.minecraft.world.Difficulty
import net.minecraft.world.InteractionHand
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.GameRules
import net.neoforged.neoforge.client.event.RenderFrameEvent
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.common.util.FakePlayer
import ru.lavafrai.svogame.gameMod.bootstrap.controllers.MatchController
import ru.lavafrai.svogame.gameMod.common.client.map.CommonMapClient
import ru.lavafrai.svogame.gameMod.common.client.map.CommonMapClientState as map
import ru.lavafrai.svogame.gameMod.common.client.map.CommonMapScreen
import ru.lavafrai.svogame.gameMod.common.map.CommonMapContent
import ru.lavafrai.svogame.gameMod.common.map.CommonMapGameRules
import ru.lavafrai.svogame.gameMod.common.map.CommonMapItem
import ru.lavafrai.svogame.gameMod.common.map.CommonMapServerState
import ru.lavafrai.svogame.gameMod.shared.api.SvoTeamResolver
import ru.lavafrai.svogame.gameMod.shared.api.events.GameEndedEvent
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.runtime.MatchRuntimeAccess
import ru.lavafrai.svogame.gameMod.trigger.TriggerHudPacket
import ru.lavafrai.svogame.gameMod.trigger.TriggerZone
import ru.lavafrai.svogame.gameMod.trigger.TriggerMode
import ru.lavafrai.svogame.gameMod.trigger.client.TriggerHud
import ru.lavafrai.svogame.score.economy.PlayerBalanceManager
import ru.lavafrai.svogame.shared.models.*
import ru.lavafrai.svogame.shared.models.match.*
import ru.lavafrai.svogame.shared.models.requests.AddPlayerRequest
import java.nio.file.Path
import java.util.UUID
import kotlin.math.abs

/** Local integrated-server match. Only the extra players and frag inputs are synthetic. */
object TriggerProbe {
    private enum class Phase { BOOT, TERRAIN, PREPARE, BATTLE, RESPAWN, WIN, DONE }
    @Volatile private var phase = Phase.BOOT
    @Volatile private var started = false
    @Volatile private var elapsed = 0
    @Volatile private var end: MatchResult? = null
    private var age = 0
    private var ready = 0
    private var mapFrames = 0
    private var firstX = 0.0
    private var firstZ = 0.0
    @Volatile private var prepShot = false
    private var hudShot = false
    @Volatile private var itemMapSeen = false
    @Volatile private var mapShot = false
    @Volatile private var revoked = false
    private var hotkeyPressed = false
    private var closedByServer = false
    private var respawnRequested = false
    private var respawned = false
    private var closedTicks = 0
    private lateinit var ally: FakePlayer
    private lateinit var enemy: FakePlayer
    private lateinit var green: FakePlayer
    private val packetField by lazy {
        TriggerHud::class.java.getDeclaredField("packet").apply { isAccessible = true }
    }
    private var hotShot = false
    private var changedSide = false
    private fun hud() = packetField.get(TriggerHud) as? TriggerHudPacket
    private fun shot(mc: Minecraft, name: String) {
        Screenshot.takeScreenshot(mc.mainRenderTarget).use { it.writeToFile(Path.of("trigger-$name.png")) }
        println("SUITE screenshot trigger-$name")
    }

    fun register() {
        NeoForge.EVENT_BUS.addListener<GameEndedEvent> { event -> end = event.game.result }
        NeoForge.EVENT_BUS.addListener<RenderFrameEvent.Post> {
            val mc = Minecraft.getInstance()
            if (mc.overlay != null || mc.player?.isAlive != true) return@addListener
            val state = hud() ?: return@addListener
            check(state.rows.map { it.side } == listOf("blue", "red", "green") && state.limit == 15)
            if (mc.screen == null && phase == Phase.PREPARE && elapsed > 90 && !prepShot) {
                check(state.tick == 0 && state.rows.all { it.score == 0 && it.players == 0 })
                check(state.zone == TriggerZone.OUTSIDE && state.own == "blue")
                shot(mc, "prepare")
                prepShot = true
            }
            if (mc.screen == null && phase == Phase.BATTLE && state.tick in 180..310 && !hudShot) {
                val blue = state.rows[0]
                check(blue.players == 1 && blue.score == 2 && state.rows[1].players == 1) { state }
                check(state.zone == TriggerZone.TRIGGER && state.own == "blue")
                shot(mc, "hud")
                hudShot = true
                println("SUITE PASS trigger-hud $state")
            }
            if (mc.screen == null && phase == Phase.BATTLE && state.tick in 450..590 && !hotShot) {
                check(state.zone == TriggerZone.HOT && state.own == "blue" && state.rows[0].players == 0) { state }
                shot(mc, "hot")
                hotShot = true
            }
            if (phase == Phase.WIN && state.tick >= 875 && !changedSide && state.rows.last().players >= 2) {
                check(state.zone == TriggerZone.TRIGGER && state.own == "green") { state }
                changedSide = true
                println("SUITE PASS trigger-personal-zone")
            }
            if (mc.screen is CommonMapScreen && !mapShot && map.mapTexture != null) {
                val zone = map.zone() ?: return@addListener
                check(zone.areaSize == 200.0 && zone.triggerSize == 40.0)
                if (mapFrames++ == 0) {
                    firstX = zone.triggerX
                    firstZ = zone.triggerZ
                }
                if (phase == Phase.BATTLE && mapFrames > 12 && !itemMapSeen) {
                    check(zone.triggerX == zone.areaX && zone.triggerZ == zone.areaZ)
                    itemMapSeen = true
                    println("SUITE PASS trigger-item-map during initial pause, hotkey disabled")
                }
                if (phase == Phase.WIN && hotkeyPressed && state.tick >= 1200 &&
                    abs(zone.triggerX - firstX) + abs(zone.triggerZ - firstZ) > 0.0001) {
                    shot(mc, "map")
                    mapShot = true
                    println("SUITE PASS trigger-map $zone")
                }
            }
        }
    }

    fun client(mc: Minecraft) {
        val player = mc.player ?: return
        if (!started && mc.overlay == null && mc.screen == null && ++ready > 30) {
            mc.options.hideGui = false
            mc.toasts.clear()
            started = true
        }
        if (phase == Phase.PREPARE || phase == Phase.BATTLE) {
            if (elapsed < 80) mc.gui.chat.clearMessages(false)
            mc.toasts.clear()
        }
        if (itemMapSeen && phase == Phase.BATTLE && mc.screen is CommonMapScreen) mc.screen!!.onClose()
        if (phase == Phase.WIN && changedSide && !hotkeyPressed && mc.screen == null) {
            check(player.mainHandItem.item !is CommonMapItem && player.offhandItem.item !is CommonMapItem)
            KeyMapping.click(CommonMapClient.key.key)
            hotkeyPressed = true
        }
        if (phase == Phase.WIN && revoked && !closedByServer && mc.screen == null) {
            closedByServer = true
            println("SUITE PASS trigger-map-revoked")
        }
        if (mc.screen is DeathScreen && !respawnRequested) {
            respawnRequested = true
            player.respawn()
        }
        if (phase == Phase.DONE && ++closedTicks > 45) {
            check(hud() == null && prepShot && hudShot && hotShot && changedSide && respawned)
            check(itemMapSeen && hotkeyPressed && mapShot && closedByServer) {
                "map item=$itemMapSeen hotkey=$hotkeyPressed motion=$mapShot closed=$closedByServer"
            }
            println("SUITE PASS trigger-cleanup")
            println("SUITE DONE trigger")
            mc.stop()
        }
    }

    // Keep fake participants off the network broadcast list. The runtime looks up by UUID.
    @Suppress("UNCHECKED_CAST")
    private fun index(p: ServerPlayer) = PlayerList::class.java.getDeclaredField("playersByUUID").run {
        isAccessible = true
        get(p.server.playerList) as MutableMap<UUID, ServerPlayer>
    }

    fun server(p: ServerPlayer) {
        if (!started || phase == Phase.DONE) return
        check(++age < 2450) { "trigger timeout $phase $elapsed" }
        val server = p.server
        val level = p.serverLevel()
        val runtime = MatchRuntimeAccess.currentOrNull() as MatchController
        fun command(text: String) = server.commands.performPrefixedCommand(p.createCommandSourceStack().withPermission(4), text)
        fun balance(who: ServerPlayer = p) = PlayerBalanceManager.get(level).getBalance(who.uuid)
        fun tp(x: Double = 0.5, z: Double = 0.5) = p.connection.teleport(x, -60.0, z, 0f, 4f)
        fun side() = SvoTeamResolver.resolve(p).teamId
        when (phase) {
            Phase.BOOT -> {
                server.setDifficulty(Difficulty.PEACEFUL, true)
                server.gameRules.getRule(GameRules.RULE_DO_IMMEDIATE_RESPAWN).set(true, server)
                tp()
                MapProbe.testTerrain(p)
                command("svomap render tactical -150 -126 150 126 4")
                phase = Phase.TERRAIN
            }
            Phase.TERRAIN -> if (CommonMapServerState.metadata(server).imageHash.isNotBlank()) {
                tp()
                command("svotrigger demo 3")
                check(side() == "blue" && !TriggerMode.inBattle())
                val game = checkNotNull(runtime.getOngoingGameOrNull())
                fun add(name: String, team: String): FakePlayer {
                    val other = FakePlayer(level, GameProfile(UUID.randomUUID(), name))
                    val id = PlayerId(other.uuid)
                    val req = AddPlayerRequest(id, name, SvoTeam.Spectators, team, game.gameId.toString())
                    runtime.onAddPlayer(req.copy(matchId = UUID.randomUUID().toString()))
                    check(id !in runtime.getOngoingGameOrNull()!!.players)
                    runtime.onAddPlayer(req)
                    check(id in runtime.getOngoingGameOrNull()!!.players)
                    check(SvoTeamResolver.resolve(other).teamId == team)
                    other.setPos(150.0, -60.0, 0.0)
                    index(p)[other.uuid] = other
                    return other
                }
                ally = add("Ally", "blue")
                enemy = add("Opponent", "red")
                green = add("Charlie", "green")
                println("SUITE PASS trigger-roster")
                MatchTest.frag(p, ally, true)
                check(balance() == 0 && balance(ally) == 0)
                TriggerEquipmentTest.equip(p)
                phase = Phase.PREPARE
            }
            Phase.PREPARE -> {
                val zone = checkNotNull((runtime.state as GameServerState.InGame).mapZone)
                check(zone.areaX == zone.triggerX && zone.areaZ == zone.triggerZ)
                check(!TriggerMode.inBattle())
                if (elapsed >= 20) check(balance() == 1000)
                if (++elapsed == 10) TriggerEquipmentTest.run(p, runtime.getOngoingGameOrNull()!!.mapInfo)
                if (elapsed >= 128 && prepShot) {
                    println("SUITE PASS trigger-prepare")
                    command("svotrigger skipprep")
                    check(TriggerMode.inBattle())
                    MatchTest.frag(p, ally, true)
                    check(balance() == -19000 && balance(ally) == 20000)
                    MatchTest.frag(p, enemy, false)
                    check(balance() == 11000)
                    elapsed = 0
                    phase = Phase.BATTLE
                }
            }
            Phase.BATTLE -> {
                val t = ++elapsed
                val zone = checkNotNull((runtime.state as GameServerState.InGame).mapZone)
                // First point is contested equally. Then blue leads, then red ties.
                if (t <= 56 || t in 150..414 || t in 615..816) enemy.setPos(zone.triggerX, -60.0, zone.triggerZ)
                else enemy.setPos(130.0, -60.0, 0.5)
                if (t == 326) {
                    server.gameRules.getRule(CommonMapGameRules.MAP_HOTKEY).set(false, server)
                    val stack = ItemStack(CommonMapContent.MAP.get())
                    p.setItemInHand(InteractionHand.MAIN_HAND, stack)
                    check(stack.use(level, p, InteractionHand.MAIN_HAND).result.consumesAction())
                }
                if (t == 415) {
                    check(itemMapSeen) { "item unavailable while hotkey disabled" }
                    server.gameRules.getRule(CommonMapGameRules.MAP_HOTKEY).set(true, server)
                    check(balance() == 13000) { "first interval ${balance()}" }
                    tp(if (zone.triggerX > 0.0) -83.0 else 83.0)
                }
                if (t == 612) tp(zone.triggerX, zone.triggerZ)
                if (t == 820) {
                    check(balance() == 13200) { "mixed interval ${balance()}" }
                    println("SUITE PASS trigger-money")
                    val pos = p.position()
                    p.health = 14f
                    command("svotrigger switch SvoPackDemo green")
                    check(side() == "green" && p.isAlive && p.health == 14f && p.position() == pos)
                    println("SUITE PASS trigger-switch")
                    p.kill()
                    phase = Phase.RESPAWN
                }
            }
            Phase.RESPAWN -> if (p.isAlive && side() == "green" && abs(p.x - 0.5) < 1.0 && abs(p.z - 0.5) < 1.0) {
                println("SUITE PASS trigger-respawn")
                respawned = true
                phase = Phase.WIN
            }
            Phase.WIN -> {
                if (mapShot && !revoked) {
                    val mapId = CommonMapServerState.metadata(server).mapId
                    check(CommonMapServerState.canUseMap(p, mapId))
                    server.gameRules.getRule(CommonMapGameRules.MAP_HOTKEY).set(false, server)
                    check(!CommonMapServerState.canUseMap(p, mapId))
                    revoked = true
                }
                val result = end
                if (result != null) {
                    check(result.reason == "limit" && result.scores["green"] == 15 && result.winnerId == "green") { result }
                    check(result.scores["blue"] == 2 && result.scores["red"] == 0) { result }
                    check(!TriggerMode.inBattle())
                    for (player in listOf(ally, enemy, green)) index(p).remove(player.uuid)
                    println("SUITE PASS trigger-result $result")
                    phase = Phase.DONE
                } else {
                    val zone = checkNotNull((runtime.state as GameServerState.InGame).mapZone)
                    if (abs(p.x - zone.triggerX) > 8 || abs(p.z - zone.triggerZ) > 8) tp(zone.triggerX, zone.triggerZ)
                    green.setPos(zone.triggerX, -60.0, zone.triggerZ)
                }
            }
            else -> Unit
        }
    }
}
