// SPDX-License-Identifier: GPL-3.0-only
package dev.svocraft.skyfix.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(targets = "dev.krutlexik.skyfront.client.ExplosionGlow$Glow", remap = false)
public interface ExplosionGlowEntryAccess {
    @Accessor("source")
    Object skyfix$source();
}
