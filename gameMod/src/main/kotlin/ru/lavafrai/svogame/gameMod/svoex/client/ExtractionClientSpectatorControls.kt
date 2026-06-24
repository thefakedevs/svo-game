package ru.lavafrai.svogame.gameMod.svoex.client

import ru.lavafrai.svogame.gameMod.common.SvoGameIds
import net.minecraft.client.Minecraft
import net.minecraft.world.level.GameType
import net.minecraftforge.api.distmarker.Dist
import net.minecraftforge.client.event.InputEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import net.minecraftforge.fml.common.Mod
import org.lwjgl.glfw.GLFW

@Mod.EventBusSubscriber(modid = SvoGameIds.MOD_ID, value = [Dist.CLIENT])
object ExtractionClientSpectatorControls {
    @SubscribeEvent
    fun onKey(event: InputEvent.Key) {
        if (event.action != GLFW.GLFW_PRESS) return
        val minecraft = Minecraft.getInstance()
        if (minecraft.screen != null) return
        val player = minecraft.player ?: return
        if (minecraft.gameMode?.playerMode != GameType.SPECTATOR) return
        if (EXTRACTION_SQUAD_SPECTATOR_TAG !in player.tags) return
        if (player.hasPermissions(2)) return

        val hotbarKey = minecraft.options.keyHotbarSlots.any { keyMapping ->
            keyMapping.matches(event.key, event.scanCode)
        }
        if (hotbarKey) {
            event.isCanceled = true
        }
    }

    @SubscribeEvent
    fun onMouseButton(event: InputEvent.MouseButton.Pre) {
        if (event.action != GLFW.GLFW_PRESS) return
        val minecraft = Minecraft.getInstance()
        if (minecraft.screen != null) return
        if (minecraft.gameMode?.playerMode != GameType.SPECTATOR) return
        if (EXTRACTION_SQUAD_SPECTATOR_TAG !in (minecraft.player?.tags ?: emptySet())) return

        val command = when (event.button) {
            GLFW.GLFW_MOUSE_BUTTON_LEFT -> "svoexspectate prev"
            GLFW.GLFW_MOUSE_BUTTON_RIGHT -> "svoexspectate next"
            else -> return
        }
        minecraft.player?.connection?.sendCommand(command)
        event.isCanceled = true
    }

    private const val EXTRACTION_SQUAD_SPECTATOR_TAG = "svoex_squad_spectator"
}
