package dev.svocraft.test

import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.Util
import net.minecraft.client.KeyMapping
import net.minecraft.client.Minecraft
import net.minecraft.client.Screenshot
import net.minecraft.client.gui.screens.TitleScreen
import net.minecraft.core.registries.Registries
import net.minecraft.server.MinecraftServer
import net.minecraft.world.InteractionHand
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.levelgen.WorldOptions
import net.minecraft.world.level.levelgen.presets.WorldPresets
import net.neoforged.bus.api.EventPriority
import net.neoforged.neoforge.client.event.ClientTickEvent
import net.neoforged.neoforge.client.event.InputEvent
import net.neoforged.neoforge.client.event.ScreenEvent
import net.neoforged.neoforge.common.NeoForge
import org.lwjgl.glfw.GLFW
import ru.lavafrai.svogame.gameMod.common.client.map.*
import ru.lavafrai.svogame.gameMod.common.map.*
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.CompletableFuture

/** Opt-in disposable demo-world acceptance. Never installs into a player profile. */
class MapShortcutAcceptance {
    private var started = false
    private var phase = 0
    private var ticks = 0
    private var since = 0L
    private var heldAt = 0L
    private var task: CompletableFuture<Void>? = null
    private var capture: String? = null
    private var shots = 0
    private var age = 0
    private var waiting = 0
    private val mc get() = Minecraft.getInstance()
    private val screen get() = mc.screen as? CommonMapScreen
    private val key get() = CommonMapClient.key
    private fun next(value: Int) { phase = value; since = Util.getMillis(); println("R10MAP phase=$value") }
    private fun after(ms: Long) = Util.getMillis() - since >= ms
    private fun edge(action: Int) {
        if (key.key.type == InputConstants.Type.MOUSE) {
            NeoForge.EVENT_BUS.post(InputEvent.MouseButton.Pre(key.key.value, action, 0))
        } else {
            // Screen and global dispatch both occur in vanilla; repeats must remain harmless.
            if (action == GLFW.GLFW_RELEASE) screen?.keyReleased(key.key.value, 0, 0)
            else screen?.keyPressed(key.key.value, 0, 0)
            NeoForge.EVENT_BUS.post(InputEvent.Key(key.key.value, 0, action, 0))
        }
    }
    private fun tap() { edge(GLFW.GLFW_PRESS); edge(GLFW.GLFW_RELEASE) }
    private fun server(run: (net.minecraft.server.level.ServerPlayer) -> Unit) {
        task = CompletableFuture.runAsync({
            val server = checkNotNull(mc.singleplayerServer)
            server.submit { run(checkNotNull(server.playerList.getPlayerByName("SvoPackDemo"))) }.get()
        })
    }
    private fun done() = task?.isDone == true.also { if (it) task?.join() }
    private fun command(text: String) = server { p -> p.server.commands.performPrefixedCommand(p.createCommandSourceStack().withPermission(4), text) }
    private fun proof(name: String) { capture = name; waiting = 0 }
    init {
        check(java.lang.Boolean.getBoolean("svo.suite.test"))
        Files.createDirectories(Path.of("proof"))
        NeoForge.EVENT_BUS.addListener<ScreenEvent.Opening>(EventPriority.LOWEST) { e ->
            if (!started && mc.isDemo && e.newScreen?.javaClass?.name == "ru.lavafrai.svocraft.entry.EntryScreen")
                e.newScreen = TitleScreen()
        }
        NeoForge.EVENT_BUS.addListener<ClientTickEvent.Post> { tick() }
        NeoForge.EVENT_BUS.addListener<ScreenEvent.Render.Post> { e ->
            val name = capture
            if (name != null && (e.screen as? CommonMapScreen)?.isMapInteractive == true && ++waiting >= 3) {
                e.guiGraphics.flush()
                Screenshot.takeScreenshot(mc.mainRenderTarget).use { it.writeToFile(Path.of("proof", name + ".png")) }
                capture = null; shots++; println("R10MAP screenshot=$name")
            }
        }
    }
    private fun tick() {
        if (!mc.isDemo) return
        if (!started && mc.screen is TitleScreen && mc.overlay == null) {
            started = true
            mc.createWorldOpenFlows().createFreshLevel("R10Map-" + System.currentTimeMillis(), MinecraftServer.DEMO_SETTINGS,
                WorldOptions(42L, false, false), { reg -> reg.registryOrThrow(Registries.WORLD_PRESET)
                    .getOrThrow(WorldPresets.FLAT).createWorldDimensions() }, checkNotNull(mc.screen))
            return
        }
        if (!started || mc.player == null || !mc.hasSingleplayerServer()) return
        // The disposable demo runs in the background. Preserve explicit focus-loss scenarios.
        if (!mc.isWindowActive && phase != 31 && phase != 40 && phase != 41) mc.setWindowActive(true)
        if (mc.screen?.javaClass?.simpleName == "DemoIntroScreen") mc.setScreen(null)
        check(++age < 2000) { "R10MAP timeout phase=$phase" }
        if (++ticks % 100 == 0) println("R10MAP wait phase=$phase screen=" + mc.screen?.javaClass?.simpleName + " focus=" + mc.isWindowActive)
        mc.toasts.clear(); mc.gui.chat.clearMessages(false)
        when (phase) {
            0 -> if (mc.screen == null && mc.overlay == null && ticks > 30) {
                server { p ->
                    val path = CommonMapStorage.directory(p.server); Files.createDirectories(path)
                    for (file in listOf("map.png", "map.json")) Files.copy(Path.of("city", file), path.resolve(file), StandardCopyOption.REPLACE_EXISTING)
                    CommonMapStorage.clear()
                    p.connection.teleport(24.5, -60.0, -278.5, 0f, 0f)
                    p.server.commands.performPrefixedCommand(p.createCommandSourceStack().withPermission(4), "svotrigger demo 3")
                }; next(1)
            }
            1 -> if (done() && after(400)) { tap(); next(2) }
            2 -> if (screen != null && CommonMapClientState.mapTexture != null) {
                proof("short-tap"); next(3)
            }
            3 -> if (capture == null && after(600)) {
                check(screen != null)
                tap(); check(screen == null); println("R10MAP PASS short tap latches, repeat ignored, next press closes")
                next(4)
            }
            // Press again while the previous tablet is still being lowered.
            4 -> if (after(55)) { edge(GLFW.GLFW_PRESS); heldAt = Util.getMillis(); next(5) }
            5 -> if (screen != null && Util.getMillis() - heldAt >= 600) {
                edge(GLFW.GLFW_REPEAT); check(screen!!.isMapInteractive)
                edge(GLFW.GLFW_RELEASE); check(screen == null)
                println("R10MAP PASS held open immediately, long release closes"); next(6)
            }
            6 -> if (after(350)) {
                server { Thread.sleep(1000) }; next(7)
            }
            7 -> if (after(100)) { tap(); CommonMapClient.close(); next(8) }
            8 -> if (screen != null) {
                check(after(500)); println("R10MAP PASS short release before delayed reply opens")
                tap(); next(9)
            }
            9 -> if (after(350)) { server { Thread.sleep(1200) }; next(10) }
            10 -> if (after(100)) { edge(GLFW.GLFW_PRESS); heldAt = Util.getMillis(); next(11) }
            11 -> if (Util.getMillis() - heldAt >= 600) {
                check(screen == null); edge(GLFW.GLFW_RELEASE); next(12)
            }
            12 -> if (after(1100)) {
                check(screen == null); println("R10MAP PASS long release before delayed reply never resurrects")
                command("gamerule svoMapHotkey false"); next(13)
            }
            13 -> if (done() && after(250)) { tap(); next(14) }
            14 -> if (after(400)) {
                check(screen == null); command("gamerule svoMapHotkey true"); next(15)
            }
            15 -> if (done() && after(250)) { tap(); next(16) }
            16 -> if (screen != null) {
                tap(); println("R10MAP PASS server refusal recovers on next press")
                next(17)
            }
            17 -> if (after(400)) {
                key.key = InputConstants.Type.MOUSE.getOrCreate(4); KeyMapping.resetMapping()
                edge(GLFW.GLFW_PRESS); heldAt = Util.getMillis(); next(18)
            }
            18 -> if (screen != null && Util.getMillis() - heldAt >= 600) {
                edge(GLFW.GLFW_RELEASE); check(screen == null)
                println("R10MAP PASS mouse remapping hold/release")
                key.key = InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_F20); KeyMapping.resetMapping(); next(19)
            }
            19 -> if (after(400)) { tap(); next(20) }
            20 -> if (screen?.isMapInteractive == true) {
                screen!!.keyReleased(GLFW.GLFW_KEY_M, 0, 0); check(screen != null)
                proof("remapped-layers"); screen!!.mouseClicked(160.0,12.0,0)
                check(runCatching { Class.forName("ru.lavafrai.svogame.gameMod.common.client.map.MapClientSettings") }.isFailure)
                next(21)
            }
            21 -> if (capture == null) {
                tap(); command("svomap open"); next(22)
            }
            22 -> if (done() && screen != null) {
                edge(GLFW.GLFW_RELEASE); check(screen != null)
                CommonMapClient.close(); check(screen != null)
                mc.setWindowActive(false); next(40)
            }
            40 -> if (after(200)) {
                check(screen != null); mc.setWindowActive(true)
                screen!!.onClose(); println("R10MAP PASS command map survives unrelated release/refusal and focus loss")
                server { p ->
                    p.setItemInHand(InteractionHand.MAIN_HAND, ItemStack(CommonMapContent.MAP.get()))
                    check(p.mainHandItem.use(p.serverLevel(),p,InteractionHand.MAIN_HAND).result.consumesAction())
                }; next(23)
            }
            23 -> if (done() && screen != null) { mc.setWindowActive(false); next(41) }
            41 -> if (after(200)) {
                check(screen != null); mc.setWindowActive(true)
                edge(GLFW.GLFW_RELEASE); check(screen != null); CommonMapClient.close(); check(screen != null)
                screen!!.onClose(); println("R10MAP PASS item map survives unrelated release/refusal and focus loss")
                next(30)
            }
            30 -> if (after(400)) {
                edge(GLFW.GLFW_PRESS); mc.setWindowActive(false); next(31)
            }
            31 -> if (after(200)) {
                check(screen == null); mc.setWindowActive(true); edge(GLFW.GLFW_RELEASE); next(32)
            }
            32 -> if (after(500)) { check(screen == null); tap(); next(33) }
            33 -> if (screen != null) {
                tap(); println("R10MAP PASS focus loss cancels gesture and late reply, next press recovers")
                command("svotrigger stop"); next(24)
            }
            24 -> if (done() && after(350)) { tap(); next(25) }
            25 -> if (after(500)) {
                check(screen == null); check(shots == 2)
                println("R10MAP PASS lobby blocks shortcut")
                command("svotrigger demo 2"); next(34)
            }
            34 -> if (done() && after(500)) { tap(); next(35) }
            35 -> if (screen?.isMapInteractive == true) {
                mc.level!!.disconnect()
                mc.disconnect(TitleScreen())
                check(mc.level == null && screen == null)
                println("R10MAP PASS world disconnect with latched map")
                println("R10MAP DONE"); mc.stop()
            }
        }
    }
}
