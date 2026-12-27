package ru.lavafrai.svogame.gameMod.bootstrap.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import ru.lavafrai.svogame.gameMod.bootstrap.WorldProtectionBridge;

import java.util.List;

/** Skyfront handles strike damage and knockback separately before the vanilla blast. */
@Pseudo
@Mixin(targets = "dev.krutlexik.skyfront.entity.ShahedEntity", remap = false)
public abstract class MixinSkyfrontStrikeProtection {
    @ModifyExpressionValue(method = {"onHitEntity", "explode"}, require = 2,
            at = @At(value = "INVOKE", target = "Ldev/krutlexik/skyfront/config/SkyfrontConfig;isNearForbiddenZone(III)Z"))
    private boolean svo$quietStrike(boolean forbidden) {
        Entity drone = (Entity) (Object) this;
        return forbidden || WorldProtectionBridge.INSTANCE.shouldCancelExplosion(
                drone.level(), drone.getX(), drone.getY(), drone.getZ());
    }

    @ModifyExpressionValue(method = "explode", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;getEntities(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;)Ljava/util/List;"))
    private List<Entity> svo$protectAtEdge(List<Entity> targets) {
        return targets.stream().filter(entity -> !WorldProtectionBridge.INSTANCE.protectsEntity(entity)).toList();
    }
}
