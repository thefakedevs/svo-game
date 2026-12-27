package dev.svocraft.test

import com.atsuishio.superbwarfare.init.ModItems
import com.tacz.guns.api.item.builder.GunItemBuilder
import com.tacz.guns.api.item.gun.FireMode
import net.minecraft.Util
import net.minecraft.client.Minecraft
import net.minecraft.client.Screenshot
import net.minecraft.client.gui.screens.TitleScreen
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.players.ServerOpListEntry
import net.minecraft.world.InteractionHand
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.GameType
import net.neoforged.bus.api.EventPriority
import net.neoforged.neoforge.client.event.ClientTickEvent
import net.neoforged.neoforge.client.event.RenderFrameEvent
import net.neoforged.neoforge.client.event.ScreenEvent
import net.neoforged.neoforge.common.NeoForge
import ru.lavafrai.svogame.gameMod.common.client.map.CommonMapClientState as map
import ru.lavafrai.svogame.gameMod.common.client.map.CommonMapScreen
import ru.lavafrai.svogame.gameMod.common.map.CommonMapMarkerType as Kind
import ru.lavafrai.svogame.gameMod.common.map.CommonMapServerState
import ru.lavafrai.svogame.gameMod.common.map.CommonMapStorage
import ru.lavafrai.svogame.gameMod.common.map.network.MapMarkerDto
import ru.lavafrai.svogame.gameMod.common.map.network.MapMarkersS2CPacket
import ru.lavafrai.svogame.gameMod.shared.api.MapZone
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CompletableFuture
import kotlin.math.min
import kotlin.math.pow

/** Opt-in render test. Needs a disposable save named Tablet and the city/map.{png,json} fixture. */
class MapTabletAcceptance {
    private val mc get() = Minecraft.getInstance()
    private val screen get() = mc.screen as? CommonMapScreen
    private var started = false
    private var phase = 0
    private var ticks = 0
    private var since = 0L
    private var task: CompletableFuture<*>? = null
    private var frame = 0
    private var recording = false
    private val sbw = java.lang.Boolean.getBoolean("svo.suite.tabletSBW")

    // Only the isolated probe steps the viewmodel clock. Never change Minecraft's global clock.
    private val tablet = Class.forName("ru.lavafrai.svogame.gameMod.common.client.map.MapTablet")
    private val motion = tablet.getDeclaredField("motion").apply { isAccessible = true }.get(null)
    private val time = motion.javaClass.getDeclaredField("start").apply { isAccessible = true }
    private val origin = motion.javaClass.getDeclaredField("from").apply { isAccessible = true }

    init {
        check(java.lang.Boolean.getBoolean("svo.suite.test") && java.lang.Boolean.getBoolean("svo.suite.mapTablet"))
        NeoForge.EVENT_BUS.addListener<ScreenEvent.Opening>(EventPriority.LOWEST) { e ->
            if (!started && mc.isDemo && e.newScreen?.javaClass?.name == "ru.lavafrai.svocraft.entry.EntryScreen")
                e.newScreen = TitleScreen()
        }
        NeoForge.EVENT_BUS.addListener<ClientTickEvent.Post> { tick() }
        // Render a real hover tooltip on the spare proof frame without moving the desktop pointer.
        NeoForge.EVENT_BUS.addListener<ScreenEvent.Render.Pre> { e ->
            if (recording && frame == 42 && e.screen is CommonMapScreen) {
                val s = checkNotNull(screen)
                val view = s.javaClass.getDeclaredField("view").apply { isAccessible = true }.get(s)
                fun pixel(axis: String, coordinate: Double) =
                    (view.javaClass.getMethod(axis, Double::class.javaPrimitiveType).invoke(view, coordinate) as Double).toInt()
                s.render(e.guiGraphics, pixel("x", 45.0), pixel("y", -276.0), 0f)
                e.isCanceled = true
            }
        }
        NeoForge.EVENT_BUS.addListener<RenderFrameEvent.Pre> { beforeFrame() }
        NeoForge.EVENT_BUS.addListener<RenderFrameEvent.Post> { if (recording) afterFrame() }
    }

    private fun advance() {
        since = Util.getMillis()
        println("TABLET phase=" + ++phase)
    }

    private fun server(run: (ServerPlayer) -> Unit) {
        val server = checkNotNull(mc.singleplayerServer)
        task = server.submit { run(checkNotNull(server.playerList.getPlayerByName("SvoPackDemo"))) }
        advance()
    }

