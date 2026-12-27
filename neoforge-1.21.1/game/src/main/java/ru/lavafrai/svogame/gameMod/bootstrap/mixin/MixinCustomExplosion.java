package ru.lavafrai.svogame.gameMod.bootstrap.mixin;

import com.atsuishio.superbwarfare.tools.CustomExplosion;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.lavafrai.svogame.gameMod.bootstrap.WorldProtectionBridge;
import ru.lavafrai.svogame.gameMod.shared.modes.ActiveModeGuard;

import java.util.Collection;

@Mixin(value = CustomExplosion.class, remap = false)
public abstract class MixinCustomExplosion {
    @Unique
    private static final Logger svo_game$LOGGER = org.slf4j.LoggerFactory.getLogger("SvoSafezone");

    @Shadow(remap = false) @Final private Level level;
    @Shadow(remap = false) @Final private double x;
    @Shadow(remap = false) @Final private double y;
    @Shadow(remap = false) @Final private double z;

    // SBW processes some batches before Detonate and others on later ticks.
    // The final batch may be an immutable Stream.toList(), so never edit it in place.
    @ModifyVariable(method = "processBlockList", at = @At("HEAD"), argsOnly = true, ordinal = 0, require = 1)
    private Collection<? extends BlockPos> svo$filterProtectedBlocks(Collection<? extends BlockPos> blocks) {
        if (blocks.isEmpty() || level.isClientSide() || !ActiveModeGuard.usesWorldProtection()) return blocks;
        return blocks.stream().filter(pos -> !WorldProtectionBridge.INSTANCE.shouldCancelBlockChange(
                level, pos.getX(), pos.getY(), pos.getZ()
        )).toList();
    }

    @Inject(
            method = "explode",
            at = @At("HEAD"),
            cancellable = true,
            require = 1
    )
    private void onExplode(CallbackInfo ci) {
        if (WorldProtectionBridge.INSTANCE.shouldCancelExplosion(level, x, y, z)) {
            svo_game$LOGGER.info("Cancelled explosion at [{}, {}, {}] in safezone", x, y, z);
            ci.cancel();
        } else {
            svo_game$LOGGER.debug("Allowed explosion at [{}, {}, {}]", x, y, z);
        }
    }
}
