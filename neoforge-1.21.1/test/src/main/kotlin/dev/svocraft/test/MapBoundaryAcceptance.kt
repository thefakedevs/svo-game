package dev.svocraft.test

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity
import io.netty.buffer.Unpooled
import kotlinx.serialization.json.Json
import net.minecraft.Util
import net.minecraft.client.Minecraft
import net.minecraft.client.Screenshot
import net.minecraft.client.gui.screens.TitleScreen
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.players.ServerOpListEntry
import net.minecraft.world.level.levelgen.WorldOptions
import net.minecraft.world.level.levelgen.presets.WorldPresets
import net.neoforged.bus.api.EventPriority
import net.neoforged.neoforge.client.event.ClientTickEvent
import net.neoforged.neoforge.client.event.RenderFrameEvent
import net.neoforged.neoforge.client.event.ScreenEvent
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent
import net.neoforged.neoforge.event.tick.ServerTickEvent
import org.lwjgl.glfw.GLFW
import ru.lavafrai.svogame.gameMod.bootstrap.controllers.MatchController
import ru.lavafrai.svogame.gameMod.ctf.content.CtfContent
import ru.lavafrai.svogame.gameMod.ctf.usecases.BoundsPenaltySource
import ru.lavafrai.svogame.gameMod.common.client.map.CommonMapClient
import ru.lavafrai.svogame.gameMod.common.client.map.CommonMapClientState as map
import ru.lavafrai.svogame.gameMod.common.client.map.CommonMapScreen
import ru.lavafrai.svogame.gameMod.common.map.CommonMapMarkerType
import ru.lavafrai.svogame.gameMod.common.map.CommonMapStorage
import ru.lavafrai.svogame.gameMod.common.map.network.MapFaction
import ru.lavafrai.svogame.gameMod.common.map.network.MapLimitsPacket
import ru.lavafrai.svogame.gameMod.shared.runtime.MatchRuntimeAccess
import ru.lavafrai.svogame.shared.models.*
import ru.lavafrai.svogame.shared.models.requests.PrepareGameRequest
import java.util.UUID
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** Disposable integrated-server test. Needs city/map.json and map.png, testMode and an enabled
 * singleplayerDevelopment server. The natural variant uses 25 s preparation, the other uses /skipprep. */
class MapBoundaryAcceptance {
    private val mc get() = Minecraft.getInstance()
    private val screen get() = mc.screen as? CommonMapScreen
    private val ready get() = screen?.isMapInteractive == true && map.mapTexture != null
    private val natural = java.lang.Boolean.getBoolean("svo.suite.natural")
    private val ctf = java.lang.Boolean.getBoolean("svo.suite.ctfPreview")
    private val attacking = java.lang.Boolean.getBoolean("svo.suite.attackPreview")
    private val penalty = java.lang.Boolean.getBoolean("svo.suite.penalty")
    private val own = if (attacking) MapFaction.ATTACK else if (ctf) MapFaction.DEFENSE else MapFaction.BLUE
    private val other = if (attacking) MapFaction.DEFENSE else if (ctf) MapFaction.ATTACK else MapFaction.RED
    private val otherIndex = if (ctf && !attacking) 1 else 2
    private val catalog = System.getProperty("svo.suite.catalog")?.also { require(it in listOf("svo_void", "trigger_training")) }
    private val count = when (catalog) { "svo_void" -> 2; "trigger_training" -> 3; else -> if (natural) 2 else 3 }
    private val exit = when (catalog) {
        "svo_void" -> Coordinates("minecraft:overworld", 155, 4, -26)
        "trigger_training" -> Coordinates("minecraft:overworld", -255, 64, 0)
        else -> Coordinates("minecraft:overworld", -49, -60, -233)
    }
    private lateinit var spawn: Coordinates
    private var started = false
    private var phase = 0
    private var ticks = 0
    private var since = 0L
    private var shot: String? = null
    private var task: CompletableFuture<*>? = null
    private var start = -1
    private var mount: VehicleEntity? = null
    private var departure = -1
    @Volatile private var arrived = false
    @Volatile private var penaltyObserved = false
    private val layerX get() = if (checkNotNull(screen).width >= 420) 145 else 65

