package ru.lavafrai.svogame.gameMod.svoex.mixin;

import net.minecraft.client.gui.components.spectator.SpectatorGui;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.lavafrai.svogame.gameMod.svoex.client.SvoexClientSpectatorBridge;

@Mixin(SpectatorGui.class)
public abstract class MixinSvoexSpectatorGui {
    @Inject(method = "onHotbarSelected", at = @At("HEAD"), cancellable = true, require = 0)
    private void svoex$blockVanillaSpectatorHotbar(int slot, CallbackInfo ci) {
        if (SvoexClientSpectatorBridge.handleHotbarSelected()) {
            ci.cancel();
        }
    }
}
