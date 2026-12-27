package dev.svocraft.test

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity
import com.atsuishio.superbwarfare.event.ClientEventHandler as Sbw
import com.atsuishio.superbwarfare.init.ModItems
import dev.krutlexik.skyfront.compat.sbw.SbwMonitor
import dev.krutlexik.skyfront.drone.MonitorControlEvents
import dev.krutlexik.skyfront.drone.client.DroneControl
import dev.krutlexik.skyfront.drone.entity.DroneEntity
import net.minecraft.Util
import net.minecraft.client.CameraType
import net.minecraft.client.Minecraft
import net.minecraft.client.Screenshot
import net.minecraft.client.gui.screens.TitleScreen
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.players.ServerOpListEntry
import net.minecraft.world.InteractionHand.MAIN_HAND
import net.minecraft.world.entity.Entity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.levelgen.WorldOptions
import net.minecraft.world.level.levelgen.presets.WorldPresets
import net.neoforged.bus.api.EventPriority
import net.neoforged.neoforge.client.event.ClientTickEvent
import net.neoforged.neoforge.client.event.RenderFrameEvent
import net.neoforged.neoforge.client.event.ScreenEvent
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent
import net.neoforged.neoforge.network.PacketDistributor
import org.lwjgl.glfw.GLFW
import ru.lavafrai.svogame.gameMod.common.client.SvoHudVisibility
import ru.lavafrai.svogame.gameMod.common.client.map.CommonMapClient
import ru.lavafrai.svogame.gameMod.common.client.map.CommonMapClientState as map
import ru.lavafrai.svogame.gameMod.common.client.map.CommonMapScreen
import ru.lavafrai.svogame.gameMod.common.map.CommonMapMarkerType as Kind
import ru.lavafrai.svogame.gameMod.common.map.CommonMapStorage
import ru.lavafrai.svogame.gameMod.common.map.network.MapTeleportReply
import ru.lavafrai.svogame.gameMod.common.map.network.MapTeleportRequest
import ru.lavafrai.svogame.gameMod.common.map.network.MapTeleportStatus
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture

/** Opt-in disposable demo only. Real vehicles, network packets, camera states and map subscriptions. */
class MapVehicleAcceptance {
    private enum class Scene(val mount: String? = null, val flat: Boolean = false) {
        DRIVER("superbwarfare:truck"), PASSENGER("superbwarfare:truck"),
        TANK("superbwarfare:t_90a"), ABRAMS("mcsp:m1a2"), HELI("superbwarfare:ah_6"),
        SLED("aerosani:nkl_26"), GUNNER("superbwarfare:t_90a", true),
        JAVELIN(flat = true), FPV(flat = true), THIRD_PERSON(flat = true), FOOT
    }
    private var scene = Scene.DRIVER
    private var started = false
    private var phase = 0
    private var ticks = 0
    private var since = 0L
    private var task: CompletableFuture<*>? = null
    private var entity: Entity? = null // server only
    private var session = 0L
    private var rejected = false
    private var shot: String? = null
    private var liftFrames = 0
    private val mc get() = Minecraft.getInstance()
    private val screen get() = mc.screen as? CommonMapScreen
    private val vehicles get() = map.markers.values.filter { it.type == Kind.VEHICLE }
    private fun go(n: Int) { phase = n; since = Util.getMillis() }
    private fun server(n: Int, block: (ServerPlayer) -> Unit) {
        val sv = checkNotNull(mc.singleplayerServer)
        task = sv.submit { block(sv.playerList.players.single()) }
        go(n)
    }
    private fun tap() {
        check(CommonMapClient.input(GLFW.GLFW_PRESS))
        CommonMapClient.input(GLFW.GLFW_RELEASE)
    }
    private fun doubleClick() {
        val s = checkNotNull(screen)
        repeat(2) {
            check(s.mouseClicked(s.width / 2.0, s.height / 2.0, 0))
            check(s.mouseReleased(s.width / 2.0, s.height / 2.0, 0))
        }
    }
    private fun notice(): String {
        val s = checkNotNull(screen)
        return s.javaClass.getDeclaredField("notice").apply { isAccessible = true }.get(s) as String
    }
    private fun command(p: ServerPlayer, text: String) {
        p.server.commands.performPrefixedCommand(p.createCommandSourceStack().withPermission(4), text)
    }

