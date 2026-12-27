// SPDX-License-Identifier: GPL-3.0-only
package dev.svocraft.skyfix.mixin;

import dev.svocraft.skyfix.FlameBuffers;
import net.minecraft.client.renderer.MultiBufferSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(targets = "dev.krutlexik.skyfront.client.renderer.JetFlames", remap = false)
abstract class JetFlamesMixin {
    @ModifyVariable(method = "render", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private static MultiBufferSource svo$useActiveLayer(MultiBufferSource source) {
        return new FlameBuffers(source);
    }
}
