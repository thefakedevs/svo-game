package dev.svocraft.test

import net.minecraft.client.Minecraft
import net.minecraft.Util
import net.minecraft.client.Screenshot
import net.minecraft.commands.Commands
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.Blocks
import net.neoforged.neoforge.client.event.ScreenEvent
import net.neoforged.neoforge.common.NeoForge
import ru.lavafrai.svogame.gameMod.common.client.map.CommonMapClientState as map
import ru.lavafrai.svogame.gameMod.common.client.map.CommonMapScreen
import ru.lavafrai.svogame.gameMod.common.map.*
import ru.lavafrai.svogame.gameMod.common.map.network.*
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import javax.imageio.ImageIO
import kotlin.math.*

/** End-to-end test of a disposable world. No player saves or network accounts are used. */
object MapProbe {
    @Volatile private var stage = 0
    private var frame = 0
    private var clickedAt = 0
    private var firstTriggerX = 0.0
    private var oldPinX = 0.0
    private var savedWorldPoint: Pair<Double, Double>? = null
    private var capture: String? = null
    private var delay = 0
    private var lastStage = -1
    private var lastClientStage = -1
    private var serverTime = 0
    private var originalPin: UUID? = null
    private lateinit var originalBounds: EventMapBounds

    fun register() {
        // Dynamic FPS can skip drawing the screen during a background frame. Count actual map draws.
        NeoForge.EVENT_BUS.addListener<ScreenEvent.Render.Post> { event ->
            val name = capture
            if (name != null && event.screen is CommonMapScreen && ++delay >= 3) {
                event.guiGraphics.flush()
                val path = Path.of("map-check", name + ".png")
                Files.createDirectories(path.parent)
                Screenshot.takeScreenshot(Minecraft.getInstance().mainRenderTarget).use { it.writeToFile(path) }
                println("SUITE screenshot " + name)
                capture = null
            }
        }
    }

    private fun capture(name: String) {
        Minecraft.getInstance().toasts.clear()
        delay = 0
        capture = name
    }

    fun testTerrain(p: ServerPlayer) {
        val level = p.serverLevel()
        // Several terrain classes in a small repeatable range on the flat test world.
        val pos = BlockPos.MutableBlockPos()
        for (x in -90..89) for (z in -60..59) {
            val river = -51 + 14 * sin(z / 18.0) + z * 0.24
            val road = abs(z - 13 + 6 * cos(x / 23.0)) < 2.8 || abs(x - 24) < 2
            val roof = x in -32..55 && z in -45..36 && abs(z) > 4 &&
                Math.floorMod(x, 20) in 4..14 && Math.floorMod(z, 15) in 3..10
            val block = when {
                road -> Blocks.LIGHT_GRAY_CONCRETE
                abs(x - river) < 4.4 -> Blocks.WATER
                abs(x - river) < 6 -> Blocks.SAND
                roof -> Blocks.BRICKS
                sin(x/7.0) + cos(z/9.0) + sin((z+x)/4.3) > 1.0 -> Blocks.OAK_LEAVES
                else -> continue
            }
            val y = if (roof && block == Blocks.BRICKS) -55 else -61
              if (y == -55 && (Math.floorMod(x, 20) in listOf(4, 14) || Math.floorMod(z, 15) in listOf(3, 10))) {
                  for (height in -60..-56) {
                      val wall = if (height in -59..-58 && Math.floorMod(x + z, 4) < 2)
                          Blocks.CYAN_STAINED_GLASS else Blocks.LIGHT_GRAY_TERRACOTTA
                      level.setBlock(pos.set(x, height, z), wall.defaultBlockState(), 2)
                  }
              }
            level.setBlock(pos.set(x, y, z), block.defaultBlockState(), 2)
        }
    }

