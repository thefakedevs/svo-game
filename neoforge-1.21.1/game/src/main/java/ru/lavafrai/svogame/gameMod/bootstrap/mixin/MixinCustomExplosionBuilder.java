package ru.lavafrai.svogame.gameMod.bootstrap.mixin;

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
import ru.lavafrai.svogame.gameMod.bootstrap.WorldProtectionBridge;

@Mixin(value = CustomExplosion.Builder.class, remap = false)
public abstract class MixinCustomExplosionBuilder {
    @Unique
    private static final Logger svo_game$LOGGER = org.slf4j.LoggerFactory.getLogger("SvoSafezone");

    @Shadow(remap = false) @Final private Level level;
    @Shadow(remap = false) private Vec3 position;

    @Inject(
            method = "explode",
            at = @At("HEAD"),
            cancellable = true,
            remap = false,
            require = 1
    )
    private void onBuild(CallbackInfo ci) {
        if (WorldProtectionBridge.INSTANCE.shouldCancelExplosion(level, position.x, position.y, position.z)) {
            svo_game$LOGGER.info("Cancelled explosion preparation at [{}, {}, {}] in safezone", position.x, position.y, position.z);
            ci.cancel();
        } else {
            svo_game$LOGGER.debug("Allowed explosion preparation at [{}, {}, {}]", position.x, position.y, position.z);
        }
    }
}

