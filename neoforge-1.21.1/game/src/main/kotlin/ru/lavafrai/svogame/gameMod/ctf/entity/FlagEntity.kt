package ru.lavafrai.svogame.gameMod.ctf.entity

import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.entity.Entity
import net.minecraft.world.phys.Vec3
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.ai.attributes.AttributeSupplier
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.level.Level
import net.neoforged.neoforge.common.NeoForgeMod

class FlagEntity(
    entityType: EntityType<out FlagEntity>,
    level: Level,
): Mob(entityType, level) {
    init {
        setNoGravity(true)
    }

    override fun isInvulnerableTo(source: DamageSource): Boolean = true

    override fun removeWhenFarAway(distanceToClosestPlayer: Double): Boolean = false

    override fun getVehicleAttachmentPoint(vehicle: Entity): Vec3 = Vec3(0.0, -0.5, 0.0)

    companion object {
        fun createAttributes(): AttributeSupplier.Builder = Mob.createMobAttributes()
            .add(Attributes.MAX_HEALTH, 1.0)
            .add(Attributes.MOVEMENT_SPEED, 0.0)
            .add(Attributes.KNOCKBACK_RESISTANCE, 0.0)
            .add(Attributes.FOLLOW_RANGE, 0.0)
            .add(Attributes.GRAVITY, 0.08)
            .add(NeoForgeMod.SWIM_SPEED, 0.0)
    }
}
