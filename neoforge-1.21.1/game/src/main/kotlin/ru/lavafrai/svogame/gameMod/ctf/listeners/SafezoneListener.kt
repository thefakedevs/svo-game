package ru.lavafrai.svogame.gameMod.ctf.listeners

import net.minecraft.network.chat.Component
import net.minecraft.world.damagesource.DamageTypes
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.neoforged.bus.api.EventPriority
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent
import net.neoforged.neoforge.event.level.BlockEvent
import net.neoforged.neoforge.event.level.ExplosionEvent
import ru.lavafrai.svogame.gameMod.ctf.CtfWorldProtection
import ru.lavafrai.svogame.gameMod.ctf.usecases.BoundsPenaltySource
import ru.lavafrai.svogame.gameMod.shared.api.SvoTeamResolver
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.modes.ActiveModeGuard
import ru.lavafrai.svogame.gameMod.shared.runtime.MatchRuntimeView

class SafezoneListener(private val controller: MatchRuntimeView) {
    private fun activeMatch(): GameServerState.InGame? {
        if (!controller.isStateInitialized()) return null
        if (!controller.isCtfActive() && !ActiveModeGuard.isActive(GameModeIds.TRIGGER)) return null
        return (controller.state as? GameServerState.InGame)?.takeIf { it.game.mapInfo.safezones.isNotEmpty() }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    fun onLivingDamage(event: LivingIncomingDamageEvent) {
        val entity = event.entity
        val level = entity.level() as? ServerLevel ?: return
        val match = activeMatch() ?: return
        // A protected base must not grant immunity to the match rules.
        if (event.source is BoundsPenaltySource) return
        // An operator may use /kill to respawn a transferred player on the new base.
        if (match.game.modeId == GameModeIds.TRIGGER && event.source.`is`(DamageTypes.GENERIC_KILL)) return
        if (CtfWorldProtection.protectsBlock(match, level.dimension().location().toString(), entity.blockPosition())) {
            event.isCanceled = true
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    fun onBlockBreak(event: BlockEvent.BreakEvent) {
        val level = event.level as? ServerLevel ?: return
        val match = activeMatch() ?: return
        if ((event.player as? ServerPlayer)?.let(SvoTeamResolver::hasObserverAccess) == true) return
        if (CtfWorldProtection.protectsBlock(match, level.dimension().location().toString(), event.pos)) {
            event.isCanceled = true
            (event.player as? ServerPlayer)?.connection?.send(ClientboundBlockUpdatePacket(level, event.pos))
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    fun onBlockPlace(event: BlockEvent.EntityPlaceEvent) {
        val level = event.level as? ServerLevel ?: return
        val match = activeMatch() ?: return
        if ((event.entity as? ServerPlayer)?.let(SvoTeamResolver::hasObserverAccess) == true) return
        val dimension = level.dimension().location().toString()
        // Doors and beds can cross a zone boundary. Reject the entire placement
        // and resync the original states, before NeoForge rolls back the world.
        val changes = if (event is BlockEvent.EntityMultiPlaceEvent) {
            event.replacedBlockSnapshots
        } else {
            listOf(event.blockSnapshot)
        }
        if (changes.none { CtfWorldProtection.protectsBlock(match, dimension, it.pos) }) return
        event.isCanceled = true
        val player = event.entity as? ServerPlayer ?: return
        player.sendSystemMessage(Component.translatable("safezone.blockplace.denied"))
        for (change in changes.asReversed()) {
            player.connection.send(ClientboundBlockUpdatePacket(change.pos, change.state))
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    fun onExplosionStart(event: ExplosionEvent.Start) {
        val level = event.level as? ServerLevel ?: return
        val match = activeMatch() ?: return
        val center = event.explosion.center()
        if (CtfWorldProtection.shouldCancelExplosion(level, match, center.x, center.y, center.z)) {
            event.isCanceled = true
        }
    }

    // SBW can hurt vehicles in its own Detonate listener. Filter before that runs.
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    fun onExplosion(event: ExplosionEvent.Detonate) {
        val level = event.level as? ServerLevel ?: return
        val match = activeMatch() ?: return
        val center = event.explosion.center()
        if (CtfWorldProtection.shouldCancelExplosion(level, match, center.x, center.y, center.z)) {
            event.affectedBlocks.clear()
            event.affectedEntities.clear()
            return
        }
        val dimension = level.dimension().location().toString()
        event.affectedBlocks.removeIf { CtfWorldProtection.protectsBlock(match, dimension, it) }
        event.affectedEntities.removeIf { CtfWorldProtection.protectsBlock(match, dimension, it.blockPosition()) }
    }
}
