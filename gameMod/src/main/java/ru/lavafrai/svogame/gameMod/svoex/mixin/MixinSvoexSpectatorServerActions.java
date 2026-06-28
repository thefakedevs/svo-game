package ru.lavafrai.svogame.gameMod.svoex.mixin;

import net.minecraft.network.protocol.game.ServerboundContainerButtonClickPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket;
import net.minecraft.network.protocol.game.ServerboundSwingPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.lavafrai.svogame.gameMod.svoex.spectator.SvoexSpectatorBridge;

@Mixin(ServerGamePacketListenerImpl.class)
public abstract class MixinSvoexSpectatorServerActions {
    @Unique
    private boolean svoex$blockSpectatorAction() {
        return SvoexSpectatorBridge.shouldBlockServerAction(((ServerGamePacketListenerImpl) (Object) this).getPlayer());
    }

    @Inject(method = "handleUseItem", at = @At("HEAD"), cancellable = true, require = 0)
    private void svoex$blockUseItem(ServerboundUseItemPacket packet, CallbackInfo ci) {
        if (svoex$blockSpectatorAction()) ci.cancel();
    }

    @Inject(method = "handleUseItemOn", at = @At("HEAD"), cancellable = true, require = 0)
    private void svoex$blockUseItemOn(ServerboundUseItemOnPacket packet, CallbackInfo ci) {
        if (svoex$blockSpectatorAction()) ci.cancel();
    }

    @Inject(method = "handleInteract", at = @At("HEAD"), cancellable = true, require = 0)
    private void svoex$blockInteract(ServerboundInteractPacket packet, CallbackInfo ci) {
        if (svoex$blockSpectatorAction()) ci.cancel();
    }

    @Inject(method = "handlePlayerAction", at = @At("HEAD"), cancellable = true, require = 0)
    private void svoex$blockPlayerAction(ServerboundPlayerActionPacket packet, CallbackInfo ci) {
        if (svoex$blockSpectatorAction()) ci.cancel();
    }

    @Inject(method = "handlePlayerCommand", at = @At("HEAD"), cancellable = true, require = 0)
    private void svoex$blockPlayerCommand(ServerboundPlayerCommandPacket packet, CallbackInfo ci) {
        if (svoex$blockSpectatorAction()) ci.cancel();
    }

    @Inject(method = "handleSetCarriedItem", at = @At("HEAD"), cancellable = true, require = 0)
    private void svoex$blockSetCarriedItem(ServerboundSetCarriedItemPacket packet, CallbackInfo ci) {
        if (svoex$blockSpectatorAction()) ci.cancel();
    }

    @Inject(method = "handleContainerClick", at = @At("HEAD"), cancellable = true, require = 0)
    private void svoex$blockContainerClick(ServerboundContainerClickPacket packet, CallbackInfo ci) {
        if (svoex$blockSpectatorAction()) ci.cancel();
    }

    @Inject(method = "handleContainerButtonClick", at = @At("HEAD"), cancellable = true, require = 0)
    private void svoex$blockContainerButton(ServerboundContainerButtonClickPacket packet, CallbackInfo ci) {
        if (svoex$blockSpectatorAction()) ci.cancel();
    }

    @Inject(method = "handleSetCreativeModeSlot", at = @At("HEAD"), cancellable = true, require = 0)
    private void svoex$blockCreativeSlot(ServerboundSetCreativeModeSlotPacket packet, CallbackInfo ci) {
        if (svoex$blockSpectatorAction()) ci.cancel();
    }

    @Inject(method = "handleAnimate", at = @At("HEAD"), cancellable = true, require = 0)
    private void svoex$blockSwing(ServerboundSwingPacket packet, CallbackInfo ci) {
        if (svoex$blockSpectatorAction()) ci.cancel();
    }
}
