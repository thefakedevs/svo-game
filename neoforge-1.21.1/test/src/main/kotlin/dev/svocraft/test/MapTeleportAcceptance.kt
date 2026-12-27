package dev.svocraft.test

import net.minecraft.Util
import net.minecraft.client.Minecraft
import net.minecraft.client.Screenshot
import net.minecraft.client.gui.screens.TitleScreen
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.Registries
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.players.ServerOpListEntry
import net.minecraft.world.level.GameType
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.levelgen.WorldOptions
import net.minecraft.world.level.levelgen.presets.WorldPresets
import net.neoforged.bus.api.EventPriority
import net.neoforged.neoforge.client.event.ClientTickEvent
import net.neoforged.neoforge.client.event.ScreenEvent
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.network.PacketDistributor
import ru.lavafrai.svogame.gameMod.common.client.map.CommonMapClientState as map
import ru.lavafrai.svogame.gameMod.common.client.map.CommonMapScreen
import ru.lavafrai.svogame.gameMod.common.map.CommonMapGameRules
import ru.lavafrai.svogame.gameMod.common.map.CommonMapServerState
import ru.lavafrai.svogame.gameMod.common.map.CommonMapStorage
import ru.lavafrai.svogame.gameMod.common.map.network.MapTeleportReply
import ru.lavafrai.svogame.gameMod.common.map.network.MapTeleportRequest
import ru.lavafrai.svogame.gameMod.common.map.network.MapTeleportStatus
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import kotlin.math.min
import kotlin.math.pow

/** Opt-in disposable demo client. Use the same city PNG/JSON fixture as MapShortcutAcceptance. */
class MapTeleportAcceptance {
    private val mc get() = Minecraft.getInstance()
    private val screen get() = mc.screen as? CommonMapScreen
    private var started = false
    private var phase = 0
    private var ticks = 0
    private var since = 0L
    private var session = 0L
    private var first = 0L
    private var last: MapTeleportStatus? = null
    private var task: CompletableFuture<*>? = null
    private var shot: String? = null
    private val pinned get() = map.markers.values.any(map::isOwnMarker)

    init {
        check(java.lang.Boolean.getBoolean("svo.suite.test") && java.lang.Boolean.getBoolean("svo.suite.mapTeleport"))
        NeoForge.EVENT_BUS.addListener<ScreenEvent.Opening>(EventPriority.LOWEST) { e ->
            if (!started && mc.isDemo && e.newScreen?.javaClass?.name == "ru.lavafrai.svocraft.entry.EntryScreen")
                e.newScreen = TitleScreen()
        }
        NeoForge.EVENT_BUS.addListener<ClientTickEvent.Post> { tick() }
        NeoForge.EVENT_BUS.addListener<ScreenEvent.Render.Post> { e ->
            val name = shot
            if (name != null && e.screen is CommonMapScreen) {
                e.guiGraphics.flush()
                Screenshot.takeScreenshot(mc.mainRenderTarget).use { it.writeToFile(Path.of(name + ".png")) }
                shot = null
            }
        }
    }

    private fun advance() {
        since = Util.getMillis()
        println("MAP_OP phase=" + ++phase)
    }

    private fun server(run: (ServerPlayer) -> Unit) {
        val server = checkNotNull(mc.singleplayerServer)
        task = server.submit { run(checkNotNull(server.playerList.getPlayerByName("SvoPackDemo"))) }
        advance()
    }

    private fun click(x: Double, y: Double, button: Int = 0) {
        check(screen!!.mouseClicked(x, y, button))
        check(screen!!.mouseReleased(x, y, button) || button != 0)
    }

