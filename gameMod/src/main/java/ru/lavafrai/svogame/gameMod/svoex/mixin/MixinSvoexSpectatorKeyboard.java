package ru.lavafrai.svogame.gameMod.svoex.mixin;

import net.minecraft.client.KeyboardHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.lavafrai.svogame.gameMod.svoex.client.SvoexClientSpectatorBridge;

@Mixin(KeyboardHandler.class)
public abstract class MixinSvoexSpectatorKeyboard {
    @Inject(method = "keyPress(JIIII)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void svoex$keyPress(long windowPointer, int key, int scanCode, int action, int modifiers, CallbackInfo ci) {
        if (SvoexClientSpectatorBridge.handleKey(key, scanCode, action)) ci.cancel();
    }
}