    init {
        check(java.lang.Boolean.getBoolean("svo.suite.test"))
        NeoForge.EVENT_BUS.addListener<ScreenEvent.Opening>(EventPriority.LOWEST) { e ->
            if (!started && mc.isDemo && e.newScreen?.javaClass?.name == "ru.lavafrai.svocraft.entry.EntryScreen")
                e.newScreen = TitleScreen()
        }
        NeoForge.EVENT_BUS.addListener<ClientTickEvent.Post> { tick() }
        NeoForge.EVENT_BUS.addListener<LivingDeathEvent>(EventPriority.LOWEST) { e ->
            val player = e.entity as? ServerPlayer ?: return@addListener
            if (!penalty || player.server.isDedicatedServer || player.scoreboardName != "SvoPackDemo") return@addListener
            val elapsed = player.server.tickCount - departure
            check(!e.isCanceled && e.source is BoundsPenaltySource && elapsed in 200..202)
            check(!player.isPassenger && mount?.isAlive == true)
            penaltyObserved = true
            println("ZONES PASS actual penalty after $elapsed ticks, dismounted, vehicle alive")
        }
        NeoForge.EVENT_BUS.addListener<ServerTickEvent.Pre> { e ->
            if (!e.server.isDedicatedServer && start >= 0 && !arrived && natural) {
                val p = e.server.playerList.players.singleOrNull() ?: return@addListener
                val elapsed = e.server.tickCount - start
                if (elapsed == 320) leave(p)
                if (elapsed > 500 && mount != null && !p.isPassenger) verifyReturn(p)
                check(elapsed < 535 || arrived) { "Natural return missed at $elapsed" }
            }
        }
        NeoForge.EVENT_BUS.addListener<ScreenEvent.Render.Pre> { e ->
            val s = screen ?: return@addListener
            if (e.screen !== s || !ready || !mc.isDemo) return@addListener
            val vehicle = map.markers.values.firstOrNull { it.type == CommonMapMarkerType.VEHICLE }
            val b = map.bounds
            val scale = fit(s)
            val hover = shot == "crew" && vehicle != null
            val x = if (hover) (s.width * .5 + (vehicle.x - (b.minX + b.maxX) * .5) * scale).roundToInt() else s.width - 30
            val y = if (hover) ((s.height + 3) * .5 + (vehicle.z - (b.minZ + b.maxZ) * .5) * scale).roundToInt() else 35
            s.render(e.guiGraphics, x, y, e.partialTick)
            e.isCanceled = true
        }
        NeoForge.EVENT_BUS.addListener<RenderFrameEvent.Post> {
            if (shot != null && started && mc.isDemo && mc.hasSingleplayerServer()) {
                Screenshot.takeScreenshot(mc.mainRenderTarget).use { it.writeToFile(Path.of("$shot.png")) }
                shot = null
            }
        }
    }

