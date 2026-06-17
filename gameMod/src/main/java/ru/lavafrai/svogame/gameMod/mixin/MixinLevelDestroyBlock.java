package ru.lavafrai.svogame.gameMod.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ru.lavafrai.svogame.gameMod.mode.ActiveModeGuard;
import ru.lavafrai.svogame.gameMod.server.FlagStandProtection;
import ru.lavafrai.svogame.gameMod.server.SafezoneUtils;

import javax.annotation.Nullable;

@Mixin(Level.class)
public abstract class MixinLevelDestroyBlock {
    @Unique
    private static final Logger svo_game$LOGGER = org.slf4j.LoggerFactory.getLogger("SvoSafezone");

    @Inject(
            method = "destroyBlock(Lnet/minecraft/core/BlockPos;ZLnet/minecraft/world/entity/Entity;I)Z",
            at = @At("HEAD"),
            cancellable = true,
            require = 0
    )
    private void svo$cancelDestroyBlock(
            BlockPos pos,
            boolean dropBlock,
            @Nullable Entity entity,
            int recursionLeft,
            CallbackInfoReturnable<Boolean> cir
    ) {
        svo_game$cancelDestroyBlock(pos, entity, cir);
    }

    @Unique
    private void svo_game$cancelDestroyBlock(
            BlockPos pos,
            @Nullable Entity entity,
            CallbackInfoReturnable<Boolean> cir
    ) {
        Level level = (Level) (Object) this;
        if (level.isClientSide()) {
            return;
        }

        if (FlagStandProtection.shouldCancelDestroy(level, pos)) {
            if (level instanceof ServerLevel serverLevel) {
                ClientboundBlockUpdatePacket packet = new ClientboundBlockUpdatePacket(level, pos);
                double distSqrLimit = (16 * 32 * 16 * 32); // 32 chunks distance squared

                for (ServerPlayer player : serverLevel.players()) {
                    if (player.distanceToSqr(pos.getX(), pos.getY(), pos.getZ()) < distSqrLimit) {
                        player.connection.send(packet);
                    }
                }
            }

            cir.setReturnValue(false);
            cir.cancel();
            return;
        }

        if (SafezoneUtils.INSTANCE.shouldCancelBlockChange(
                level,
                pos.getX(),
                pos.getY(),
                pos.getZ(),
                entity
        )) {
            if (entity != null) {
                svo_game$LOGGER.info(
                        "Blocked destroyBlock at [{}, {}, {}] by {} canceled",
                        pos.getX(), pos.getY(), pos.getZ(),
                        entity.getType().toString()
                );
            } else {
                svo_game$LOGGER.info(
                        "Blocked destroyBlock at [{}, {}, {}] (no entity) canceled",
                        pos.getX(), pos.getY(), pos.getZ()
                );
            }

            if (level instanceof ServerLevel serverLevel) {
                ClientboundBlockUpdatePacket packet = new ClientboundBlockUpdatePacket(level, pos);
                double distSqrLimit = (16 * 32 * 16 * 32); // 32 chunks distance squared

                for (ServerPlayer player : serverLevel.players()) {
                    if (player.distanceToSqr(pos.getX(), pos.getY(), pos.getZ()) < distSqrLimit) {
                        player.connection.send(packet);
                    }
                }
            }

            cir.setReturnValue(false);
            cir.cancel();
        }
    }
}