    private fun tick() {
        if (!mc.isDemo) return
        if (!started && mc.screen is TitleScreen && mc.overlay == null) {
            started = true
            val listener = MapTeleportReply.onClient
            MapTeleportReply.onClient = {
                println("MAP_OP reply=" + it.status + " session=" + it.session)
                if (it.status == MapTeleportStatus.ENABLE) session = it.session
                if (it.status == MapTeleportStatus.REVOKE && session == it.session) session = 0L
                // Closing an arrived screen also revokes its session in the following server tick.
                if (it.status != MapTeleportStatus.REVOKE) last = it.status
                listener(it)
                if (it.status == MapTeleportStatus.UNSAFE) shot = "unsafe"
            }
            mc.createWorldOpenFlows().createFreshLevel("MapTeleport-" + System.currentTimeMillis(),
                MinecraftServer.DEMO_SETTINGS, WorldOptions(42L, false, false), { reg ->
                    reg.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions()
                }, checkNotNull(mc.screen))
            return
        }
        if (!started || mc.player == null || !mc.hasSingleplayerServer()) return
        // These are synthetic inputs in an isolated demo. No OS focus change is needed.
        if (!mc.isWindowActive) mc.setWindowActive(true)
        if (mc.screen?.javaClass?.simpleName == "DemoIntroScreen") mc.setScreen(null)
        mc.toasts.clear()
        mc.gui.chat.clearMessages(false)
        check(++ticks < 1800) { "MAP_OP timeout phase=$phase session=$session pinned=$pinned screen=$screen" }
        if (ticks % 80 == 0) println("MAP_OP wait phase=$phase screen=${mc.screen?.javaClass?.simpleName} " +
            "texture=${map.mapTexture} session=$session pin=$pinned focus=${mc.isWindowActive} last=$last")
        if (task?.isDone == false || shot != null || screen?.isMapInteractive == false) return
        task?.join()
        val dt = Util.getMillis() - since
        val x = mc.window.guiScaledWidth * 0.5
        val y = (mc.window.guiScaledHeight + 3) * 0.5
        val scale = min((2 * x - 18) / 928, (2 * y - 66) / 976)
        when (phase) {
            0 -> if (mc.screen == null && mc.overlay == null && ticks > 110) server { p ->
                val dir = CommonMapStorage.directory(p.server)
                Files.createDirectories(dir)
                for (file in listOf("map.png", "map.json")) Files.copy(Path.of("city", file), dir.resolve(file))
                CommonMapStorage.clear()
                check(CommonMapServerState.metadata(p.server).bounds.minZ == -720)
                p.setGameMode(GameType.CREATIVE)
                p.server.playerList.ops.remove(p.gameProfile)
                p.connection.teleport(0.5, -60.0, 0.5, 37f, 0f)
                check(CommonMapServerState.open(p, false))
            }
            1 -> if (mc.screen == null && dt > 2000) {
                // The demo welcome screen can replace a map during first-world initialization.
                val server = checkNotNull(mc.singleplayerServer)
                task = server.submit { check(CommonMapServerState.open(server.playerList.players.single(), false)) }
                since = Util.getMillis()
            } else if (screen != null && map.mapTexture != null && dt > 500) {
                check(session == 0L)
                shot = "player"
                repeat(2) { click(x, y) }
                PacketDistributor.sendToServer(MapTeleportRequest(1, -48, -232))
                advance()
            }
            2 -> if (dt > 550) server { p ->
                check(p.x == 0.5 && p.z == 0.5)
                println("MAP_OP PASS creative non-op double click and forged request")
                p.server.playerList.ops.add(ServerOpListEntry(p.gameProfile, 1, false))
            }
            3 -> if (dt > 550) {
                check(session == 0L)
                println("MAP_OP PASS op level 1 has no teleport")
                server { p -> p.server.playerList.ops.add(ServerOpListEntry(p.gameProfile, 2, false)) }
            }
            4 -> if (session != 0L && dt > 300) {
                first = session
                check(map.allowMarkers)
                click(x + 24, y + 18, 1)
                advance()
            }
            5 -> if (pinned && dt > 220) {
                shot = "operator"
                val s = screen!!
                click(x, y)
                s.mouseScrolled(x, y, 0.0, 4.0)
                s.mouseClicked(x, y, 0)
                s.mouseDragged(x, y + 14, 0, 0.0, 14.0)
                s.mouseReleased(x, y + 14, 0)
                advance()
            }
            6 -> if (dt > 450) {
                check(pinned && screen != null)
                println("MAP_OP PASS drag and scroll do not consume pin")
                repeat(2) { click(x - 0.5 * scale * 1.2.pow(4), y + 14 - 0.5 * scale * 1.2.pow(4)) }
                advance()
            }
            7 -> if (screen == null && last == MapTeleportStatus.ARRIVED && dt > 600) server { p ->
                check(p.x == -48.5 && p.z == -232.5 && p.y == -60.0) { "landing=" + p.position() }
                println("MAP_OP PASS zoomed and panned negative coordinates, asynchronous arrival, screen closed")
                check(CommonMapServerState.open(p, false))
            }
            8 -> if (session != 0L && session != first && pinned && screen != null) {
                println("MAP_OP PASS marker survives successful teleport")
                PacketDistributor.sendToServer(MapTeleportRequest(first, 200, -210))
                advance()
            }
            9 -> if (last == MapTeleportStatus.UNAVAILABLE && dt > 350) {
                check(pinned)
                click(x, y)
                advance()
            }
            10 -> if (!pinned && dt > 500) server { p ->
                check(p.x == -48.5 && p.z == -232.5)
                println("MAP_OP PASS stale session rejected, single click still removes pin")
                val level = p.serverLevel()
                // Inset the water into the flat ground so its current cannot push the demo player.
                level.setBlockAndUpdate(BlockPos(-25, -61, -255), Blocks.WATER.defaultBlockState())
                level.worldBorder.setSize(600.0)
            }
            11 -> {
                last = null
                for ((u, v) in listOf(416 to -200, -513 to -200, 0 to -721, 0 to 256, 0 to -480)) {
                    PacketDistributor.sendToServer(MapTeleportRequest(session, u, v))
                }
                advance()
            }
            12 -> if (last == MapTeleportStatus.UNAVAILABLE && dt > 500) {
                check(screen != null)
                PacketDistributor.sendToServer(MapTeleportRequest(session, -25, -255))
                advance()
            }
            13 -> if (last == MapTeleportStatus.UNSAFE && dt > 200) {
                server { p ->
                    check(p.x == -48.5 && p.z == -232.5)
                    println("MAP_OP PASS map limits, world border, water refused with map still open")
                    p.serverLevel().worldBorder.setSize(59999968.0)
                    p.server.playerList.ops.remove(p.gameProfile)
                p.setGameMode(GameType.SPECTATOR)
                }
            }
            14 -> if (session == 0L && dt > 450) {
                PacketDistributor.sendToServer(MapTeleportRequest(first, 0, 0))
                repeat(2) { click(x, y) }
                advance()
            }
            15 -> if (dt > 500) server { p ->
                check(p.x == -48.5 && p.z == -232.5) { "deop position=" + p.position() }
                check(p.isSpectator)
                println("MAP_OP PASS deop with screen open, spectator cannot teleport")
                p.setGameMode(GameType.CREATIVE)
                p.server.playerList.ops.add(ServerOpListEntry(p.gameProfile, 4, false))
                p.server.overworld().gameRules.getRule(CommonMapGameRules.ALLOW_MARKERS).set(false, p.server)
                // A free spectator without a match roster loses its map subscription on the server.
                check(CommonMapServerState.open(p, false))
            }
            16 -> if (session != 0L && !map.allowMarkers && dt > 350) {
                PacketDistributor.sendToServer(MapTeleportRequest(session, 380, -700))
                screen!!.onClose()
                advance()
            }
            17 -> if (dt > 800) server { p ->
                check(p.x == -48.5 && p.z == -232.5) { "cancel position=" + p.position() }
                println("MAP_OP PASS close cancels target chunk request")
                check(CommonMapServerState.open(p, false))
            }
            18 -> if (session != 0L && screen != null && map.mapTexture != null && dt > 450) {
                check(!map.allowMarkers)
                repeat(2) { click(x + 36 * scale * 1.2.pow(4), y + 14 - 50 * scale * 1.2.pow(4)) }
                advance()
            }
            19 -> if (screen == null && last == MapTeleportStatus.ARRIVED && dt > 550) server { p ->
                check(p.x in -13.0..-11.0 && p.z in -283.0..-281.0)
                println("MAP_OP PASS operator with pin layer disabled")
            }
            20 -> if (dt > java.lang.Long.getLong("svo.suite.mapExitDelay", 0L)) {
                println("MAP_OP DONE")
                mc.stop()
            }
        }
    }
}
