package ru.lavafrai.svocraft.entry.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.quickplay.QuickPlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.lavafrai.svocraft.entry.EntryScreen;

@Mixin(value = QuickPlay.class, remap = false)
abstract class QuickPlayMixin {
    // All launch targets, including a stale Quick Play world from an old profile,
    // go through the same screen and account checks as a regular start.
    @Inject(method = "connect", at = @At("HEAD"), cancellable = true)
    private static void svoentry$useProfileServer(CallbackInfo ci) {
        ci.cancel();
        Minecraft.getInstance().setScreen(new EntryScreen(true));
    }
}
