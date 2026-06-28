package ru.lavafrai.svogame.gameMod.svoex.mixin;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ru.lavafrai.svogame.gameMod.svoex.dogtag.SvoexDogTagEntityRules;

@Mixin(ItemEntity.class)
public abstract class MixinSvoexDogTagItemEntity {
    @Inject(method = "tick", at = @At("HEAD"), require = 0)
    private void svoex$keepDogTagInWorld(org.spongepowered.asm.mixin.injection.callback.CallbackInfo ci) {
        ItemEntity self = (ItemEntity) (Object) this;
        if (!SvoexDogTagEntityRules.isDogTag(self)) {
            return;
        }
        SvoexDogTagEntityRules.normalize(self);
        double minY = self.level().getMinBuildHeight() + 1.0D;
        if (self.getY() < minY) {
            self.setPos(self.getX(), minY, self.getZ());
            self.setDeltaMovement(Vec3.ZERO);
        }
    }

    @Inject(method = "hurt", at = @At("HEAD"), cancellable = true, require = 0)
    private void svoex$protectDogTag(DamageSource source, float amount, CallbackInfoReturnable<Boolean> cir) {
        ItemEntity self = (ItemEntity) (Object) this;
        if (!SvoexDogTagEntityRules.isDogTag(self)) {
            return;
        }
        SvoexDogTagEntityRules.normalize(self);
        cir.setReturnValue(false);
        cir.cancel();
    }
}
