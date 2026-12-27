package ru.lavafrai.svocraft.entry.mixin;

import ru.lavafrai.svocraft.entry.ShaderPack;
import net.minecraft.client.particle.ParticleRenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Iris drops the custom SBW soft sheet. Share the standard translucent atlas only while a pack is active. */
@Pseudo
@Mixin(targets = "com.atsuishio.superbwarfare.client.particle.CustomFlareParticle", remap = false)
abstract class SbwParticleMixin {
    @Inject(method = "getRenderType()Lnet/minecraft/client/particle/ParticleRenderType;", at = @At("HEAD"), cancellable = true, require = 0)
    private void svo$compatibleParticleSheet(CallbackInfoReturnable<ParticleRenderType> ci) {
        if (ShaderPack.active()) {
            ci.setReturnValue(ParticleRenderType.PARTICLE_SHEET_TRANSLUCENT);
        }
    }
}
