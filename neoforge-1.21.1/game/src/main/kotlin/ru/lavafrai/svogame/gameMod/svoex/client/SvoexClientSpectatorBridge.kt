package ru.lavafrai.svogame.gameMod.svoex.client

import net.minecraft.client.Minecraft
import net.minecraft.world.level.GameType
import org.lwjgl.glfw.GLFW
import ru.lavafrai.svogame.gameMod.svoex.network.SvoexSpectatorNetwork

object SvoexClientSpectatorBridge {
    @JvmStatic
    fun handleHotbarSelected(): Boolean {
        val minecraft = Minecraft.getInstance()
        if (!shouldHandleSpectatorInput(minecraft)) return false
        return true
    }

    @JvmStatic
    fun handleMouse(button: Int, action: Int): Boolean {
        val minecraft = Minecraft.getInstance()
        if (!shouldHandleSpectatorInput(minecraft)) return false
        if (action != GLFW.GLFW_PRESS) return false
        return when (button) {
            GLFW.GLFW_MOUSE_BUTTON_LEFT -> {
                SvoexSpectatorNetwork.sendCycle(-1)
                true
            }
            GLFW.GLFW_MOUSE_BUTTON_RIGHT -> {
                SvoexSpectatorNetwork.sendCycle(1)
                true
            }
            else -> false
        }
    }

    @JvmStatic
    fun handleScroll(): Boolean {
        val minecraft = Minecraft.getInstance()
        return shouldHandleSpectatorInput(minecraft)
    }

    @JvmStatic
    fun handleKey(key: Int, scanCode: Int, action: Int): Boolean {
        val minecraft = Minecraft.getInstance()
        if (!shouldHandleSpectatorInput(minecraft)) return false
        if (action != GLFW.GLFW_PRESS && action != GLFW.GLFW_REPEAT) return false
        val options = minecraft.options
        if (options.keyInventory.matches(key, scanCode)) return true
        if (options.keyPickItem.matches(key, scanCode)) return true
        if (options.keyDrop.matches(key, scanCode)) return true
        if (options.keySwapOffhand.matches(key, scanCode)) return true
        if (options.keyUse.matches(key, scanCode)) return true
        if (options.keyAttack.matches(key, scanCode)) return true
        return options.keyHotbarSlots.any { it.matches(key, scanCode) }
    }

    private fun shouldHandleSpectatorInput(minecraft: Minecraft): Boolean {
        val player = minecraft.player ?: return false
        if (player.hasPermissions(2)) return false
        if (minecraft.gameMode?.playerMode != GameType.SPECTATOR) return false
        if (!SvoexSpectatorHud.isActive()) return false
        return minecraft.screen == null
    }
}