    private fun tick() {
        if (!mc.isDemo) return
        if (!started && mc.screen is TitleScreen && mc.overlay == null) {
            started = true
            Files.createDirectories(Path.of("frames"))
            mc.createWorldOpenFlows().openWorld("Tablet") { error("Could not load disposable Tablet world") }
            return
        }
        if (!started || mc.player == null || !mc.hasSingleplayerServer()) return
        if (!mc.isWindowActive) mc.setWindowActive(true)
        if (mc.screen?.javaClass?.simpleName == "DemoIntroScreen") mc.setScreen(null)
        mc.toasts.clear()
        mc.gui.chat.clearMessages(false)
        check(++ticks < 1800) { "TABLET timeout phase=$phase" }
        if (ticks % 100 == 0) println("TABLET waiting phase=$phase screen=" + mc.screen?.javaClass?.simpleName)
        if (task?.isDone == false) return
        task?.join()
        val dt = Util.getMillis() - since
        when (phase) {
            0 -> if (mc.screen == null && mc.overlay == null && ticks > 100) server { p ->
                val dir = CommonMapStorage.directory(p.server)
                Files.createDirectories(dir)
                for (file in listOf("map.png", "map.json")) Files.copy(Path.of("city", file), dir.resolve(file))
                CommonMapStorage.clear()
                val world = p.server.overworld()
                p.setGameMode(GameType.CREATIVE)
                p.server.playerList.ops.add(ServerOpListEntry(p.gameProfile, 2, false))
                world.dayTime = 9700L
                world.setWeatherParameters(12000, 0, false, false)
                val gun = if (sbw) ItemStack(ModItems.M_4.get()) else
                    GunItemBuilder.create().setId(ResourceLocation.parse("tacz:ak47")).setCount(1)
                        .setFireMode(FireMode.AUTO).setAmmoCount(29).setAmmoInBarrel(true).build(p.registryAccess())
                p.setItemInHand(InteractionHand.MAIN_HAND, gun)
                check(p.teleportTo(world, 30.5, 4.0, -204.5, emptySet(), 9f, -6f))
            }
            1 -> if (mc.screen == null && dt > 2300) server { check(CommonMapServerState.open(it, false)) }
            2 -> if (screen?.isMapInteractive == true && map.mapTexture != null && dt > 700) {
                val s = screen!!
                val x = s.width / 2.0
                val y = (s.height + 3) / 2.0
                val scale = min((s.width - 18) / 928.0, (s.height - 63) / 976.0) * 1.2.pow(8)
                repeat(2) { check(s.mouseScrolled(x, y, 0.0, 4.0)) }
                val dx = -145 * scale
                check(s.mouseClicked(x, y, 0))
                check(s.mouseDragged(x + dx, y, 0, dx, 0.0))
                check(s.mouseReleased(x + dx, y, 0))
                advance()
            }
            3 -> if (dt > 350) {
                screen!!.onClose()
                check(mc.screen == null)
                println("TABLET PASS normal open, navigate, close immediately releases screen")
                advance()
            }
            4 -> if (dt > 1100) {
                check(mc.screen == null)
                snapshot("before")
                println("TABLET skin=" + mc.player!!.skin.model() + " hand=" + mc.player!!.mainHandItem)
                server { check(CommonMapServerState.open(it, false)) }
            }
            6 -> if (dt > 600) {
                check(mc.screen == null)
                snapshot("after")
                println("TABLET DONE")
                mc.stop()
                advance()
            }
        }
    }

    private fun beforeFrame() {
        if (phase != 5 || frame == 0 && screen == null) return
        check(mc.isDemo && mc.hasSingleplayerServer())
        if (!mc.isWindowActive) mc.setWindowActive(true)
        if (frame == 43) {
            screen!!.onClose()
            check(mc.screen == null)
        }
        if (frame < 43) {
            val p = checkNotNull(mc.player)
            val units = listOf(
                MapMarkerDto(Kind.TEAMMATE, UUID(1,1), "Север", 45.0, 4.0, -276.0, true),
                MapMarkerDto(Kind.TEAMMATE, UUID(1,2), "Ветер", 108.0, 4.0, -180.0, true),
                MapMarkerDto(Kind.TEAMMATE, UUID(1,3), "Барс", 157.0, 4.0, -152.0, true),
                MapMarkerDto(Kind.VEHICLE, UUID(1,4), "БМП-2", -38.0, 4.0, -262.0, true),
                MapMarkerDto(Kind.VEHICLE, UUID(1,5), "БТР", 264.0, 4.0, -225.0, true),
                MapMarkerDto(Kind.PLAYER_MARKER, p.uuid, "SvoPackDemo", 204.0, 4.0, -300.0, true, p.uuid),
            )
            map.applyMarkers(MapMarkersS2CPacket(units, zone = MapZone(100.0, -208.0, 182.0, 136.0, -251.0, 34.0)))
        }
        val travel = if (frame < 43) frame / 35f else 1f - (frame - 43) / 25f
        time.setLong(motion, Long.MAX_VALUE)
        origin.setFloat(motion, travel.coerceIn(0f, 1f))
        recording = true
    }

    private fun snapshot(name: String) {
        Screenshot.takeScreenshot(mc.mainRenderTarget).use { it.writeToFile(Path.of("$name.png")) }
    }

    private fun afterFrame() {
        recording = false
        if (frame < 43) check(screen!!.isMapInteractive == (frame >= 35))
        if (frame in 0..7 || frame in 61..69) {
            val cam = mc.gameRenderer.mainCamera
            println("TABLET camera $frame player=" + mc.player!!.xRot + "/" + mc.player!!.yRot +
                " view=" + cam.xRot + "/" + cam.yRot)
        }
        if (frame == 20) {
            val s = screen!!
            check(s.mouseClicked(s.width / 2.0, s.height / 2.0, 0))
            check(!s.mouseReleased(s.width / 2.0, s.height / 2.0, 0))
            check(s.mouseScrolled(s.width / 2.0, s.height / 2.0, 0.0, 2.0))
        }
        snapshot("frames/" + frame.toString().padStart(3, '0'))
        if (frame == 36) {
            val s = screen!!
            for (edge in listOf(2.0, s.width - 2.0)) {
                check(!s.mouseClicked(edge, s.height / 2.0, 0))
                check(!s.mouseClicked(edge, s.height / 2.0, 1))
            }
            println("TABLET PASS moving glass and side rails do not accept map clicks")
            snapshot("open")
        }
        if (frame == 40) screen!!.mouseClicked(if (screen!!.width >= 420) 158.0 else 76.0, 12.0, 0)
        if (frame == 41) {
            snapshot("layers")
            screen!!.mouseClicked(if (screen!!.width >= 420) 158.0 else 76.0, 12.0, 0)
        }
        if (frame == 42) snapshot("distance")
        if (++frame > 69) advance()
    }
}
