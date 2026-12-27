package ru.lavafrai.svocraft.entryprobe.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.TransferState;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.lavafrai.svocraft.entryprobe.EntryProbe;

@Mixin(value = ConnectScreen.class, remap = false)
abstract class ConnectProbe {
    @Inject(method = "startConnecting", at = @At("HEAD"), cancellable = true)
    private static void entryprobe$capture(Screen parent, Minecraft mc, ServerAddress address, ServerData data,
                                            boolean quick, TransferState transfer, CallbackInfo ci) {
        ci.cancel();
        EntryProbe.observe(parent, mc, address, data);
    }
}
