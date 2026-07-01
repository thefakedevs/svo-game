package ru.lavafrai.svogame.gameMod.svoex.item

import net.minecraft.ChatFormatting
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResultHolder
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.TooltipFlag
import net.minecraft.world.level.Level
import ru.lavafrai.svogame.gameMod.shared.modes.ActiveModeGuard
import ru.lavafrai.svogame.gameMod.shared.runtime.MatchRuntimeAccess
import ru.lavafrai.svogame.gameMod.shared.runtime.MatchRuntimeView
import ru.lavafrai.svogame.gameMod.svoex.map.ExtractionMapServerState
import ru.lavafrai.svogame.gameMod.svoex.network.ExtractionMapNetwork
import ru.lavafrai.svogame.gameMod.svoex.state.SvoexPlayerStateStorage

class ExtractionMapItem(properties: Properties) : Item(properties) {
    override fun use(level: Level, player: Player, hand: InteractionHand): InteractionResultHolder<ItemStack> {
        val stack = player.getItemInHand(hand)
        if (level.isClientSide) {
            return InteractionResultHolder.sidedSuccess(stack, true)
        }

        val serverPlayer = player as? ServerPlayer ?: return InteractionResultHolder.pass(stack)
        if (!ActiveModeGuard.isExtractionActive()) {
            serverPlayer.displayClientMessage(Component.translatable("svoex.map.error.not_active"), true)
            return InteractionResultHolder.fail(stack)
        }
        if (!SvoexPlayerStateStorage.data(serverPlayer.server).isAlive(serverPlayer.uuid)) {
            serverPlayer.displayClientMessage(Component.translatable("svoex.map.error.not_alive"), true)
            return InteractionResultHolder.fail(stack)
        }

        val runtimeState = (MatchRuntimeAccess.currentOrNull() as? MatchRuntimeView)?.state
        ExtractionMapServerState.sendSnapshotToPlayer(serverPlayer, runtimeState)
        ExtractionMapNetwork.sendOpenToPlayer(serverPlayer)
        return InteractionResultHolder.consume(stack)
    }

    override fun appendHoverText(stack: ItemStack, level: Level?, tooltip: MutableList<Component>, flag: TooltipFlag) {
        tooltip += Component.translatable("svoex.map.tooltip").withStyle(ChatFormatting.GRAY)
    }
}
