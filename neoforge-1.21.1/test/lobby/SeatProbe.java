package dev.svocraft.test;

import com.mojang.authlib.GameProfile;
import dev.latvian.mods.kubejs.core.WithPersistentData;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.UUID;

/** Local NeoForge acceptance probe without a client. Never install on a live server. */
@Mod("seatprobe")
public final class SeatProbe {
    private ServerPlayer player;
    private ArmorStand unrelated;
    private Entity seat;
    private int phase;
    private int ticks;

    public SeatProbe() {
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, this::tick);
    }

    private void tick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (++ticks < 20) return;
        try {
            if (!Boolean.getBoolean("svo.seat.probe")) throw new IllegalStateException("Local probe only");
            if (phase == 0) {
                var level = server.overworld();
                var pos = level.getSharedSpawnPos();
                level.getChunk(pos);
                GameProfile profile = new GameProfile(UUID.randomUUID(), "SeatProbe");
                player = new ServerPlayer(server, level, profile, ClientInformation.createDefault());
                player.connection = new ServerGamePacketListenerImpl(server, new Connection(PacketFlow.SERVERBOUND),
                    player, CommonListenerCookie.createInitial(profile, false));
                player.setPos(pos.getX() + .5, pos.getY(), pos.getZ() + .5);
                player.setOnGround(true);
                var command = server.getCommands().getDispatcher().getRoot().getChild("seat");
                check(command != null, "Command registration");
                if (!Boolean.getBoolean("svo.seat.lobby")) {
                    check(!command.canUse(player.createCommandSourceStack()), "Wrong world command hidden");
                    finish(server);
                    return;
                }
                check(command.canUse(player.createCommandSourceStack()), "Lobby player can use command");
                unrelated = new ArmorStand(level, player.getX() + 2, player.getY(), player.getZ());
                check(level.addFreshEntity(unrelated), "Create unrelated stand");
                check(run(server) == 1, "Sit");
                seat = player.getVehicle();
                check(seat instanceof ArmorStand stand && stand.isMarker() && stand.isInvisible() &&
                    stand.isNoGravity() && stand.isInvulnerable(), "Real invisible marker seat");
                check(owned(server) == 1, "Exactly one seat");
                check(run(server) == 1 && player.getVehicle() == null && seat.isRemoved(), "Toggle exits");
                player.setOnGround(true);
                check(run(server) == 0, "Rate limit");
                phase = 1;
                ticks = 0;
            } else if (phase == 1) {
                player.setOnGround(true);
                ((WithPersistentData) player).kjs$getPersistentData().putBoolean("parkour_active", true);
                check(run(server) == 0, "Parkour denied");
                ((WithPersistentData) player).kjs$getPersistentData().putBoolean("parkour_active", false);
                check(run(server) == 1, "Sit after cooldown");
                seat = player.getVehicle();
                player.setShiftKeyDown(true);
                phase = 2;
            } else if (phase == 2) {
                check(player.getVehicle() == null && seat.isRemoved(), "Shift cleanup");
                check(owned(server) == 0 && !unrelated.isRemoved(), "Owned entities only");
                var stale = new ArmorStand(player.serverLevel(), player.getX() + 3, player.getY(), player.getZ());
                stale.addTag("svocraft_lobby_seat_v1");
                ((WithPersistentData) stale).kjs$getPersistentData().putString("svocraft_lobby_seat_owner", UUID.randomUUID().toString());
                check(!player.serverLevel().addFreshEntity(stale), "Stale saved seat denied on join");
                unrelated.discard();
                finish(server);
            }
        } catch (Exception | AssertionError failure) {
            failure.printStackTrace();
            System.out.println("SEAT PROBE FAILED " + failure.getMessage());
            server.halt(false);
        }
    }

    private int run(MinecraftServer server) throws Exception {
        return server.getCommands().getDispatcher().execute("seat", player.createCommandSourceStack());
    }

    private int owned(MinecraftServer server) {
        int count = 0;
        for (Entity entity : server.overworld().getAllEntities()) {
            if (!entity.isRemoved() && entity.getTags().contains("svocraft_lobby_seat_v1")) count++;
        }
        return count;
    }

    private static void check(boolean passed, String label) {
        if (!passed) throw new AssertionError(label);
        System.out.println("SEAT PASS " + label);
    }

    private static void finish(MinecraftServer server) {
        System.out.println("SEAT PROBE DONE");
        server.halt(false);
    }
}