    private fun go(n: Int) { phase = n; since = Util.getMillis() }
    private fun server(n: Int, block: (ServerPlayer) -> Unit) {
        val sv = checkNotNull(mc.singleplayerServer)
        task = sv.submit { block(sv.playerList.players.single()) }
        go(n)
    }
    private fun command(p: ServerPlayer, text: String) {
        p.server.commands.performPrefixedCommand(p.createCommandSourceStack().withPermission(4), text)
    }
    private fun tap() {
        check(CommonMapClient.input(GLFW.GLFW_PRESS))
        CommonMapClient.input(GLFW.GLFW_RELEASE)
    }
    private fun click(x: Int, y: Int) {
        val s = checkNotNull(screen)
        check(s.mouseClicked(x.toDouble(), y.toDouble(), 0))
        s.mouseReleased(x.toDouble(), y.toDouble(), 0)
    }
    private fun pick(index: Int) {
        click(layerX + 69, 10)
        click(layerX + 69, 37 + 18 * index)
    }
    private fun fit(s: CommonMapScreen) = with(map.bounds) {
        min((s.width - 18.0) / (maxX - minX), (s.height - 63.0) / (maxZ - minZ))
    }
    private fun resetView() = click(checkNotNull(screen).width - 66, 10)
    private fun closeUp(side: MapFaction) {
        resetView()
        val s = checkNotNull(screen)
        val areas = checkNotNull(map.mapLimits?.sides?.single { it.faction == side }?.bases)
        val x = s.width * .5
        val y = (s.height + 3) * .5
        val steps = if (catalog == "trigger_training") 15 else 12
        repeat(steps) { check(s.mouseScrolled(x, y, 0.0, 1.0)) }
        val scale = fit(s) * 1.2.pow(steps)
        val dx = (map.bounds.minX + map.bounds.maxX - areas.minOf { it.left } - areas.maxOf { it.right }) * scale * .5
        val dy = (map.bounds.minZ + map.bounds.maxZ - areas.minOf { it.top } - areas.maxOf { it.bottom }) * scale * .5
        check(s.mouseClicked(x, y, 0))
        check(s.mouseDragged(x + dx, y + dy, 0, dx, dy))
        check(s.mouseReleased(x + dx, y + dy, 0))
        shot = side.name.lowercase() + "-near"
    }
    private fun toggleLayer() {
        val s = checkNotNull(screen)
        val rows = (s.javaClass.getDeclaredField("layers").apply { isAccessible = true }.get(s) as List<*>).size
        click(25, 37 + (rows + 1) * 18)
    }

    private fun setup(p: ServerPlayer) {
        check(!p.server.isDedicatedServer && p.scoreboardName == "SvoPackDemo")
        val dir = CommonMapStorage.directory(p.server)
        Files.createDirectories(dir)
        for (f in listOf("map.png", "map.json")) Files.copy(Path.of("city", f), dir.resolve(f))
        CommonMapStorage.clear()
        if (!natural && catalog == null) {
            MapTeamTest.run(p.server)
            BoundsTeamTest.run(p.server)
        }
        p.server.playerList.ops.remove(p.gameProfile)
        p.server.overworld().setWeatherParameters(12000, 0, false, false)
        p.server.overworld().dayTime = 7400L
        val info = if (catalog != null) MapCatalog.read(Path.of("maps.json").toFile(), MapId(catalog)) else fixture()
        spawn = if (ctf) {
            if (attacking) info.attackRespawn else info.defenseRespawn
        } else checkNotNull(info.trigger).spawns.getValue("blue")
        Files.writeString(Path.of("mapinfo.json"), Json.encodeToString(MapInfoResult.serializer(), info))
        if (ctf) {
            check(catalog == "svo_void" && !natural)
            val controller = MatchRuntimeAccess.currentOrNull() as MatchController
            val roster = listOf(PlayerId(p.uuid))
            controller.onPrepareGame(PrepareGameRequest(UUID.randomUUID(), players = roster,
                attackTeam = if (attacking) roster else emptyList(),
                defenseTeam = if (attacking) emptyList() else roster, spectatorTeam = emptyList()))
            // Only the disposable test world receives a stand. Real matches still need the defender to place it.
            val stand = BlockPos(258, 4, -27)
            check(p.serverLevel().setBlockAndUpdate(stand, CtfContent.FLAG_STAND.get().defaultBlockState()))
            controller.updateDefenseFlagStand(Coordinates("minecraft:overworld", 258, 4, -27))
        } else command(p, "svotrigger start $count")
        val active = checkNotNull(MatchRuntimeAccess.currentOrNull()?.getOngoingGameOrNull())
        check(active.mapInfo.mapId == info.mapId && active.mapInfo.teamZones == info.teamZones)
        start = p.server.tickCount
        println("ZONES match start map=${info.mapId} sides=$count tick=$start")
    }

