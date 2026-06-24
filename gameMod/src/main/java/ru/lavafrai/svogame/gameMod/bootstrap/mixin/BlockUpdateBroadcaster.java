package ru.lavafrai.svogame.gameMod.bootstrap.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

public final class BlockUpdateBroadcaster {
    private static final double DISTANCE_SQUARED_LIMIT = 16.0 * 32.0 * 16.0 * 32.0;

    private BlockUpdateBroadcaster() {
    }

    public static void broadcast(Level level, BlockPos pos) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }

        ClientboundBlockUpdatePacket packet = new ClientboundBlockUpdatePacket(level, pos);
        for (ServerPlayer player : serverLevel.players()) {
            if (player.distanceToSqr(pos.getX(), pos.getY(), pos.getZ()) < DISTANCE_SQUARED_LIMIT) {
                player.connection.send(packet);
            }
        }
    }
}
