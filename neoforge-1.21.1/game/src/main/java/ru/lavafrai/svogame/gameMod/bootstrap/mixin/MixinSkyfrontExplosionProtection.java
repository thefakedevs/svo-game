package ru.lavafrai.svogame.gameMod.bootstrap.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.lavafrai.svogame.gameMod.bootstrap.WorldProtectionBridge;

/** The separate Skyfront vehicle pass runs even when NeoForge cancels the explosion. */
@Pseudo
@Mixin(targets = "dev.krutlexik.skyfront.compat.sbw.SbwVehicles", remap = false)
public abstract class MixinSkyfrontExplosionProtection {
    @Inject(method = "damageVehiclesAround", at = @At("HEAD"), cancellable = true)
    private static void svo$protectBlast(ServerLevel level, Entity direct, Entity owner, Vec3 point,
                                         float damage, float radius, CallbackInfo ci) {
        if (WorldProtectionBridge.INSTANCE.shouldCancelExplosion(level, point.x, point.y, point.z)) ci.cancel();
    }
}
