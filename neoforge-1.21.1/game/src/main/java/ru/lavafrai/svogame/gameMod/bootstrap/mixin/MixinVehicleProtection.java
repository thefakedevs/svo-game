package ru.lavafrai.svogame.gameMod.bootstrap.mixin;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ru.lavafrai.svogame.gameMod.bootstrap.WorldProtectionBridge;

/** SBW vehicles (including MCSP) are not LivingEntities and bypass LivingIncomingDamageEvent. */
@Mixin(value = VehicleEntity.class, remap = false)
public abstract class MixinVehicleProtection {
    @Inject(method = "hurt", at = @At("HEAD"), cancellable = true)
    private void svo$protectVehicle(DamageSource source, float amount, CallbackInfoReturnable<Boolean> result) {
        if (WorldProtectionBridge.INSTANCE.protectsEntity((Entity) (Object) this)
                && !source.is(DamageTypes.GENERIC_KILL) && !source.is(DamageTypes.FELL_OUT_OF_WORLD)) {
            result.setReturnValue(false);
        }
    }
}
