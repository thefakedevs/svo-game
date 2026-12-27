// SPDX-License-Identifier: GPL-3.0-only
package dev.svocraft.mcsp.mixin;

import com.atsuishio.superbwarfare.entity.vehicle.damage.DamageModifier;
import kotlin.jvm.functions.Function2;
import net.minecraft.world.damagesource.DamageSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import tech.mcsp.mcsp.entity.Tos1aEntity;

@Mixin(value = Tos1aEntity.class, remap = false)
abstract class Tos1aDamage {
    // SBW's new callback supplies the vehicle separately. MCSP's original
    // callback already captures it, including its angle-dependent armor rule.
    @Redirect(method = "getDamageModifier", at = @At(value = "INVOKE",
            target = "Lcom/atsuishio/superbwarfare/entity/vehicle/damage/DamageModifier;"
                    + "custom(Lkotlin/jvm/functions/Function2;)"
                    + "Lcom/atsuishio/superbwarfare/entity/vehicle/damage/DamageModifier;"))
    private DamageModifier svo$adaptDamageModifier(DamageModifier base,
                                                  Function2<DamageSource, Float, Float> original) {
        return base.custom((vehicle, source, damage) -> original.invoke(source, damage));
    }
}