    fun server(p: ServerPlayer) {
        val server = p.server
        val level = p.serverLevel()
        if (lastStage != stage) {
            lastStage = stage
            println("SUITE map stage " + stage)
        }
        fun command(text: String) {
            server.commands.performPrefixedCommand(server.createCommandSourceStack(), text)
        }
        fun open() {
            val stack = ItemStack(CommonMapContent.MAP.get())
            p.setItemInHand(InteractionHand.MAIN_HAND, stack)
            check(stack.use(level, p, InteractionHand.MAIN_HAND).result.consumesAction())
        }
        when (stage) {
            0 -> {
                check(server.commands.dispatcher.root.getChild("svomap") != null)
                check(server.commands.dispatcher.root.getChild("svoex").getChild("map") != null)
                command("svomap settings vanilla teammates false")
                check(!CommonMapGameRules.policy(server).showTeammates)
                check(CommonMapGameRules.policy(server, "ctf").showTeammates)
                command("svomap settings vanilla reset")
                check(CommonMapGameRules.policy(server).showTeammates)
                println("SUITE PASS map settings")
                testTerrain(p)
                command("svomap render tactical -90 -60 90 60 8")
                stage = 1
            }
            1 -> if (CommonMapServerState.metadata(server).imageHash.isNotBlank()) {
                command("svomap zone demo")
                open()
                stage = 2
            }
            3, 35, 37 -> {
                if (stage == 3) {
                    command("svomap zone set 6 -4 78 22 -21 14")
                    command("svomap zone move 24 -19")
                    CommonMapServerState.refreshMarkersForAll(server, force = true)
                }
                val zone = checkNotNull(CommonMapZone.current(p))
                check(zone.triggerX == 24.0 && zone.triggerZ == -19.0)
                fun ally(name: String, x: Double, z: Double, pin: Boolean = false): MapMarkerDto {
                    val id = UUID.nameUUIDFromBytes(name.toByteArray())
                    val kind = if (pin) CommonMapMarkerType.PLAYER_MARKER else CommonMapMarkerType.TEAMMATE
                    val remaining = when (stage) {
                        3 -> 90_000L
                        35 -> 15_000L
                        else -> 0L
                    }
                    val timer = if (pin) MapPinLifetime(Util.getMillis() + remaining, 30_000L) else null
                    return MapMarkerDto(kind, id, name, x, -60.0, z, true, id, timer)
                }
                // Synthetic roster only for the screenshot. Visibility itself is tested in MapTeamTest.
                val packet = MapMarkersS2CPacket(listOf(
                    ally("Berkut", -18.0, 13.0), ally("Fobos", -8.0, -26.0),
                    ally("Berkut", 47.0, 8.0, true), ally("Orion", -44.0, 21.0),
                    ally("Sova", 52.0, -33.0)
                ), zone = zone)
                CommonMapNetwork.sendMarkers(p, packet)
                stage++
            }
            11 -> if (!CommonMapServerState.canUseMap(p, COMMON_MAP_ID)) {
                println("SUITE PASS map-close")
                CommonMapZone.clear(level)
                serverTime = server.tickCount
                stage = 12
            }
            12 -> if (server.tickCount - serverTime >= 8) {
                open()
                stage = 13
            }
            14 -> if (!CommonMapServerState.canUseMap(p, COMMON_MAP_ID)) {
                println("SUITE PASS map-reopen")
                originalBounds = CommonMapServerState.metadata(server).bounds
                // A dry lane, half under a thin layer of snow. Both halves must look identical.
                for (x in 74..82) for (z in 44..50) {
                    level.setBlock(BlockPos(x, -61, z), Blocks.STONE.defaultBlockState(), 2)
                    if (x < 78) level.setBlock(BlockPos(x, -60, z), Blocks.SNOW.defaultBlockState(), 2)
                }
                command("svomap render topo current")
                stage = 51
            }
            51, 52 -> {
                val expected = if (stage == 51) MapRenderMode.TOPO else MapRenderMode.WINTER
                val current = CommonMapServerState.metadata(server)
                if (current.mode != expected) return
                check(current.bounds == originalBounds)
                check(level.getBlockState(BlockPos(76, -60, 47)).block == Blocks.SNOW)
                val image = Files.newInputStream(CommonMapStorage.pngPath(server)).use { ImageIO.read(it) }
                fun rgb(x: Int) = image.getRGB((x + 90) * 8 + 4, (47 + 60) * 8 + 4) and 0xffffff
                check(rgb(76) == rgb(80))
                check(rgb(76) == if (stage == 51) 0xfff0cc else 0x424e5b)
                println("SUITE PASS map-" + expected.commandName + " current preserved bounds, scale and snow blocks")
                command(if (stage == 51) "svomap render winter current" else "svomap render tactical current")
                stage++
            }
            53 -> if (CommonMapServerState.metadata(server).mode == MapRenderMode.TACTICAL) {
                check(CommonMapServerState.metadata(server).bounds == originalBounds)
                println("SUITE PASS map-tactical current")
                stage = 15
            }
        }
    }

