// SPDX-License-Identifier: GPL-3.0-only
package dev.svocraft.mcsp.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import software.bernie.geckolib.animatable.GeoEntity;
import software.bernie.geckolib.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.animation.AnimatableManager;
import software.bernie.geckolib.util.GeckoLibUtil;
import tech.mcsp.mcsp.entity.Tos1aEntity;

// Both TOS renderers expect a GeoEntity, but SBW's ArtilleryEntity lacks
// GeoVehicleEntity's per-vehicle animation cache. Keep the artillery base intact.
@Mixin(value = Tos1aEntity.class, remap = false)
abstract class Tos1aGeoEntity implements GeoEntity {
    @Unique
    private final AnimatableInstanceCache svo$animationCache = GeckoLibUtil.createInstanceCache(this);

    @Override
    public AnimatableInstanceCache getAnimatableInstanceCache() {
        return svo$animationCache;
    }

    @Override
    public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
        // As in GeoVehicleEntity, the vehicle model handles bone transforms directly.
    }
}
