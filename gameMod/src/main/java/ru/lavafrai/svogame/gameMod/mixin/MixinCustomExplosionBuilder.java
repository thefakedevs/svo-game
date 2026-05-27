package ru.lavafrai.svogame.gameMod.mixin;

import com.atsuishio.superbwarfare.tools.CustomExplosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ru.lavafrai.svogame.gameMod.mode.ActiveModeGuard;
import ru.lavafrai.svogame.gameMod.server.SafezoneUtils;

@Mixin(CustomExplosion.Builder.class)
public abstract class MixinCustomExplosionBuilder {
    @Unique
    private static final Logger svo_game$LOGGER = org.slf4j.LoggerFactory.getLogger("SvoSafezone");

    @Shadow(remap = false) @Final private Level level;
    @Shadow(remap = false) public Vec3 position;

    @Inject(
            method = "explode",
            at = @At("HEAD"),
            cancellable = true,
            remap = false,
            require = 1
    )
    private void onBuild(CallbackInfoReturnable<CustomExplosion> cir) {
        if (!ActiveModeGuard.isCtfActive()) return;
        if (SafezoneUtils.INSTANCE.shouldCancelExplosion(level, position.x, position.y, position.z)) {
            svo_game$LOGGER.info("Cancelled explosion preparation at [{}, {}, {}] in safezone", position.x, position.y, position.z);
            cir.setReturnValue(null);
            cir.cancel();
        } else {
            svo_game$LOGGER.info("Allowed explosion preparation at [{}, {}, {}]", position.x, position.y, position.z);
        }
    }
}


