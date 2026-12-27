package dev.svocraft.test.respawn;

import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;

import java.nio.file.Files;
import java.nio.file.Path;

/** Observe only the two decoded vanilla packet types on our disposable localhost test client. */
@Mod(value = "svospawnprobe", dist = Dist.CLIENT)
public final class RespawnProbe {
    private boolean ready;
    private boolean started;
    private int ticks;

    public RespawnProbe() {
        if (!Boolean.getBoolean("svo.respawn.probe")) throw new AssertionError("Test-only probe");
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, this::screen);
        NeoForge.EVENT_BUS.addListener(this::tick);
    }

    private void screen(ScreenEvent.Opening event) {
        var screen = event.getNewScreen();
        if (screen != null && screen.getClass().getName().equals("ru.lavafrai.svocraft.entry.EntryScreen")) {
            // Replace the public launcher menu in this disposable client only.
            event.setNewScreen(new Screen(Component.literal("Loopback respawn check")) {
                @Override public void tick() {
                    if (started || minecraft.getOverlay() != null) return;
                    started = true;
                    String address = System.getProperty("svo.respawn.address", "");
                    if (!address.matches("127[.]0[.]0[.]1:[0-9]{1,5}")) throw new AssertionError("Localhost only");
                    var target = new ServerData("Loopback", address, ServerData.Type.OTHER);
                    ConnectScreen.startConnecting(this, minecraft, ServerAddress.parseString(address), target, false, null);
                }
            });
        }
    }

    private void tick(ClientTickEvent.Post event) {
        Minecraft client = Minecraft.getInstance();
        if (++ticks % 10 == 0 && Files.exists(Path.of("finish"))) {
            client.stop();
            return;
        }
        if (ready || client.player == null || client.getConnection() == null) return;
        var server = client.getCurrentServer();
        if (server == null || !server.ip.equals(System.getProperty("svo.respawn.address"))
                || !server.ip.startsWith("127.0.0.1:")) throw new AssertionError("Localhost test only");
        var pipeline = client.getConnection().getConnection().channel().pipeline();
        pipeline.addBefore("packet_handler", "svo_respawn_trace", new ChannelInboundHandlerAdapter() {
            @Override
            public void channelRead(ChannelHandlerContext context, Object message) throws Exception {
                if (message instanceof ClientboundRespawnPacket packet) {
                    System.out.println("SPAWN_TRACE RESET " + packet.commonPlayerSpawnInfo().dimension().location());
                } else if (message instanceof ClientboundPlayerPositionPacket pos) {
                    System.out.println("SPAWN_TRACE POS " + pos.getX() + " " + pos.getY() + " " + pos.getZ());
                }
                super.channelRead(context, message);
            }
        });
        ready = true;
        System.out.println("SPAWN_TRACE READY");
    }
}
