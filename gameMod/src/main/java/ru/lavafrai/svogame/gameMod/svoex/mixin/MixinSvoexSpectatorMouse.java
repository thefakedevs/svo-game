package ru.lavafrai.svogame.gameMod.svoex.mixin;

import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.lavafrai.svogame.gameMod.svoex.client.SvoexClientSpectatorBridge;

@Mixin(MouseHandler.class)
public abstract class MixinSvoexSpectatorMouse {
    @Inject(method = "onPress(JIII)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void svoex$onPress(long windowPointer, int button, int action, int modifiers, CallbackInfo ci) {
        if (SvoexClientSpectatorBridge.handleMouse(button, action)) ci.cancel();
    }

    @Inject(method = "onScroll(JDD)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void svoex$onScroll(long windowPointer, double xOffset, double yOffset, CallbackInfo ci) {
        if (SvoexClientSpectatorBridge.handleScroll()) ci.cancel();
    }
}
