package ru.lavafrai.svogame.gameMod.svoex.usecases

import net.minecraft.core.particles.ParticleTypes
import net.minecraft.core.registries.Registries
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.BossEvent
import ru.lavafrai.svogame.gameMod.shared.platform.ServerBossBarRegistry
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionMatchState

/** Minecraft presentation for an already-decided SVOEX evacuation phase. */
class SvoexEvacuationUiUseCase(
    private val server: MinecraftServer,
) {
    private val bossBars = ServerBossBarRegistry()

    fun render(
        extraction: ExtractionMatchState,
        players: List<ServerPlayer>,
        remainingMillis: Long,
        totalMillis: Long,
        tickCounter: Int,
        inZone: (ServerPlayer) -> Boolean,
    ) {
        val anyInZone = players.any(inZone)
        bossBars.render(
            key = EVACUATION_BOSS_BAR,
            name = Component.literal("[SVOEX] Evacuation ${remainingMillis.coerceAtLeast(0L) / 1_000}s"),
            color = if (anyInZone) BossEvent.BossBarColor.GREEN else BossEvent.BossBarColor.RED,
            progress = (remainingMillis.toDouble() / totalMillis.coerceAtLeast(1L)).coerceIn(0.0, 1.0).toFloat(),
            players = players,
        )
        players.forEach { player ->
            player.displayClientMessage(
                Component.literal(
                    if (inZone(player)) "[SVOEX] Evacuation ready: hold this zone until the timer ends."
                    else "[SVOEX] Evacuation active: reach an active zone."
                ),
                true,
            )
        }
        if (tickCounter % 20 == 0) {
            renderActiveZoneParticles(extraction)
        }
    }

    fun clear() {
        bossBars.clear(EVACUATION_BOSS_BAR)
    }

    private fun renderActiveZoneParticles(extraction: ExtractionMatchState) {
        val activeZoneIds = extraction.activeExtractionZones.toSet()
        if (activeZoneIds.isEmpty()) return
        extraction.mapDefinition
            ?.pois
            ?.filter { it.id in activeZoneIds }
            ?.forEach { poi ->
                val level = levelForDimension(poi.dimension) ?: return@forEach
                level.sendParticles(
                    ParticleTypes.CAMPFIRE_COSY_SMOKE,
                    poi.pos.x.toDouble() + 0.5,
                    poi.pos.y.toDouble() + 1.0,
                    poi.pos.z.toDouble() + 0.5,
                    12,
                    1.5,
                    0.35,
                    1.5,
                    0.01,
                )
                level.sendParticles(
                    ParticleTypes.HAPPY_VILLAGER,
                    poi.pos.x.toDouble() + 0.5,
                    poi.pos.y.toDouble() + 0.2,
                    poi.pos.z.toDouble() + 0.5,
                    8,
                    1.0,
                    0.1,
                    1.0,
                    0.0,
                )
            }
    }

    private fun levelForDimension(dimension: String): ServerLevel? {
        val normalized = if (dimension.contains(":")) dimension else "minecraft:$dimension"
        val location = ResourceLocation.tryParse(normalized) ?: return null
        return server.getLevel(ResourceKey.create(Registries.DIMENSION, location))
    }

    private companion object {
        const val EVACUATION_BOSS_BAR = "svoex:evacuation"
    }
}
