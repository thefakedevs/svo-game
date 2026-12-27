package ru.lavafrai.svocraft.entry.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientConfigurationPacketListenerImpl;
import net.minecraft.network.protocol.configuration.ClientConfigurationPacketListener;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = ClientConfigurationPacketListenerImpl.class, remap = false)
abstract class ConfigurationQueryMixin {
    // On a proxy transfer, handleConfigurationStart sends the acknowledgement before
    // installing the outbound CONFIGURATION codec. Netty can receive the next server's
    // query inside that gap. Keep NeoForge's connection-type update synchronous and
    // enqueue only its reply behind the current client-thread protocol switch.
    @Redirect(
            method = "handleCustomPayload(Lnet/minecraft/network/protocol/common/ClientboundCustomPayloadPacket;)V",
            at = @At(value = "INVOKE", target = "Lnet/neoforged/neoforge/network/registration/NetworkRegistry;"
                    + "onNetworkQuery(Lnet/minecraft/network/protocol/configuration/ClientConfigurationPacketListener;)V"))
    private void svoentry$answerAfterProtocolSwitch(ClientConfigurationPacketListener listener) {
        Minecraft.getInstance().execute(() -> {
            var connection = listener.getConnection();
            if (connection.isConnected() && connection.getPacketListener() == listener) {
                NetworkRegistry.onNetworkQuery(listener);
            }
        });
    }
}
