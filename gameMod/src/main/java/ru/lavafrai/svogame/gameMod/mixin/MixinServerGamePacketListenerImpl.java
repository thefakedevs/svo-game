package ru.lavafrai.svogame.gameMod.mixin;

import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundTeleportToEntityPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.lavafrai.svogame.gameMod.server.GameController;

@Mixin(ServerGamePacketListenerImpl.class)
public abstract class MixinServerGamePacketListenerImpl {
    @Inject(
            method = "handleInteract(Lnet/minecraft/network/protocol/game/ServerboundInteractPacket;)V",
            at = @At("HEAD"),
            cancellable = true,
            require = 0
    )
    private void svoex$cancelExtractionSpectatorInteract(ServerboundInteractPacket packet, CallbackInfo ci) {
        ServerGamePacketListenerImpl self = (ServerGamePacketListenerImpl) (Object) this;
        ServerPlayer player = self.player;

        GameController controller = GameController.Companion.getInstance();
        if (controller != null && controller.shouldCancelExtractionSpectatorInteraction(player)) {
            ci.cancel();
        }
    }

    @Inject(
            method = "handleTeleportToEntityPacket(Lnet/minecraft/network/protocol/game/ServerboundTeleportToEntityPacket;)V",
            at = @At("HEAD"),
            cancellable = true,
            require = 0
    )
    private void svoex$cancelExtractionSpectatorMenuTeleport(ServerboundTeleportToEntityPacket packet, CallbackInfo ci) {
        ServerGamePacketListenerImpl self = (ServerGamePacketListenerImpl) (Object) this;
        ServerPlayer player = self.player;

        GameController controller = GameController.Companion.getInstance();
        if (controller != null && controller.shouldCancelExtractionSpectatorTeleport(player)) {
            ci.cancel();
        }
    }
}