    private fun fixture(): MapInfoResult.Success {
        // The flat test level has a different Y. Match the deployed map's X/Z coordinates.
        val dim = "minecraft:overworld"
        fun box(x: Long, z: Long, u: Long, v: Long) = AABB(dim, x, -64, z, u, 319, v)
        val blue = listOf(box(156, -42, 289, 12), box(259, -43, 301, 38))
        val red = listOf(box(-304, -590, -160, -542))
        val green = listOf(box(-315, -100, -205, -32))
        val b = Coordinates(dim, 272, -60, -10)
        val r = Coordinates(dim, -194, -60, -571)
        val spawns = linkedMapOf("blue" to b, "red" to r)
        val teams = linkedMapOf("blue" to TeamZones(forbiddenZones = red, preparationZones = blue),
            "red" to TeamZones(forbiddenZones = blue, preparationZones = red))
        if (count == 3) {
            spawns["green"] = Coordinates(dim, -270, -60, -66)
            teams["green"] = TeamZones(forbiddenZones = red + blue, preparationZones = green)
            for (id in listOf("blue", "red")) teams[id] = teams.getValue(id).let { it.copy(forbiddenZones = it.forbiddenZones + green) }
        }
        return MapInfoResult.Success("svo_void", "", "", r, b, attackRespawnZone = red.first(),
            bounds = box(-512, -720, 415, 255), teamZones = teams,
            forbiddenZones = listOf(box(124, -530, 238, -455), box(171, -480, 268, -418)),
            trigger = TriggerMap(24.0, -278.0, spawns, dim))
    }

