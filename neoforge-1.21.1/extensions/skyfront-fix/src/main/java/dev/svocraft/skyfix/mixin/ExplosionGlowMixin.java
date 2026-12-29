// SPDX-License-Identifier: GPL-3.0-only
package dev.svocraft.skyfix.mixin;

import dev.krutlexik.skyfront.client.ExplosionGlow;
import dev.svocraft.skyfix.ExplosionDepth;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ExplosionGlow.class, remap = false)
abstract class ExplosionGlowMixin {
    @Shadow
    private static int keptDepth;

    @Inject(method = "keepDepth", at = @At("HEAD"), cancellable = true)
    private static void skyfix$reuseOpaqueDepth(CallbackInfo ci) {
        int opaqueDepth = ExplosionDepth.textureOr(-1);
        if (opaqueDepth != -1) {
            keptDepth = opaqueDepth;
            ci.cancel();
        }
    }

    @ModifyVariable(method = "draw(FZI)V", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private static int skyfix$depthForGlow(int vanillaDepth) {
        return ExplosionDepth.textureOr(vanillaDepth);
    }
}
