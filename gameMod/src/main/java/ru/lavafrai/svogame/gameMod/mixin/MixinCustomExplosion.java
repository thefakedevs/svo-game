package ru.lavafrai.svogame.gameMod.mixin;

import com.atsuishio.superbwarfare.tools.CustomExplosion;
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

@Mixin(CustomExplosion.class)
public abstract class MixinCustomExplosion {
    @Unique
    private static final Logger svo_game$LOGGER = org.slf4j.LoggerFactory.getLogger("SvoSafezone");

    @Shadow(remap = false) @Final private Level level;
    @Shadow(remap = false) @Final private double x;
    @Shadow(remap = false) @Final private double y;
    @Shadow(remap = false) @Final private double z;

    @Inject(
            method = "explode",
            at = @At("HEAD"),
            cancellable = true,
            require = 1
    )
    private void onExplode(CallbackInfo ci) {
        if (!ActiveModeGuard.isCtfActive()) return;
        if (SafezoneUtils.INSTANCE.shouldCancelExplosion(level, x, y, z)) {
            svo_game$LOGGER.info("Cancelled explosion at [{}, {}, {}] in safezone", x, y, z);
            ci.cancel();
        } else {
            svo_game$LOGGER.info("Allowed explosion at [{}, {}, {}]", x, y, z);
        }
    }
}

