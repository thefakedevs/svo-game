package ru.lavafrai.svogame.gameMod.ctf.usecases

import ru.lavafrai.svogame.gameMod.ctf.content.CtfContent
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.EntityType
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.ctf.entity.FlagEntity
import ru.lavafrai.svogame.gameMod.ctf.entity.FlagStandUpdatedEvent
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.ctf.model.ctfState
import ru.lavafrai.svogame.gameMod.ctf.model.withCtfState
import ru.lavafrai.svogame.shared.models.Coordinates

/** Owns the authoritative CTF flag-stand position and flag spawning. */
class CtfFlagStandUseCase(
    private val server: MinecraftServer,
    private val logger: Logger,
    private val currentState: () -> GameServerState,
    private val replaceState: (GameServerState) -> Unit,
    private val postFlagStandUpdated: (FlagStandUpdatedEvent) -> Unit,
) {
    fun updateDefenseFlagStand(coords: Coordinates?) {
        val current = currentState() as? GameServerState.InGame ?: return
        val ctf = current.ctfState ?: return
        val updated = current.withCtfState(ctf.copy(defenseFlagStand = coords))
        logger.info("Updating defense flag stand position: $coords")
        replaceState(updated)
        postFlagStandUpdated(FlagStandUpdatedEvent(coords))
    }

    fun spawnFlagAtDefenseStandIfAvailable() {
        val current = currentState() as? GameServerState.InGame ?: return
        val stand = current.ctfState?.defenseFlagStand ?: run {
            logger.info("Defense flag stand not set — skipping flag spawn")
            return
        }
        val levelKey = ResourceLocation.tryParse(stand.dimension)
            ?.let { ResourceKey.create(Registries.DIMENSION, it) }
            ?: Level.OVERWORLD
        val level: ServerLevel = server.getLevel(levelKey) ?: server.overworld()

        val nearby = AABB(
            stand.x - 2.0, stand.y - 2.0, stand.z - 2.0,
            stand.x + 2.0, stand.y + 4.0, stand.z + 2.0,
        )
        if (level.getEntitiesOfClass(FlagEntity::class.java, nearby).isNotEmpty()) {
            logger.info("Flag already exists near the stand, skipping spawn")
            return
        }

        val type: EntityType<FlagEntity> = CtfContent.FLAG.get()
        val flag = type.create(level) ?: run {
            logger.error("Failed to create FlagEntity instance")
            return
        }
        flag.moveTo(stand.x + 0.5, stand.y + 1.0, stand.z + 0.5, 0f, 0f)
        logger.info("Flag spawn ${if (level.addFreshEntity(flag)) "succeeded" else "failed"} at ${stand.dimension}:${stand.x},${stand.y},${stand.z}")
    }
}
