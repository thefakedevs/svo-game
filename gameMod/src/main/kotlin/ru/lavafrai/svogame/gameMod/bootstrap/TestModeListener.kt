package ru.lavafrai.svogame.gameMod.bootstrap

import com.mojang.logging.LogUtils
import net.minecraftforge.eventbus.api.SubscribeEvent
import net.minecraftforge.event.entity.player.PlayerEvent
import ru.lavafrai.svogame.gameMod.shared.api.events.*
import ru.lavafrai.svogame.gameMod.ctf.entity.*
import ru.lavafrai.svogame.gameMod.bootstrap.SvoGameMod
import ru.lavafrai.svogame.gameMod.common.config.loadConfig
import net.minecraft.network.chat.Component
import net.minecraft.ChatFormatting

object TestModeListener {
    private val logger = LogUtils.getLogger()

    private fun isTestMode(): Boolean {
        if (!SvoGameMod.isRuntimeEnabled()) return false
        return loadConfig()?.testMode == true
    }

    private fun isDisabledLoginMessage(): Boolean {
        return loadConfig()?.disableTestModeLoginMessage == true
    }

    @SubscribeEvent
    fun onFlagPickup(event: FlagPickedUpEvent) {
        if (!isTestMode()) return
        logger.info("[TEST MODE] Flag picked up by ${event.player.name.string} (FlagID: ${event.flag.id})")
    }

    @SubscribeEvent
    fun onFlagDrop(event: FlagDroppedEvent) {
        if (!isTestMode()) return
        logger.info("[TEST MODE] Flag dropped by ${event.player.name.string} (FlagID: ${event.flag.id})")
    }

    @SubscribeEvent
    fun onFlagDelivered(event: FlagDeliveredEvent) {
        if (!isTestMode()) return
        logger.info("[TEST MODE] Flag delivered by ${event.player.name.string} (FlagID: ${event.flag.id})")
    }

    @SubscribeEvent
    fun onFlagStandUpdated(event: FlagStandUpdatedEvent) {
        if (!isTestMode()) return
        logger.info("[TEST MODE] Defense Flag Stand updated to: ${event.stand}")
    }

    @SubscribeEvent
    fun onGameStarted(event: GameStartedEvent) {
        if (!isTestMode()) return
        logger.info("[TEST MODE] Game started: ${event.game.gameId}")
    }

    @SubscribeEvent
    fun onGamePhaseChanged(event: GamePhaseChangedEvent) {
        if (!isTestMode()) return
        logger.info("[TEST MODE] Game phase changed from ${event.oldPhase} to ${event.newPhase}")
    }

    @SubscribeEvent
    fun onGameEnded(event: GameEndedEvent) {
        if (!isTestMode()) return
        logger.info("[TEST MODE] Game ended. Winner: ${event.winner}")
    }

    @SubscribeEvent
    fun onPlayerLogin(event: PlayerEvent.PlayerLoggedInEvent) {
        if (!isTestMode()) return
        if (isDisabledLoginMessage()) return

        logger.info("[TEST MODE] Player ${event.entity.name.string} logged in while server is in TEST MODE")
        event.entity.sendSystemMessage(
            Component.literal("[SVOGame] WARNING: Server is running in DEBUG/TEST MODE")
                .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
        )
        event.entity.sendSystemMessage(
            Component.literal("Some features are emulated. Use /svogame to control the game.")
                .withStyle(ChatFormatting.YELLOW)
        )
    }
}
