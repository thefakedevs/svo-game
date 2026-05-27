package ru.lavafrai.svogame.gameMod.mixin;

import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.lavafrai.svogame.gameMod.mode.ActiveModeGuard;
import ru.lavafrai.svogame.gameMod.server.SafezoneUtils;

@Mixin(Explosion.class)
public abstract class MixinExplosion {
    @Unique
    private static final Logger svo_game$LOGGER = org.slf4j.LoggerFactory.getLogger("SvoSafezone");

    @Inject(method = "explode", at = @At("HEAD"), cancellable = true)
    private void onExplode(CallbackInfo ci) {
        if (!ActiveModeGuard.isCtfActive()) return;
        ExplosionAccessor acc = (ExplosionAccessor) this;
        if (SafezoneUtils.INSTANCE.shouldCancelExplosion(acc.getLevel(), acc.getX(), acc.getY(), acc.getZ())) {
            ci.cancel();
        }
    }
}

