package dev.svocraft.testflames;

import com.mojang.blaze3d.pipeline.RenderTarget;
import dev.krutlexik.skyfront.detector.client.DetectorClient;
import dev.krutlexik.skyfront.detector.client.FeedRenderer;
import dev.krutlexik.skyfront.drone.client.render.IrisCompat;
import dev.krutlexik.skyfront.drone.entity.DroneEntity;
import dev.krutlexik.skyfront.drone.registry.DroneEntities;
import dev.krutlexik.skyfront.drone.registry.DroneItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.io.File;
import java.util.UUID;

/** Offline demo only. A simulated second pilot sends contacts through Skyfront's real tracker. */
final class DetectorProbe {
    private final UUID pilot = UUID.randomUUID();
    private final int offset = Boolean.getBoolean("svo.detectorDistant") ? 160 : 0;
    private final boolean thermal = Boolean.getBoolean("svo.detectorThermal");
    private final boolean molniya = Boolean.getBoolean("svo.detectorMolniya");
    private volatile boolean started;
    private volatile int ticks;
    private int shot;
    private DroneEntity drone;
    private static final String[] STAGES = {"idle", "linked", "moved", "lost", "restored"};
    private static final int[] SAMPLE_AT = {60, 170, 245, 308, 417};

    DetectorProbe() {
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, this::title);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, this::server);
        NeoForge.EVENT_BUS.addListener(this::client);
    }

    private void title(ScreenEvent.Opening event) {
        if (!started && Minecraft.getInstance().isDemo() && event.getNewScreen() != null
                && event.getNewScreen().getClass().getName().equals("ru.lavafrai.svocraft.entry.EntryScreen"))
            event.setNewScreen(new TitleScreen());
    }

    private void server(ServerTickEvent.Post event) {
        if (!started || event.getServer().isDedicatedServer()) return;
        ServerPlayer player = event.getServer().getPlayerList().getPlayerByName("SvoPackDemo");
        if (player == null) return;
        int tick = ++ticks;
        var level = player.serverLevel();
        if (tick == 20) {
            player.connection.teleport(.5, -60, .5, 180f, 16f);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(DroneItems.DRONE_DETECTOR.get()));
            level.setDayTime(3000);
            if (offset > 0) {
                for (int x = -2; x <= 1; x++) for (int z = 10; z <= 11; z++)
                    level.setChunkForced(x, z, true);
            }
            for (int x = -17; x <= 17; x++) {
                var block = x < -5 ? Blocks.BLUE_CONCRETE : x < 5 ? Blocks.WHITE_CONCRETE : Blocks.RED_CONCRETE;
                for (int y = -60; y <= -42; y++) {
                    level.setBlockAndUpdate(new BlockPos(x, y, 26 + offset), block.defaultBlockState());
                }
            }
        }
        if (tick == 80 || tick == 325) {
            if (thermal) drone = DroneEntities.THERMAL_INTERCEPTOR_DRONE.get().create(level);
            else if (molniya) drone = DroneEntities.MOLNIYA_DRONE.get().create(level);
            else drone = DroneEntities.FPV_DRONE.get().create(level);
            drone.moveTo(-6, -55, 14 + offset, 0, 0);
            if (!level.addFreshEntity(drone)) throw new AssertionError("Drone spawn");
        }
        if (tick == 260) {
            drone.setController(null);
            drone.discard();
            drone = null;
        }
        if (drone != null) {
            if (drone.isRemoved()) throw new AssertionError("Lost test drone at tick " + tick);
            drone.setPos(tick < 180 || tick >= 325 ? -6 : 6, -55, 14 + offset);
            drone.setDeltaMovement(Vec3.ZERO);
            if (!drone.isControlled()) drone.setController(pilot);
            if (thermal) drone.setThermalCamera(true);
        }
    }

    private void client(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (!mc.isDemo()) return;
        if (!started && mc.screen instanceof TitleScreen && mc.getOverlay() == null) {
            started = true;
            mc.createWorldOpenFlows().createFreshLevel("Detector-" + System.currentTimeMillis(),
                    MinecraftServer.DEMO_SETTINGS, new WorldOptions(42L, false, false),
                    reg -> reg.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT)
                            .createWorldDimensions(), mc.screen);
            return;
        }
        if (!started || mc.player == null || !mc.hasSingleplayerServer() || shot >= STAGES.length) return;
        if (mc.screen != null && mc.screen.getClass().getSimpleName().equals("DemoIntroScreen")) mc.setScreen(null);
        if (ticks < SAMPLE_AT[shot]) return;
        String stage = STAGES[shot++];
        try {
            var camera = DetectorClient.class.getDeclaredMethod("camera", float.class);
            camera.setAccessible(true);
            var target = FeedRenderer.class.getDeclaredField("target");
            target.setAccessible(true);
            boolean linked = camera.invoke(null, 1f) != null;
            boolean shader = IrisCompat.shaderPackInUse();
            var heat = DetectorClient.class.getDeclaredMethod("receivedThermal");
            heat.setAccessible(true);
            boolean heatReceived = (boolean) heat.invoke(null);
            System.out.printf("DETECTOR %s tick=%d shader=%s camera=%s ready=%s thermal=%s offset=%d%n",
                    stage, ticks, shader, linked, FeedRenderer.hasPicture(), heatReceived, offset);
            if (shader != Boolean.getBoolean("svo.shaderExpected") || !DetectorClient.holding()
                    || !FeedRenderer.hasPicture()) throw new AssertionError("Invalid fixture " + stage);
            try (var image = Screenshot.takeScreenshot((RenderTarget) target.get(null))) {
                image.writeToFile(new File("feed-" + stage + ".png"));
            }
            try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
                image.writeToFile(new File("detector-" + stage + ".png"));
            }
            boolean expected = !stage.equals("idle") && !stage.equals("lost");
            if (linked != expected || (linked && thermal != heatReceived))
                throw new AssertionError("Wrong link state " + stage);
        } catch (Exception ex) {
            throw new IllegalStateException(stage, ex);
        }
        if (shot == STAGES.length) {
            System.out.println("DETECTOR DONE");
            mc.stop();
        }
    }
}
