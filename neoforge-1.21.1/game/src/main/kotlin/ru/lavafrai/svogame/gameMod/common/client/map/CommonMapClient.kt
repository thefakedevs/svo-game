package ru.lavafrai.svogame.gameMod.common.client.map

import net.minecraft.Util
import net.minecraft.client.KeyMapping
import net.minecraft.client.Minecraft
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.neoforge.client.event.ClientTickEvent
import net.neoforged.neoforge.client.event.InputEvent
import net.neoforged.neoforge.network.PacketDistributor
import org.lwjgl.glfw.GLFW
import ru.lavafrai.svogame.gameMod.common.map.network.CommonMapNetwork
import ru.lavafrai.svogame.gameMod.common.map.network.MapHotkeyPacket
import ru.lavafrai.svogame.gameMod.common.map.network.MapHotkeyDeniedPacket

object CommonMapClient {
    val key = KeyMapping("key.svocraft.map", GLFW.GLFW_KEY_M, "key.categories.svocraft")
    private val gesture = MapShortcutGesture()
    private var binding = key.key
    private var modifier = key.keyModifier

    @SubscribeEvent
    fun keyboard(event: InputEvent.Key) {
        if (key.matches(event.key, event.scanCode)) input(event.action)
    }

    @SubscribeEvent
    fun mouse(event: InputEvent.MouseButton.Pre) {
        if (key.matchesMouse(event.button) && input(event.action)) event.isCanceled = true
    }

    /** NeoForge's keyboard event is posted after Screen dispatch; both paths are idempotent. */
    fun input(action: Int): Boolean {
        val client = Minecraft.getInstance()
        // A rebind and its first physical edge can occur before the next client tick.
        if (binding != key.key || modifier != key.keyModifier) {
            reset()
            binding = key.key
            modifier = key.keyModifier
        }
        if (action == GLFW.GLFW_RELEASE) {
            val consumed = client.screen is CommonMapScreen
            apply(gesture.release(Util.getMillis()))
            return consumed
        }
        if (action != GLFW.GLFW_PRESS) return client.screen is CommonMapScreen
        if (!client.isWindowActive || client.overlay != null || client.player?.isAlive != true ||
            (client.screen != null && client.screen !is CommonMapScreen) ||
            !key.keyModifier.isActive(key.keyConflictContext) ||
            client.connection?.hasChannel(MapHotkeyPacket.TYPE) != true) return false
        apply(gesture.press(Util.getMillis(), client.screen is CommonMapScreen))
        return true
    }

    private fun apply(action: MapShortcutGesture.Action) {
        when (action) {
            MapShortcutGesture.Action.REQUEST -> PacketDistributor.sendToServer(MapHotkeyPacket)
            MapShortcutGesture.Action.CLOSE -> {
                val screen = Minecraft.getInstance().screen as? CommonMapScreen
                if (screen != null) screen.onClose() else CommonMapNetwork.closeMap()
            }
            MapShortcutGesture.Action.NONE -> Unit
        }
    }

    @SubscribeEvent
    fun tick(event: ClientTickEvent.Post) {
        while (key.consumeClick()) { /* Physical edges own the gesture, never vanilla repeats. */ }
        val client = Minecraft.getInstance()
        if (binding != key.key || modifier != key.keyModifier || !client.isWindowActive ||
            client.overlay != null || client.player?.isAlive != true ||
            (client.screen != null && client.screen !is CommonMapScreen)) reset()
        binding = key.key
        modifier = key.keyModifier
    }

    fun removed() = gesture.cancel()

    fun endSession() {
        gesture.reset(disconnected = true)
        MapTablet.endSession()
        // clearClientLevel already cleared gameMode. Minecraft installs the transition
        // screen itself after LevelEvent.Unload and forbids setScreen(null) here.
        (Minecraft.getInstance().screen as? CommonMapScreen)?.detach()
    }

    private fun reset() {
        MapTablet.clear()
        if (!gesture.reset()) return
        val client = Minecraft.getInstance()
        val screen = client.screen as? CommonMapScreen
        if (screen != null) screen.closeImmediately()
        else if (client.connection != null) CommonMapNetwork.closeMap()
    }

    fun denied() {
        if (gesture.deny()) (Minecraft.getInstance().screen as? CommonMapScreen)?.closeImmediately()
    }

    fun close() {
        val client = Minecraft.getInstance()
        val owned = if (client.connection?.hasChannel(MapHotkeyDeniedPacket.TYPE) == true)
            gesture.revoke() else gesture.denyOrRevoke()
        if (owned) (client.screen as? CommonMapScreen)?.closeImmediately()
    }

    fun open(fromHotkey: Boolean) {
        val client = Minecraft.getInstance()
        if (fromHotkey) {
            if (!gesture.accept()) return
            if (!client.isWindowActive || client.screen != null || client.overlay != null ||
                client.player?.isAlive != true) {
                gesture.cancel()
                CommonMapNetwork.closeMap()
                return
            }
        } else gesture.cancel()
        if (client.screen !is CommonMapScreen) client.setScreen(CommonMapScreen())
    }
}
