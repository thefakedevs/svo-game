package ru.lavafrai.svogame.gameMod.ctf.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ru.lavafrai.svogame.gameMod.bootstrap.BlockUpdateBroadcaster;
import ru.lavafrai.svogame.gameMod.ctf.CtfBlockProtectionBridge;

import javax.annotation.Nullable;

@Mixin(Level.class)
public abstract class MixinCtfDestroyBlock {
    @Inject(
            method = "destroyBlock(Lnet/minecraft/core/BlockPos;ZLnet/minecraft/world/entity/Entity;I)Z",
            at = @At("HEAD"),
            cancellable = true,
            require = 0
    )
    private void svo_game$cancelCtfDestroyBlock(
            BlockPos pos,
            boolean dropBlock,
            @Nullable Entity entity,
            int recursionLeft,
            CallbackInfoReturnable<Boolean> cir
    ) {
        Level level = (Level) (Object) this;
        if (level.isClientSide() || !CtfBlockProtectionBridge.shouldCancelDestroy(level, pos)) {
            return;
        }

        BlockUpdateBroadcaster.broadcast(level, pos);
        cir.setReturnValue(false);
        cir.cancel();
    }
}
