package dev.svolobby;

import com.google.gson.*;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.*;
import net.neoforged.neoforge.network.PacketDistributor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static net.minecraft.commands.Commands.literal;
import static dev.svolobby.SvoLobby.*;

final class LobbyServer {
    private static final Gson JSON = new Gson();
    private static final Path ROOT = Path.of("svolobby");
    private static final Path POSITIONS = ROOT.resolve("positions.json");
    private static final Map<UUID, Session> sessions = new HashMap<>();
    private static final byte[] STATUS = "{\"action\":\"STATUS\"}".getBytes(StandardCharsets.UTF_8);
    private static final class Session {
        long nextPoll, nextAction, nextHello;
        volatile boolean open = true;
        volatile Future<?> video;
        void stop() { open = false; if (video != null) video.cancel(true); }
    }

    private static Settings settings;
    private static Station station;
    private static BroadcastFiles files;
    private static ExecutorService workers;
    private static long revision;
    record Settings(String world, int pollTicks, double interactRange, double placementRange, int renderDistance) {
        Settings {
            if (world == null || world.isBlank() || pollTicks < 5 || pollTicks > 100 ||
                !(interactRange >= 1 && interactRange <= 8) || !(placementRange >= 1 && placementRange <= 64) ||
                renderDistance < 8 || renderDistance > 256) throw new IllegalArgumentException("Invalid lobby settings");
        }
    }
    record Layout(long revision, Station station, int pollTicks, double range, int distance, BroadcastFiles.Program program) {}
    static void register() {
        var bus = NeoForge.EVENT_BUS;
        bus.addListener(LobbyServer::commands);
        bus.addListener(LobbyServer::start);
        bus.addListener(LobbyServer::disconnect);
        bus.addListener(LobbyServer::stop);
    }
    private static void start(ServerStartedEvent event) {
        if (!Files.isRegularFile(ROOT.resolve("lobby.json"))) return;
        try {
            var server = event.getServer();
            var config = readSettings(server);
            station = Files.exists(POSITIONS) ? Objects.requireNonNull(JSON.fromJson(Files.readString(POSITIONS), Station.class)) : Station.EMPTY;
            try { files = BroadcastFiles.load(ROOT); }
            catch (Exception e) {
                LOG.warn("Cannot load screen playlist, using SVO ({})", e.getClass().getSimpleName());
                files = BroadcastFiles.load(ROOT.resolve("empty"));
            }
            settings = config;
            workers = Executors.newFixedThreadPool(4, Thread.ofPlatform().daemon().name("lobby-media-", 0).factory());
            revision = System.currentTimeMillis();
            LOG.info("SvoLobby v1 active on {}. {}. Playlist slots: {}", settings.world, station.info(), files.program.playlist().size());
        } catch (Exception e) { LOG.error("SvoLobby disabled. Check lobby.json and positions.json", e); }
    }
    private static Settings readSettings(MinecraftServer server) throws IOException {
        var config = JSON.fromJson(Files.readString(ROOT.resolve("lobby.json")), Settings.class);
        if (!server.isDedicatedServer() || !config.world.equals(server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
            .toAbsolutePath().normalize().getFileName().toString())) throw new IOException("Wrong lobby world");
        return config;
    }
    private static void stop(ServerStoppingEvent event) {
        sessions.values().forEach(Session::stop);
        sessions.clear();
        if (workers != null) workers.shutdownNow();
        workers = null; settings = null; station = null; files = null;
    }
    private static void disconnect(PlayerEvent.PlayerLoggedOutEvent event) {
        var old = sessions.remove(event.getEntity().getUUID());
        if (old != null) old.stop();
    }
    private static void sendLayout(ServerPlayer p) {
        var data = new Layout(revision, station, settings.pollTicks, settings.interactRange, settings.renderDistance, files.program);
        PacketDistributor.sendToPlayer(p, new Device(JSON.toJson(data).getBytes(StandardCharsets.UTF_8)));
    }
    private static void refresh(MinecraftServer server) {
        revision++;
        sessions.values().forEach(Session::stop);
        sessions.clear();
        for (var p : server.getPlayerList().getPlayers()) {
            if (p.connection.hasChannel(Device.TYPE) && p.connection.hasChannel(Bridge.TYPE)) {
                sessions.put(p.getUUID(), new Session());
                sendLayout(p);
                if (!station.empty()) PacketDistributor.sendToPlayer(p, new Bridge(STATUS));
            }
        }
    }

    static void request(ServerPlayer p, byte[] raw) {
        if (settings == null || p.level().dimension() != Level.OVERWORLD || !p.connection.hasChannel(Device.TYPE) ||
            !p.connection.hasChannel(Bridge.TYPE) || p.hasDisconnected()) return;
        var s = sessions.computeIfAbsent(p.getUUID(), k -> new Session());
        long tick = p.level().getGameTime();
        if (tick < s.nextAction && tick < s.nextPoll) return;
        try {
            var json = JsonParser.parseString(new String(raw, StandardCharsets.UTF_8)).getAsJsonObject();
            String action = json.get("action").getAsString();
            if (action.equals("HELLO")) {
                if (tick < s.nextHello) return;
                s.nextHello = tick + 20;
                sendLayout(p);
                if (!station.empty()) PacketDistributor.sendToPlayer(p, new Bridge(STATUS));
                return;
            }
            if (station.empty()) return;
            if (action.equals("VIDEO")) {
                if (station.screen() == null || !station.screen().near(p, settings.renderDistance) ||
                    s.video != null && !s.video.isDone()) return;
                String hash = json.get("hash").getAsString();
                if (!hash.matches("[0-9a-f]{64}")) return;
                var source = files;
                s.video = workers.submit(() -> {
                    try { source.send(hash, p, () -> s.open); }
                    catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
                    catch (IOException ex) { LOG.warn("Unavailable lobby video {}", hash); }
                });
                return;
            }
            if (action.equals("STATUS")) {
                if (tick < s.nextPoll) return;
                s.nextPoll = tick + Math.max(4, settings.pollTicks / 2);
                PacketDistributor.sendToPlayer(p, new Bridge(STATUS));
                return;
            }
            if (tick < s.nextAction || station.radio() == null) return;
            s.nextAction = tick + 3;
            switch (action) {
                case "READY" -> {
                    if (json.get("ready").getAsBoolean() && !station.radio().looking(p, settings.interactRange + .35)) return;
                }
                case "JOIN" -> {
                    if (!station.radio().near(p, settings.interactRange + 1)) return;
                }
                case "VOTE" -> { /* Available from anywhere in the lobby to ready players. */ }
                default -> { return; }
            }
            // Velocity derives identity from this authenticated server connection.
            PacketDistributor.sendToPlayer(p, new Bridge(raw));
        } catch (RuntimeException ignored) { /* discard malformed client input */ }
    }

