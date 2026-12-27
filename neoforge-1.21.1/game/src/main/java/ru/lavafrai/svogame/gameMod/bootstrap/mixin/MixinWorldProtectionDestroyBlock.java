package ru.lavafrai.svogame.gameMod.bootstrap.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import javax.annotation.Nullable;
import ru.lavafrai.svogame.gameMod.bootstrap.WorldProtectionBridge;
import ru.lavafrai.svogame.gameMod.bootstrap.BlockUpdateBroadcaster;

@Mixin(Level.class)
public abstract class MixinWorldProtectionDestroyBlock {
    @Unique
    private static final Logger svo_game$LOGGER = org.slf4j.LoggerFactory.getLogger("SvoSafezone");

    @Inject(
            method = "destroyBlock(Lnet/minecraft/core/BlockPos;ZLnet/minecraft/world/entity/Entity;I)Z",
            at = @At("HEAD"),
            cancellable = true,
            require = 1
    )
    private void svo_game$cancelProtectedDestroyBlock(
            BlockPos pos,
            boolean dropBlock,
            @Nullable Entity entity,
            int recursionLeft,
            CallbackInfoReturnable<Boolean> cir
    ) {
        Level level = (Level) (Object) this;
        if (level.isClientSide() || !WorldProtectionBridge.INSTANCE.shouldCancelBlockChange(
                level, pos.getX(), pos.getY(), pos.getZ(), entity
        )) {
            return;
        }

        if (entity != null) {
            svo_game$LOGGER.debug(
                    "Blocked destroyBlock at [{}, {}, {}] by {} canceled",
                    pos.getX(), pos.getY(), pos.getZ(), entity.getType()
            );
        } else {
            svo_game$LOGGER.debug(
                    "Blocked destroyBlock at [{}, {}, {}] (no entity) canceled",
                    pos.getX(), pos.getY(), pos.getZ()
            );
        }

        BlockUpdateBroadcaster.broadcast(level, pos);
        cir.setReturnValue(false);
        cir.cancel();
    }
}