    private fun leave(p: ServerPlayer) {
        val id = if (natural) "mcsp:m1a2" else "superbwarfare:truck"
        p.connection.teleport(exit.x + .5, exit.y.toDouble(), exit.z + .5, 0f, 0f)
        val unit = BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse(id)).create(p.serverLevel()) as VehicleEntity
        unit.moveTo(exit.x + .5, exit.y + .1, exit.z + .5, 0f, 0f)
        check(p.serverLevel().addFreshEntity(unit))
        check(p.startRiding(unit, true))
        if (!natural) check(unit.changeSeat(p, 1))
        departure = p.server.tickCount
        mount = unit
        println("ZONES departure tick=$departure seat=${unit.getSeatIndex(p)} unit=$id")
    }

    private fun verifyReturn(p: ServerPlayer) {
        val unit = checkNotNull(mount)
        check(p.isAlive && !p.isPassenger && abs(p.x - spawn.x - .5) < 1 && abs(p.z - spawn.z - .5) < 1) {
            "Not returned: ${p.position()} passenger=${p.isPassenger}"
        }
        check(!unit.isPassenger && abs(unit.x - exit.x - .5) < 3 && abs(unit.z - exit.z - .5) < 3)
        println("ZONES PASS dismounted, spawn=${p.position()} vehicle=${unit.position()} after=${p.server.tickCount - departure}")
        arrived = true
    }

    private fun tick() {
        if (!mc.isDemo) return
        if (!started && mc.screen is TitleScreen && mc.overlay == null) {
            started = true
            if (catalog != null) {
                mc.createWorldOpenFlows().openWorld("Preview") { error("Could not load disposable $catalog") }
                return
            }
            mc.createWorldOpenFlows().createFreshLevel("SvoZones-" + System.currentTimeMillis(),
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
        check(++ticks < 2600 && (phase == 0 || dt < 32000)) {
            "ZONES timeout phase=$phase screen=${mc.screen} limits=${map.mapLimits} mounted=${p.isPassenger} pos=${p.position()}"
        }
        if (task?.isDone == false || shot != null) return
        task?.join()
        val rules = map.mapLimits
        when (phase) {
            0 -> if (mc.screen == null && mc.overlay == null && ticks >= 90) server(1, ::setup)
            1 -> if (dt >= 450 && mc.screen == null) { tap(); go(2) }
            2 -> if (dt > 550 && ready && rules != null) {
                check(!rules.selectable && rules.sides.single().faction == own && rules.preparing)
                val wire = FriendlyByteBuf(Unpooled.buffer())
                try {
                    MapLimitsPacket(rules).encode(wire)
                    check(MapLimitsPacket.decode(wire).limits == rules && !wire.isReadable)
                } finally { wire.release() }
                shot = "player-prep"
                go(3)
            }
            3 -> {
                click(layerX + 8, 10)
                toggleLayer()
                check(!map.limitsVisible && (ctf || map.zone() != null))
                shot = "layer-off"
                go(4)
            }
            4 -> {
                toggleLayer()
                check(map.limitsVisible)
                click(layerX + 8, 10)
                println("ZONES PASS restricted packet + independent layer")
                server(5) { it.server.playerList.ops.add(ServerOpListEntry(it.gameProfile, 2, false)) }
            }
            5 -> if (ready && rules?.selectable == true) {
                check(rules.sides.size == count && map.limitSelection == own)
                pick(0)
                check(map.limitSelection == null)
                shot = "overview-prep"
                go(if (catalog == null) 6 else 30)
            }
            30 -> { closeUp(own); go(31) }
            31 -> { closeUp(other); go(if (count == 3) 32 else 33) }
            32 -> { closeUp(MapFaction.GREEN); go(33) }
            33 -> { resetView(); go(6) }
            6 -> {
                pick(otherIndex)
                check(map.limitSelection == other)
                shot = if (ctf) "attack-prep" else "red-prep"
                go(7)
            }
            7 -> {
                pick(0)
                tap()
                if (natural) go(8) else server(8, ::leave)
            }
            8 -> if (p.isPassenger && mc.screen == null && dt >= 550 && BoundaryHudTest.active()) {
                shot = "base-warning"
                go(9)
            }
            9 -> if (dt >= 200) { tap(); go(10) }
            10 -> if (ready && dt >= 580 && map.markers.values.any { it.type == CommonMapMarkerType.VEHICLE }) {
                val unit = map.markers.values.single { it.type == CommonMapMarkerType.VEHICLE }
                check(unit.crew == listOf(p.scoreboardName))
                shot = "crew"
                go(11)
            }
            11 -> if (penalty) { tap(); go(40) } else if (natural) go(12) else server(12) {
                check(it.isPassenger)
                command(it, if (ctf) "svoctf skipprep" else "svotrigger skipprep")
                verifyReturn(it)
            }
            12 -> if (arrived && rules?.preparing == false && !p.isPassenger && !BoundaryHudTest.active()) {
                check(rules.sides.all { it.bases == null } && map.limitSelection == null)
                check(map.markers.values.none { it.type == CommonMapMarkerType.VEHICLE })
                shot = "overview-fight"
                go(13)
            }
            13 -> {
                click(layerX + 69, 10)
                shot = "selector"
                go(14)
            }
            14 -> {
                click(layerX + 69, 37 + otherIndex * 18)
                check(map.limitSelection == other)
                server(15) { it.server.playerList.ops.remove(it.gameProfile) }
            }
            15 -> if (rules != null && !rules.selectable) {
                check(rules.sides.size == 1 && map.limitSelection == own)
                shot = "player-fight"
                if (ctf) go(18) else server(16) { command(it, "svotrigger switch ${it.scoreboardName} red") }
            }
            16 -> if (rules?.own == MapFaction.RED) {
                check(rules.sides.single().faction == MapFaction.RED && map.limitSelection == MapFaction.RED)
                println("ZONES PASS live permission revocation and side change")
                server(17) { command(it, "svotrigger switch ${it.scoreboardName} spectators") }
            }
            17 -> if (map.observing && rules?.selectable == true && dt > 1200) {
                check(map.limitSelection == null && rules.sides.size == count && p.isAlive && !BoundaryHudTest.active())
                shot = "observer"
                go(18)
            }
            40 -> if (penaltyObserved && !BoundaryHudTest.active()) go(18)
            18 -> if (dt >= 3500) {
                println("ZONES DONE natural=$natural penalty=$penalty side=$own")
                mc.stop()
                go(19)
            }
        }
    }
}