    private static void commands(RegisterCommandsEvent event) {
        if (!Files.isRegularFile(ROOT.resolve("lobby.json"))) return;
        var root = literal("svolobby").requires(source -> source.hasPermission(2));
        root.then(literal("status").executes(c -> status(c.getSource())));
        root.then(literal("reload").executes(c -> reload(c.getSource())));
        var screen = literal("screen").executes(c -> change(c, false, false, null));
        var resize = literal("screen");
        for (int width : ScreenShape.WIDTHS) {
            screen.then(literal(Integer.toString(width)).executes(c -> change(c, false, false, width)));
            resize.then(literal(Integer.toString(width)).executes(c -> resize(c.getSource(), width)));
        }
        root.then(literal("resize").then(resize));
        root.then(literal("place").then(screen).then(literal("radio").executes(c -> change(c, true, false, null))));
        var remove = literal("remove");
        for (String id : List.of("radio", "screen")) {
            remove.then(literal(id).executes(c -> change(c, id.equals("radio"), true, null)));
        }
        event.getDispatcher().register(root.then(remove));
    }
    private static int status(CommandSourceStack src) {
        if (settings == null) return fail(src, "Лобби выключено. Проверьте конфигурацию.");
        src.sendSuccess(() -> Component.literal(station.info() + "   Клиентов — " + sessions.size() +
            "   Элементов плейлиста — " + files.program.playlist().size()), false);
        return 1;
    }
    private static int fail(CommandSourceStack src, String error) {
        src.sendFailure(Component.literal(error)); return 0;
    }
    private static int resize(CommandSourceStack src, int width) {
        if (settings == null) return status(src);
        if (station.screen() == null) return fail(src, "Сначала установите экран командой /svolobby place screen.");
        return save(src, station.resize(width));
    }
    private static int change(CommandContext<CommandSourceStack> ctx, boolean desk, boolean remove, Integer width) {
        var src = ctx.getSource();
        if (settings == null) return status(src);
        Station.Anchor anchor = null;
        if (!remove) {
            var p = src.getPlayer();
            if (p == null || p.level().dimension() != Level.OVERWORLD) return fail(src, "Укажите место в лобби из игры.");
            var hit = p.pick(settings.placementRange, 1, false);
            if (!(hit instanceof BlockHitResult block) || hit.getType() != HitResult.Type.BLOCK)
                return fail(src, "Наведите прицел на блок в пределах " + settings.placementRange + " м.");
            var face = block.getDirection();
            var pos = block.getBlockPos().relative(face);
            Direction facing = face.getAxis().isHorizontal() ? face : p.getDirection().getOpposite();
            if (!p.level().isInWorldBounds(pos)) return fail(src, "Место вне мира.");
            anchor = Station.at(pos, facing);
        }
        var next = station.change(desk, anchor);
        return save(src, width == null ? next : next.resize(width));
    }
    private static int save(CommandSourceStack src, Station next) {
        if (next.equals(station)) return status(src);
        try {
            Path tmp = Files.createTempFile(ROOT, "positions-", ".tmp");
            try {
                Files.writeString(tmp, new GsonBuilder().setPrettyPrinting().create().toJson(next) + "\n");
                Files.move(tmp, POSITIONS, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally { Files.deleteIfExists(tmp); }
        } catch (IOException ex) { return fail(src, "Не удалось записать позиции. Проверьте права на папку svolobby."); }
        boolean onlySize = Objects.equals(next.radio(), station.radio()) && Objects.equals(next.screen(), station.screen());
        station = next;
        if (onlySize) {
            // Updating a display transform must not cancel an in-flight media transfer.
            revision++;
            for (var player : src.getServer().getPlayerList().getPlayers()) {
                if (sessions.containsKey(player.getUUID())) sendLayout(player);
            }
        } else refresh(src.getServer());
        return status(src);
    }
    private static int reload(CommandSourceStack src) {
        if (settings == null) return status(src);
        try {
            var config = readSettings(src.getServer());
            var server = src.getServer();
            var current = workers;
            src.sendSuccess(() -> Component.literal("Проверяю плейлист…"), false);
            current.execute(() -> {
                try {
                    var updated = BroadcastFiles.load(ROOT);
                    server.execute(() -> {
                        if (current != workers) return;
                        settings = config;
                        files = updated;
                        refresh(server);
                        status(src);
                    });
                } catch (Exception e) {
                    server.execute(() -> fail(src, "Ошибка в screen.json. Сохранён предыдущий плейлист."));
                }
            });
            return 1;
        } catch (Exception e) { return fail(src, "Ошибка в lobby.json. Сохранены предыдущие настройки."); }
    }
}