    private fun setup(p: ServerPlayer, mode: Scene) {
        (entity as? DroneEntity)?.releaseControl(false)
        p.stopRiding()
        entity?.discard()
        entity = null
        p.setItemInHand(MAIN_HAND, ItemStack.EMPTY)
        p.connection.teleport(24.5, -60.0, -278.5, 0f, 0f)
        fun spawn(id: String, y: Double): Entity {
            val spawned = checkNotNull(BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse(id)).create(p.serverLevel()))
            spawned.moveTo(24.5, y, -273.5, 0f, 0f)
            check(p.serverLevel().addFreshEntity(spawned))
            entity = spawned
            return spawned
        }
        if (mode.mount != null) {
            val mount = spawn(mode.mount, -59.9)
            check(p.startRiding(mount, true)) { "Could not ride ${mode.mount}" }
            if (mode == Scene.PASSENGER) {
                val truck = mount as VehicleEntity
                check(truck.changeSeat(p, 1) && truck.getSeatIndex(p) == 1)
            }
        } else if (mode == Scene.FPV) {
            val drone = spawn("skyfront:fpv_drone", -58.5) as DroneEntity
            drone.charge = 1f
            val monitor = SbwMonitor.newMonitor()
            SbwMonitor.link(monitor, drone)
            check(SbwMonitor.isLinkedTo(monitor, drone))
            p.setItemInHand(MAIN_HAND, monitor)
        } else if (mode == Scene.JAVELIN) p.setItemInHand(MAIN_HAND, ItemStack(ModItems.JAVELIN.get()))
    }

    init {
        check(java.lang.Boolean.getBoolean("svo.suite.test") && java.lang.Boolean.getBoolean("svo.suite.mapVehicle"))
        NeoForge.EVENT_BUS.addListener<ScreenEvent.Opening>(EventPriority.LOWEST) { e ->
            if (!started && mc.isDemo && e.newScreen?.javaClass?.name == "ru.lavafrai.svocraft.entry.EntryScreen")
                e.newScreen = TitleScreen()
        }
        NeoForge.EVENT_BUS.addListener<ClientTickEvent.Post> { tick() }
        NeoForge.EVENT_BUS.addListener<RenderFrameEvent.Post> {
            if (started && mc.isDemo && mc.hasSingleplayerServer()) {
                if (phase == 4 && screen?.isMapInteractive == false) {
                    liftFrames++
                    if (liftFrames == 12 && scene == Scene.DRIVER) save("driver-lift")
                }
                if (phase == 12 && screen?.isMapInteractive == false) {
                    // A change of point of view while the tablet is still rising must end the hand pass.
                    mc.options.cameraType = CameraType.THIRD_PERSON_BACK
                    go(13)
                }
                shot?.let { save(it); shot = null }
            }
        }
    }

    private fun save(name: String) {
        Screenshot.takeScreenshot(mc.mainRenderTarget).use { it.writeToFile(Path.of("$name.png")) }
    }

    private fun tick() {
        if (!mc.isDemo) return
        if (!started && mc.screen is TitleScreen && mc.overlay == null) {
            started = true
            val listener = MapTeleportReply.onClient
            MapTeleportReply.onClient = {
                if (it.status == MapTeleportStatus.ENABLE) session = it.session
                if (it.status == MapTeleportStatus.REVOKE && session == it.session) session = 0L
                if (it.status == MapTeleportStatus.UNAVAILABLE) rejected = true
                listener(it)
            }
            mc.createWorldOpenFlows().createFreshLevel("SvoVehicle-" + System.currentTimeMillis(),
                MinecraftServer.DEMO_SETTINGS, WorldOptions(42L, false, false), { reg ->
                    reg.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions()
                }, checkNotNull(mc.screen))
            return
        }
        val p = mc.player ?: return
        if (!started || !mc.hasSingleplayerServer()) return
        if (!mc.isWindowActive) mc.setWindowActive(true)
        if (mc.screen?.javaClass?.simpleName == "DemoIntroScreen") mc.setScreen(null)
        mc.toasts.clear()
        mc.gui.chat.clearMessages(false)
        val dt = Util.getMillis() - since
        check(++ticks < 2200 && (phase == 0 || dt < 9500)) {
            "VEHICLE timeout $scene:$phase screen=${mc.screen} mount=${p.vehicle} session=$session " +
                "units=${vehicles.size} zone=${map.zone()} camera=${mc.cameraEntity} drone=${DroneControl.isActive()}"
        }
        if (task?.isDone == false || shot != null) return
        task?.join()
        Sbw.zoomVehicle = scene == Scene.GUNNER && phase in 3..5
        Sbw.zoom = scene == Scene.JAVELIN && phase in 3..5
        when (phase) {
            0 -> if (mc.screen == null && mc.overlay == null && ticks >= 95) server(16) { player ->
                val dir = CommonMapStorage.directory(player.server)
                Files.createDirectories(dir)
                for (file in listOf("map.png", "map.json")) Files.copy(Path.of("city", file), dir.resolve(file))
                CommonMapStorage.clear()
                player.server.playerList.ops.remove(player.gameProfile)
                command(player, "svotrigger demo 2")
            }
            16 -> if (dt >= 450 && mc.screen == null) {
                tap()
                go(17)
            }
            17 -> if (dt >= 650 && screen?.isMapInteractive == true && map.mapTexture != null) {
                check(session == 0L)
                doubleClick()
                PacketDistributor.sendToServer(MapTeleportRequest(1L, -48, -232))
                go(18)
            }
            18 -> if (dt >= 450) {
                check(session == 0L && !rejected && notice().isEmpty())
                shot = "ordinary-player"
                println("VEHICLE PASS non-OP double-click ignored silently")
                go(20)
            }
            20 -> if (dt >= 150) {
                tap()
                server(1) { it.server.playerList.ops.add(ServerOpListEntry(it.gameProfile, 2, false)) }
            }
            1 -> if (dt >= 450 && mc.screen == null) {
                val mode = scene
                if (mode == Scene.THIRD_PERSON) {
                    check(DroneControl.isActive()) { "Opening the map dropped the FPV link" }
                    println("VEHICLE PASS FPV control retained after closing")
                }
                println("VEHICLE start $mode")
                server(2) { setup(it, mode) }
            }
            2 -> if (dt >= 550) {
                mc.options.cameraType = if (scene == Scene.THIRD_PERSON) CameraType.THIRD_PERSON_BACK else CameraType.FIRST_PERSON
                if (scene == Scene.FPV) server(3) { player ->
                    MonitorControlEvents.onUseMonitor(PlayerInteractEvent.RightClickItem(player, MAIN_HAND))
                    check((entity as DroneEntity).isControlledBy(player))
                } else go(3)
            }
            3 -> if (dt >= 380 && (scene != Scene.FPV || DroneControl.isActive())) {
                check(p.isPassenger == (scene.mount != null)) { "Seat lost in $scene" }
                check(SvoHudVisibility.instruments(mc) || !mc.options.cameraType.isFirstPerson || !scene.flat)
                if (scene in listOf(Scene.DRIVER, Scene.FPV, Scene.GUNNER)) shot = "${scene.name.lowercase()}-view"
                liftFrames = 0
                tap()
                go(4)
            }
            4 -> if (dt >= 680 && screen?.isMapInteractive == true && map.mapTexture != null && map.zone() != null) {
                check(liftFrames == 0 || !scene.flat) { "Hands in $scene: $liftFrames" }
                if (scene == Scene.DRIVER || scene == Scene.FOOT) check(liftFrames > 0) { "No lift in $scene" }
                val vehicle = p.vehicle
                check((vehicle != null) == (scene.mount != null))
                if (vehicle is VehicleEntity) {
                    check(vehicles.singleOrNull()?.id == vehicle.uuid) { "$scene duplicate/missing unit: $vehicles" }
                    check(vehicles.single().crew == listOf(p.scoreboardName)) { "$scene crew: $vehicles" }
                    check(map.markers.values.none { it.type == Kind.TEAMMATE && it.ownerUuid == p.uuid })
                }
                check(session != 0L)
                println("VEHICLE PASS $scene frames=$liftFrames units=${vehicles.size} camera=${mc.options.cameraType}")
                if (scene in listOf(Scene.DRIVER, Scene.ABRAMS, Scene.FPV, Scene.GUNNER, Scene.HELI))
                    shot = scene.name.lowercase()
                if (scene == Scene.DRIVER) {
                    val s = checkNotNull(screen)
                    check(s.mouseClicked(s.width / 2.0 + 26, s.height / 2.0, 1))
                    go(19)
                } else if (scene == Scene.PASSENGER) {
                    doubleClick()
                    go(22)
                } else if (scene == Scene.ABRAMS) {
                    server(8) { check(it.isPassenger); checkNotNull(entity).discard() }
                } else if (scene == Scene.FOOT) {
                    server(10) { command(it, "gamerule svoMapHotkey false") }
                } else go(9)
            }
            19 -> if (dt > 350 && map.markers.values.any(map::isOwnMarker)) {
                doubleClick()
                go(21)
            }
            21, 22 -> if (dt >= 400) {
                check(p.isPassenger && session != 0L && map.markers.values.any(map::isOwnMarker))
                check(notice() == net.minecraft.network.chat.Component.translatable("svocraft.map.teleport_dismount").string)
                println("VEHICLE PASS $scene double-click keeps seat and pin")
                shot = "${scene.name.lowercase()}-blocked"
                if (phase == 21) {
                    check(!rejected)
                    PacketDistributor.sendToServer(MapTeleportRequest(session, -48, -232))
                    go(5)
                } else go(9)
            }
            5 -> if (rejected && dt > 220) {
                check(p.isPassenger && screen != null)
                rejected = false
                server(6) { player ->
                    val truck = player.vehicle as VehicleEntity
                    check(truck.getSeatIndex(player) == 0)
                    check(truck.changeSeat(player, 1) && truck.getSeatIndex(player) == 1)
                }
            }
            6 -> if (dt > 550) {
                check(vehicles.single().id == p.vehicle?.uuid && screen?.isMapInteractive == true)
                mc.options.guiScale().set(3)
                mc.resizeDisplay()
                go(7)
            }
            7 -> if (dt > 320 && screen?.isMapInteractive == true) {
                check(screen?.width == mc.window.guiScaledWidth)
                check(screen!!.mouseScrolled(screen!!.width / 2.0, screen!!.height / 2.0, 0.0, 1.0))
                shot = "passenger-zoom"
                server(8) { it.stopRiding() }
            }
            8 -> if (dt > 560 && !p.isPassenger && vehicles.isEmpty()) {
                check(screen?.isMapInteractive == true)
                println("VEHICLE PASS " + if (scene == Scene.DRIVER)
                    "OP teleport denied, seat change, GUI resize, zoom, dismount"
                    else "vehicle removal with open map")
                mc.options.guiScale().set(2)
                mc.resizeDisplay()
                go(9)
            }
            9 -> if (dt > 180) {
                if (scene == Scene.PASSENGER) screen!!.keyPressed(GLFW.GLFW_KEY_ESCAPE, 0, 0) else tap()
                check(mc.screen == null)
                if (scene == Scene.FPV) shot = "fpv-return"
                scene = Scene.entries[scene.ordinal + 1]
                go(1)
            }
            10 -> if (dt > 500 && mc.screen == null && session == 0L) {
                println("VEHICLE PASS server revocation after instrument and seat changes")
                server(11) { command(it, "gamerule svoMapHotkey true") }
            }
            11 -> if (dt >= 500) {
                tap()
                go(12)
            }
            13 -> if (dt >= 180 && screen?.isMapInteractive == true) {
                check(mc.options.cameraType == CameraType.THIRD_PERSON_BACK)
                tap()
                check(mc.screen == null)
                mc.options.cameraType = CameraType.FIRST_PERSON
                go(14)
            }
            14 -> if (dt >= 380 && session == 0L) {
                println("VEHICLE PASS camera switch during opening, back to first person")
                println("VEHICLE DONE")
                mc.stop()
                go(15)
            }
        }
    }
}