    fun client(mc: Minecraft): Boolean {
        frame++
        val s = mc.screen as? CommonMapScreen ?: return stage == 15
        if (!s.isMapInteractive) return false
        if (lastClientStage != stage) {
            lastClientStage = stage
            println("SUITE client " + stage + " " + map.mapLoadStatus)
        }
        val x = s.width / 2.0
        val y = s.height / 2.0
        fun click(mx: Double, my: Double, button: Int) {
            check(s.mouseClicked(mx, my, button))
            s.mouseReleased(mx, my, button)
        }
        fun mine() = map.markers.values.filter { map.isOwnMarker(it) }
        fun pinAlpha() = map.markers.values.singleOrNull { it.type == CommonMapMarkerType.PLAYER_MARKER }
            ?.lifetime?.alpha(Util.getMillis()) ?: -1
        when (stage) {
            2 -> if (map.mapTexture != null && map.zone() != null) {
                if (clickedAt == 0) {
                    check(map.bounds.imageWidth == 1440 && map.bounds.imageHeight == 960)
                    firstTriggerX = map.zone()!!.triggerX
                    clickedAt = frame
                } else if (frame - clickedAt >= 15 && abs(map.zone()!!.triggerX - firstTriggerX) > 0.05) {
                    println("SUITE PASS map-motion")
                    stage = 3
                }
            }
            4 -> if (map.markers.size == 5 && map.zone()?.triggerX == 24.0) {
                check(pinAlpha() == 255)
                capture("tactical")
                stage = 34
            }
            34 -> if (capture == null) stage = 35
            36 -> if (pinAlpha() in 1..128) {
                capture("pin-fading")
                stage = 39
            }
            39 -> if (capture == null) stage = 37
            38 -> if (pinAlpha() == 0) {
                check(map.markers.values.count { it.type == CommonMapMarkerType.TEAMMATE && it.lifetime == null } == 4)
                capture("pin-expired")
                println("SUITE PASS map-pin-render full, fading and expired, four allies unaffected")
                stage = 5
            }
            5 -> if (capture == null) {
                click(x + 33, y - 51, 1)
                clickedAt = frame
                stage = 6
            }
            6 -> if (mine().size == 1 && frame - clickedAt >= 9) {
                oldPinX = mine().single().x
                originalPin = mine().single().id
                check(mine().single().label == mc.player!!.scoreboardName)
                click(x - 55, y + 32, 1)
                stage = 7
            }
            7 -> if (mine().size == 1 && mine().single().x != oldPinX) {
                check(mine().single().id != originalPin && pinAlpha() > 0)
                check(s.mouseScrolled(x, y, 0.0, 1.0))
                check(s.mouseClicked(x, y, 0))
                check(s.mouseDragged(x + 18, y + 10, 0, 18.0, 10.0))
                s.mouseReleased(x + 18, y + 10, 0)
                clickedAt = frame
                stage = 8
            }
            8 -> if (frame - clickedAt >= 8) {
                check(mine().size == 1)
                click(x, y, 0)
                stage = 9
            }
            9 -> if (mine().isEmpty()) {
                println("SUITE PASS map-ui")
                click(158.0, 12.0, 0)
                capture("layers")
                clickedAt = frame
                stage = 10
            }
            10 -> if (capture == null && frame - clickedAt >= 8) {
                click(158.0, 12.0, 0)
                check(s.mouseScrolled(x, y, 0.0, 4.0))
                check(s.mouseClicked(x, y, 0))
                check(s.mouseDragged(x + 24, y + 15, 0, 24.0, 15.0))
                s.mouseReleased(x + 24, y + 15, 0)
                click(x + 51, y - 25, 1)
                clickedAt = frame
                stage = 40
            }
            40 -> if (mine().size == 1 && frame - clickedAt >= 8) {
                val pin = mine().single()
                savedWorldPoint = pin.x to pin.z
                click(x, y, 0)
                stage = 41
            }
            41 -> if (mine().isEmpty()) {
                s.onClose()
                // Discard the GPU copy. Reopening must also work from the disk cache.
                ru.lavafrai.svogame.gameMod.common.client.map.CommonMapImageClient.reset()
                stage = 11
            }
            13 -> if (map.mapTexture != null && map.zone() == null && mine().isEmpty()) {
                check(map.mapLoadStatus == net.minecraft.network.chat.Component.translatable("svocraft.map.image.cached").string)
                // The same screen coordinates must still refer to the same point after reopening.
                click(x + 51, y - 25, 1)
                clickedAt = frame
                stage = 42
            }
            42 -> if (mine().size == 1 && frame - clickedAt >= 8) {
                val pin = mine().single()
                check((pin.x to pin.z) == savedWorldPoint)
                println("SUITE PASS map-viewport restored pan and zoom with texture reloaded")
                click(x, y, 0)
                stage = 43
            }
            43 -> if (mine().isEmpty()) {
                s.onClose()
                stage = 14
            }
        }
        return false
    }
}
