package ru.lavafrai.svogame.gameMod.indexed

import com.mojang.brigadier.CommandDispatcher
import com.mojang.logging.LogUtils
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.neoforged.neoforge.event.RegisterCommandsEvent
import net.neoforged.neoforge.event.level.BlockEvent
import net.neoforged.neoforge.event.level.ExplosionEvent
import net.neoforged.bus.api.SubscribeEvent

object IndexedBlockEvents {
    private val logger = LogUtils.getLogger()
    @SubscribeEvent
    fun onRegisterCommands(event: RegisterCommandsEvent) {
        registerCommand(event.dispatcher)
    }
    @SubscribeEvent
    fun onBlockPlaced(event: BlockEvent.EntityPlaceEvent) {
        val level = event.level as? ServerLevel ?: return
        val type = IndexedBlocks.typeOf(event.placedBlock.block) ?: return
        IndexedBlocks.recordPresent(level, event.pos, event.placedBlock.block)
        notifyOps(level.server, "placed", type, IndexedBlocks.dimensionId(level), event.pos.x, event.pos.y, event.pos.z, event.entity as? ServerPlayer)
    }
    @SubscribeEvent
    fun onBlockBroken(event: BlockEvent.BreakEvent) {
        val level = event.level as? ServerLevel ?: return
        val type = IndexedBlocks.typeOf(event.state.block) ?: return
        IndexedBlocks.recordRemoved(level, event.pos, event.state.block)
        notifyOps(level.server, "broken", type, IndexedBlocks.dimensionId(level), event.pos.x, event.pos.y, event.pos.z, event.player as? ServerPlayer)
    }
    @SubscribeEvent
    fun onExplosion(event: ExplosionEvent.Detonate) {
        val level = event.level as? ServerLevel ?: return
        event.affectedBlocks.forEach { pos ->
            val state = level.getBlockState(pos)
            val type = IndexedBlocks.typeOf(state.block) ?: return@forEach
            IndexedBlocks.recordRemoved(level, pos, state.block)
            notifyOps(level.server, "removed_by_explosion", type, IndexedBlocks.dimensionId(level), pos.x, pos.y, pos.z, null)
        }
    }

    private fun registerCommand(dispatcher: CommandDispatcher<CommandSourceStack>) {
        dispatcher.register(
            Commands.literal("indexedblocks")
                .requires { source -> source.hasPermission(2) }
                .executes { context -> showIndexedBlocks(context.source) }
        )
    }

    private fun showIndexedBlocks(source: CommandSourceStack): Int {
        val entries = IndexedBlocks.entries(source.server)
        val counts = entries.groupingBy { it.type }.eachCount()
        source.sendSuccess({ Component.literal("[INDEXED] blocks total=" + entries.size + " counts=" + counts) }, false)
        if (entries.isEmpty()) {
            source.sendSuccess({ Component.literal("[INDEXED] blocks: none") }, false)
            return 1
        }
        entries.forEach { entry ->
            source.sendSuccess({
                Component.literal("[INDEXED] " + entry.type + " " + entry.dimension + " " + entry.pos.x + " " + entry.pos.y + " " + entry.pos.z + " block=" + entry.blockId)
            }, false)
        }
        return 1
    }

    private fun notifyOps(
        server: MinecraftServer,
        action: String,
        type: String,
        dimension: String,
        x: Int,
        y: Int,
        z: Int,
        actor: ServerPlayer?,
    ) {
        val actorName = actor?.gameProfile?.name ?: "environment"
        val text = "[INDEXED] block " + action + " type=" + type + " by=" + actorName + " at=" + dimension + " " + x + " " + y + " " + z
        logger.info(text)
        val message = Component.literal(text)
        val recipients = server.playerList.players
            .filter { it.hasPermissions(2) }
            .toMutableSet()
        actor?.let(recipients::add)
        recipients.forEach { it.sendSystemMessage(message) }
    }
}
