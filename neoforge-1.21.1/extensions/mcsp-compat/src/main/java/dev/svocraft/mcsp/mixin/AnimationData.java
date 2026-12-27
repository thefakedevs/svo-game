// SPDX-License-Identifier: GPL-3.0-only
package dev.svocraft.mcsp.mixin;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tech.mcsp.mcsp.entity.Tos1aEntity;

@Mixin(value = Tos1aEntity.class, remap = false)
abstract class AnimationData {
    // MCSP 1.0.10 references this exact field name on its own class.
    // Allocate a separate channel, without changing any other SBW entity.
    private static EntityDataAccessor<List<Integer>> BARREL_ANIM;

    @Inject(method = "<clinit>", at = @At("TAIL"))
    private static void svoRegisterAnimation(CallbackInfo ci) {
        BARREL_ANIM = SynchedEntityData.defineId(Tos1aEntity.class, Tos1aEntity.LOADED_AMMO.serializer());
    }

    @Inject(method = "defineSynchedData", at = @At("TAIL"))
    private void svoDefineAnimation(SynchedEntityData.Builder data, CallbackInfo ci) {
        data.define(BARREL_ANIM, new ArrayList<>(Collections.nCopies(Tos1aEntity.SHELL_COUNT, 0)));
    }
}
