package ru.lavafrai.svocraft.entry.mixin;

import net.neoforged.neoforge.server.ServerLifecycleHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Suppression Mod 1.2.0 subscribes its server broadcast to config reloads on both
 * sides. NeoForge also fires Reloading when a remote config arrives. Leave the
 * config and the incoming settings packet alone, skip only the invalid broadcast.
 */
@Pseudo
@Mixin(targets = "ru.liko.suppressionmod.ServerSuppressionListener", remap = false)
abstract class SuppressionConfigMixin {
    @Inject(method = "onConfigReload(Lnet/neoforged/fml/event/config/ModConfigEvent$Reloading;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private static void svoentry$onlyBroadcastFromServer(CallbackInfo ci) {
        if (ServerLifecycleHooks.getCurrentServer() == null) ci.cancel();
    }
}
