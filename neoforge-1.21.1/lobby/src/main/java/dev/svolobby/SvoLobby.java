package dev.svolobby;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import dev.svolobby.art.PictureWire;
import java.util.function.Function;

/** No registry entries, world generation or required game-server channels. */
@Mod("svolobby")
public final class SvoLobby {
    static final Logger LOG = LoggerFactory.getLogger("svolobby");
    static final int CHUNK = 24 * 1024;
    interface ClientSink {
        void layout(byte[] data);
        void state(byte[] data);
        void picture(byte[] data);
    }
    static ClientSink client;

    public SvoLobby(IEventBus mod) {
        mod.addListener(SvoLobby::register);
        if (FMLEnvironment.dist.isClient()) client = new LobbyClient();
        else LobbyServer.register();
    }

    interface Raw extends CustomPacketPayload { byte[] data(); }
    record Request(byte[] data) implements Raw {
        static final Type<Request> TYPE = new Type<>(ResourceLocation.parse("svolobby:request"));
        public Type<Request> type() { return TYPE; }
    }
    record Device(byte[] data) implements Raw {
        static final Type<Device> TYPE = new Type<>(ResourceLocation.parse("svolobby:device"));
        public Type<Device> type() { return TYPE; }
    }
    record Bridge(byte[] data) implements Raw {
        static final Type<Bridge> TYPE = new Type<>(ResourceLocation.parse("svolobby:bridge"));
        public Type<Bridge> type() { return TYPE; }
    }
    record Poster(byte[] data) implements Raw {
        static final Type<Poster> TYPE = new Type<>(ResourceLocation.parse(PictureWire.CHANNEL));
        public Type<Poster> type() { return TYPE; }
    }
    private static <T extends Raw> StreamCodec<RegistryFriendlyByteBuf, T> bytes(int max, Function<byte[], T> factory) {
        return StreamCodec.of((buf, value) -> buf.writeBytes(value.data()), buf -> {
            int length = buf.readableBytes();
            if (length < 1 || length > max) throw new IllegalArgumentException("Invalid lobby payload size");
            byte[] data = new byte[length];
            buf.readBytes(data);
            return factory.apply(data);
        });
    }
    private static void register(RegisterPayloadHandlersEvent event) {
        var channels = event.registrar("1").optional();
        channels.playToServer(Request.TYPE, bytes(1024, Request::new), (msg, ctx) -> {
            if (ctx.player() instanceof ServerPlayer player && client == null) LobbyServer.request(player, msg.data());
        });
        channels.playToClient(Device.TYPE, bytes(CHUNK + 512, Device::new), (msg, ctx) -> {
            if (client != null) client.layout(msg.data());
        });
        channels.playToClient(Bridge.TYPE, bytes(131072, Bridge::new), (msg, ctx) -> {
            if (client != null) client.state(msg.data());
        });
        channels.playBidirectional(Poster.TYPE, bytes(PictureWire.MAX_PACKET, Poster::new), (msg, ctx) -> {
            if (ctx.flow() == PacketFlow.CLIENTBOUND && client != null) client.picture(msg.data());
        });
    }
}
