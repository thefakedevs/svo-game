package ru.lavafrai.svocraft.observe;

import com.mojang.brigadier.Command;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Server-only event adapter. No network payloads, exported services or client dependencies. */
@Mod(value = "svoobserve", dist = Dist.DEDICATED_SERVER)
public final class SvoObserve {
    private static final Logger LOG = LoggerFactory.getLogger("svoobserve");
    private PerformanceMonitor monitor;
    private ScheduledExecutorService clock;
    private long started, lastSample;
    private int[] pings = new int[64];

    public SvoObserve() {
        NeoForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent
    public void start(ServerStartedEvent event) {
        long now = System.nanoTime();
        lastSample = now - TickWindow.SECOND;
        var target = new PerformanceMonitor(now);
        monitor = target;
        clock = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("svo-observe-watchdog").factory());
        clock.scheduleWithFixedDelay(() -> {
            long sampled = System.nanoTime();
            emit(target.poll(sampled));
            emit(target.periodic(sampled));
        }, 1, 1, TimeUnit.SECONDS);
        LOG.info("SVO_OBSERVE event=start report_s=300 slow_ms=250 stall_s=5");
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void beforeTick(ServerTickEvent.Pre event) {
        started = System.nanoTime();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void afterTick(ServerTickEvent.Post event) {
        if (monitor == null) return;
        long now = System.nanoTime();
        var server = event.getServer();
        var rate = server.tickRateManager();
        if (now - lastSample >= TickWindow.SECOND) sample(server, now);
        emit(monitor.completed(now, now - started, server.getPlayerCount(),
            server.isPaused() || rate.isFrozen() || rate.isSprinting(), rate.tickrate()));
    }

    private void sample(MinecraftServer server, long now) {
        var players = server.getPlayerList().getPlayers();
        if (players.size() > pings.length) pings = new int[players.size()];
        int size = 0;
        for (var player : players) {
            if (player.connection == null) continue;
            int ms = player.connection.latency();
            if (ms >= 0) pings[size++] = ms;
        }
        monitor.vitals(pings, size);
        lastSample = now;
    }

    @SubscribeEvent
    public void join(PlayerEvent.PlayerLoggedInEvent event) {
        if (monitor != null && event.getEntity() instanceof ServerPlayer player) {
            monitor.joined(System.nanoTime(), player.serverLevel().getServer().getPlayerCount());
        }
    }

    @SubscribeEvent
    public void leave(PlayerEvent.PlayerLoggedOutEvent event) {
        if (monitor == null || !(event.getEntity() instanceof ServerPlayer player)) return;
        var server = player.serverLevel().getServer();
        if (!server.isRunning()) return;
        // NeoForge fires PlayerLoggedOutEvent before PlayerList.remove removes the player.
        // Never log arbitrary kick text, exception messages, remote addresses or UUIDs.
        var details = player.connection == null ? null : player.connection.getConnection().getDisconnectionDetails();
        var kind = details == null ? Disconnects.Kind.PEER :
            details.reason().getContents() instanceof TranslatableContents reason ?
                Disconnects.classify(reason.getKey()) : Disconnects.Kind.OTHER;
        emit(monitor.departed(System.nanoTime(), server.getPlayerCount(), kind));
    }

    @SubscribeEvent
    public void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("svoperf")
            .requires(SvoObserve::console)
            .executes(context -> {
                var source = context.getSource();
                // Brigadier may parse "execute as ..." with the original console context.
                if (monitor == null || !console(source)) return 0;
                long now = System.nanoTime();
                sample(source.getServer(), now);
                var report = monitor.snapshot(now);
                source.sendSuccess(() -> Component.literal(report.message()), false);
                return Command.SINGLE_SUCCESS;
            }));
    }

    private static boolean console(CommandSourceStack source) {
        return source.source == source.getServer() && source.getEntity() == null;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void stop(ServerStoppingEvent event) {
        if (monitor == null) return;
        clock.shutdownNow();
        emit(monitor.close(System.nanoTime()));
        monitor = null;
        clock = null;
    }

    private static void emit(PerformanceMonitor.Notice report) {
        if (report == null) return;
        if (report.warning()) LOG.warn("{}", report.message());
        else LOG.info("{}", report.message());
    }
}
