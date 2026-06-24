package ru.lavafrai.svogame.gameMod.svoex.usecases

import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.BossEvent
import ru.lavafrai.svogame.gameMod.shared.platform.ServerBossBarRegistry

/** Minecraft presentation for SVOEX revive/bounty channel progress. */
class SvoexChannelPresentationUseCase {
    private val bossBars = ServerBossBarRegistry()

    fun render(
        channelId: String,
        actionLabel: String,
        progress: Float,
        remainingMillis: Long,
        players: List<ServerPlayer>,
        level: ServerLevel?,
        x: Double,
        y: Double,
        z: Double,
        tickCounter: Int,
    ) {
        val color = colorFor(actionLabel)
        bossBars.render(
            key = channelId,
            name = Component.literal("[SVOEX] $actionLabel ${formatMillis(remainingMillis)}"),
            color = color,
            progress = progress,
            players = players,
        )

        if (level != null && tickCounter % 10 == 0) {
            level.sendParticles(
                ParticleTypes.ENCHANT,
                x,
                y + 1.15,
                z,
                8,
                0.35,
                0.25,
                0.35,
                0.02,
            )
        }
        if (level != null && tickCounter % 20 == 0) {
            level.playSound(null, x, y, z, SoundEvents.BEACON_AMBIENT, SoundSource.BLOCKS, 0.35f, 1.6f)
        }
    }

    fun clear(channelId: String) {
        bossBars.clear(channelId)
    }

    fun clearAll() {
        bossBars.clearAll()
    }

    private fun formatMillis(millis: Long): String {
        val totalSeconds = (millis / 1000L).coerceAtLeast(0L)
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return if (minutes > 0L) "${minutes}m${seconds}s" else "${seconds}s"
    }

    private fun colorFor(actionLabel: String): BossEvent.BossBarColor {
        return when (actionLabel.lowercase()) {
            "revive" -> BossEvent.BossBarColor.GREEN
            "bounty" -> BossEvent.BossBarColor.YELLOW
            else -> BossEvent.BossBarColor.WHITE
        }
    }
}
