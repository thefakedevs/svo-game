package ru.lavafrai.svogame.gameMod.svoex.dogtag

import net.minecraft.core.particles.DustParticleOptions
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.ItemStack
import org.joml.Vector3f
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.gameMod.svoex.content.SvoexContent
import ru.lavafrai.svogame.gameMod.svoex.item.DogTagData

object SvoexDogTagEntityRules {
    private val OFFLINE_BLUE = Vector3f(0.2f, 0.45f, 1.0f)
    private val TEAM_GREEN = Vector3f(0.2f, 1.0f, 0.25f)
    private val OTHER_WHITE = Vector3f(1.0f, 1.0f, 1.0f)

    @JvmStatic
    fun isDogTag(entity: Entity): Boolean = entity is ItemEntity && isDogTag(entity.item)

    @JvmStatic
    fun isDogTag(stack: ItemStack): Boolean = stack.item == SvoexContent.DOG_TAG.get()

    @JvmStatic
    fun normalize(entity: ItemEntity) {
        if (!isDogTag(entity)) return
        entity.setUnlimitedLifetime()
        entity.setInvulnerable(true)
        entity.clearFire()
    }

    fun tickDogTagEntity(level: ServerLevel, entity: ItemEntity) {
        if (!isDogTag(entity)) return
        normalize(entity)
        if (level.gameTime % PARTICLE_INTERVAL_TICKS != 0L) return

        val data = DogTagData.from(entity.item)
        val x = entity.x
        val y = entity.y + 0.45
        val z = entity.z
        level.players().forEach { viewer ->
            if (viewer.distanceToSqr(entity) > PARTICLE_VIEW_DISTANCE_SQUARED) return@forEach
            val color = particleColor(viewer, data)
            level.sendParticles(
                viewer,
                DustParticleOptions(color, 0.8f),
                true,
                x,
                y,
                z,
                2,
                0.055,
                0.18,
                0.055,
                0.01,
            )
        }
    }

    private fun particleColor(viewer: ServerPlayer, data: DogTagData): Vector3f {
        if (data.allowsRevive) return OFFLINE_BLUE
        val tagTeamId = data.teamId ?: return OTHER_WHITE
        val viewerTeamName = viewer.scoreboard.getPlayersTeam(viewer.scoreboardName)?.name ?: return OTHER_WHITE
        val viewerTeamId = TeamManager.extractionSquadIdFromTeamName(viewerTeamName) ?: return OTHER_WHITE
        return if (viewerTeamId == tagTeamId) TEAM_GREEN else OTHER_WHITE
    }

    private const val PARTICLE_INTERVAL_TICKS = 8L
    private const val PARTICLE_VIEW_DISTANCE_SQUARED = 48.0 * 48.0
}
