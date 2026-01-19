package ru.lavafrai.svogame.gameMod.mixin;

import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.lavafrai.svogame.gameMod.server.SafezoneUtils;

@Mixin(Explosion.class)
public abstract class MixinExplosion {
    private Logger LOGGER = SafezoneUtils.INSTANCE.getLogger();
    @Shadow @Final private Level level;
    @Shadow @Final private double x;
    @Shadow @Final private double y;
    @Shadow @Final private double z;

    @Inject(
        method = "explode",
        at = @At("HEAD"),
        cancellable = true,
        require = 1
    )
    private void onExplode(CallbackInfo ci) {
        if (SafezoneUtils.INSTANCE.shouldCancelExplosion(level, x, y, z)) {
            LOGGER.info("Cancelled explosion at [{}, {}, {}] in safezone", x, y, z);
            ci.cancel();
        } else {
            LOGGER.info("Allowed explosion at [{}, {}, {}]", x, y, z);
        }
    }
}

