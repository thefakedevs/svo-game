// SPDX-License-Identifier: GPL-3.0-only
package dev.svocraft.test;

import com.atsuishio.superbwarfare.init.ModEntities;
import com.atsuishio.superbwarfare.tools.CustomExplosion;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import software.bernie.geckolib.animatable.GeoEntity;
import software.bernie.geckolib.event.GeoRenderEvent;
import tech.mcsp.mcsp.entity.Tos1aEntity;
import tech.mcsp.mcsp.entity.Tos1aGreenEntity;
import tech.mcsp.mcsp.entity.Tos1aTricolorEntity;

@Mod("svotestmcsp")
public final class TosRenderTest {
    private final String scenario = System.getProperty("svo.mcsp.test", "");
    private final boolean reload = scenario.equals("reload");
    private final FleetRenderTest fleet = scenario.equals("fleet") ? new FleetRenderTest() : null;
    private volatile boolean started;
    private volatile int serverTicks;
    private final List<Tos1aEntity> targets = new ArrayList<>();
    private int green, tricolor;
    private Object greenCache, tricolorCache;

    public TosRenderTest() {
        if (!reload && fleet == null && !scenario.equals("spawn")) return;
        NeoForge.EVENT_BUS.addListener(this::client);
        NeoForge.EVENT_BUS.addListener(this::server);
        NeoForge.EVENT_BUS.addListener(this::rendered);
    }

    private void rendered(GeoRenderEvent.Entity.Post event) {
        var entity = event.getEntity();
        if (fleet != null) {
            fleet.rendered(entity);
            return;
        }
        if (entity instanceof Tos1aGreenEntity) {
            greenCache = ((GeoEntity)entity).getAnimatableInstanceCache();
            green++;
        } else if (entity instanceof Tos1aTricolorEntity) {
            tricolorCache = ((GeoEntity)entity).getAnimatableInstanceCache();
            tricolor++;
        }
    }

    private void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (!mc.isDemo()) return;
        if (!started && mc.screen instanceof TitleScreen && mc.getOverlay() == null) {
            String world = System.getProperty("svo.mcsp.world");
            if (!world.matches("McspTest-[0-9]+")) throw new AssertionError("Expected disposable save");
            started = true;
            System.out.println("MCSP DEMO " + scenario + " " + world);
            if (reload) {
                mc.createWorldOpenFlows().openWorld(world, () -> { throw new AssertionError("Open failed"); });
            } else {
                mc.createWorldOpenFlows().createFreshLevel(world, MinecraftServer.DEMO_SETTINGS,
                        new WorldOptions(42L, false, false),
                        registries -> registries.registryOrThrow(Registries.WORLD_PRESET)
                                .getOrThrow(WorldPresets.FLAT).createWorldDimensions(), mc.screen);
            }
            return;
        }
        if (!started || !mc.hasSingleplayerServer() || mc.player == null || mc.level == null) return;
        if (mc.screen != null && mc.screen.getClass().getSimpleName().equals("DemoIntroScreen")) mc.setScreen(null);
        mc.getToasts().clear();
        if (fleet != null) {
            if (serverTicks > 1800 || mc.player.isDeadOrDying()) throw new AssertionError("Fleet test interrupted");
            if (mc.screen == null && mc.getOverlay() == null) fleet.client(mc, serverTicks);
            return;
        }
        if (serverTicks > 500) throw new AssertionError("Render timeout: " + green + "/" + tricolor);
        if (serverTicks < 110 || green < 30 || (!reload && tricolor < 30) || mc.screen != null || mc.getOverlay() != null) return;
        if (greenCache == null || (!reload && (tricolorCache == null || tricolorCache == greenCache)))
            throw new AssertionError("Expected independent per-vehicle animation caches");
        try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            image.writeToFile(Path.of(scenario + ".png"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        System.out.println("MCSP DONE " + scenario + " serverTicks=" + serverTicks + " green=" + green + " tricolor=" + tricolor);
        mc.stop();
    }

    private void server(PlayerTickEvent.Post event) {
        if (!started || !(event.getEntity() instanceof ServerPlayer p) || p.server.isDedicatedServer()
                || !p.getGameProfile().getName().equals("SvoPackDemo")) return;
        int tick = ++serverTicks;
        if (reload) {
            // In the copied crash world, look towards the existing TOS. Never add a replacement.
            if (tick == 1) p.connection.teleport(13.9, 70, 1075.36, 113, 1);
            return;
        }
        if (tick == 1) {
            p.server.setDifficulty(Difficulty.PEACEFUL, true);
            p.connection.teleport(.5, -60, .5, 0, 0);
        }
        if (fleet != null) {
            fleet.server(p.serverLevel(), tick);
            return;
        }
        if (tick == 12) {
            var level = p.serverLevel();
            level.setDayTime(6000);
            for (String variant : new String[] {"green", "tricolor"}) {
                var id = ResourceLocation.parse("mcsp:tos_1a_" + variant);
                var entity = BuiltInRegistries.ENTITY_TYPE.get(id).create(level);
                if (!(entity instanceof Tos1aEntity tos)) throw new AssertionError(id);
                entity.moveTo(variant.equals("green") ? -4 : 5, -60, 12.5, 155, 0);
                if (!level.addFreshEntity(entity)) throw new AssertionError(id);
                targets.add(tos);
            }
        }
        if (tick == 50) targets.forEach(TosRenderTest::testDamage);
    }

    private static void testDamage(Tos1aEntity tos) {
        var level = tos.level();
        var rocket = ModEntities.RPG_ROCKET_TBG.get().create(level);
        if (rocket == null) throw new AssertionError("Missing RPG TBG projectile");
        var center = tos.getBoundingBox().getCenter();
        for (int side : new int[] {-1, 1}) {
            rocket.setPos(center.add(tos.getLookAngle().scale(2 * side)));
            var source = level.damageSources().explosion(rocket, rocket);
            // Compare against a native SBW callback. The order and number of
            // passes through the modifier list belong to SBW, not the bridge.
            float expected = tos.data().damageModifier()
                    .custom((entity, from, amount) -> tos.getSourceAngle(from, 0.35f) * amount)
                    .compute(tos, source, 60f);
            float actual = tos.getDamageModifier().compute(tos, source, 60f);
            if (!(actual > 0) || Math.abs(actual - expected) > 0.001f)
                throw new AssertionError("Angle modifier: " + actual + " expected " + expected);
        }
        float hp = tos.getHealth();
        new CustomExplosion.Builder(rocket).position(rocket.position())
                .damage(60f).radius(4f).keepBlock().explode();
        rocket.discard();
        float remaining = tos.getHealth();
        if (!(remaining > 0 && remaining < hp))
            throw new AssertionError("Explosion damage: " + hp + " -> " + remaining);
        System.out.println("MCSP DAMAGE " + tos.getClass().getSimpleName() + " hp=" + hp + " -> " + remaining);
    }
}
