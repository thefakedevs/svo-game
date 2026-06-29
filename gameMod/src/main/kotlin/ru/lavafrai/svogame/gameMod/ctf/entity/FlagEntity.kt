package ru.lavafrai.svogame.gameMod.ctf.entity

import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.ai.attributes.AttributeSupplier
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.level.Level
import net.minecraftforge.common.ForgeMod

class FlagEntity(
    entityType: EntityType<out FlagEntity>,
    level: Level,
): Mob(entityType, level) {
    init {
        setNoGravity(true)
    }

    override fun getAddEntityPacket(): net.minecraft.network.protocol.Packet<net.minecraft.network.protocol.game.ClientGamePacketListener> {
        return net.minecraftforge.network.NetworkHooks.getEntitySpawningPacket(this)
    }

    override fun isInvulnerableTo(source: DamageSource): Boolean = true

    override fun removeWhenFarAway(distanceToClosestPlayer: Double): Boolean = false

    override fun getMyRidingOffset(): Double = .5

    companion object {
        fun createAttributes(): AttributeSupplier.Builder = AttributeSupplier.Builder()
            .add(Attributes.MAX_HEALTH, 1.0)
            .add(Attributes.MOVEMENT_SPEED, 0.0)
            .add(Attributes.KNOCKBACK_RESISTANCE, 0.0)
            .add(Attributes.FOLLOW_RANGE, 0.0)
            .add(ForgeMod.ENTITY_GRAVITY.get(), 0.08)
            .add(ForgeMod.SWIM_SPEED.get(), 0.0)
    }
}
