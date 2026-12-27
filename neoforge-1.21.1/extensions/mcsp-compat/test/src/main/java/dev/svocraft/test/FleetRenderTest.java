// SPDX-License-Identifier: GPL-3.0-only
package dev.svocraft.test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;

/** Place a row of vehicles in view and wait for actual GeckoLib render events. */
final class FleetRenderTest {
    private static final int TOTAL = 37;
    private static final int PER_ROW = 3;
    private static final int MIN_FRAMES = 30;

    private record Row(int end, List<ResourceLocation> ids) {}

    // Immutable work list from the integrated server, ack from the render thread.
    private volatile Row row = new Row(0, List.of());
    private volatile int completed;
    private final Map<ResourceLocation, Integer> frames = new HashMap<>();
    private final List<Entity> vehicles = new ArrayList<>();
    private List<ResourceLocation> ids;

    void server(ServerLevel level, int tick) {
        if (tick < 12 || completed != row.end() || completed == TOTAL) return;
        if (ids == null) {
            var resources = level.getServer().getResourceManager();
            ids = BuiltInRegistries.ENTITY_TYPE.keySet().stream()
                    .filter(id -> id.getNamespace().equals("mcsp"))
                    .filter(id -> resources.getResource(id.withPath("sbw/vehicles/" + id.getPath() + ".json")).isPresent())
                    .sorted().toList();
            if (ids.size() != TOTAL) throw new AssertionError("Unexpected MCSP registry: " + ids);
            level.setDayTime(6000);
        }
        vehicles.forEach(Entity::discard);
        vehicles.clear();
        int end = Math.min(completed + PER_ROW, TOTAL);
        var group = ids.subList(completed, end);
        System.out.println("MCSP SPAWN " + group);
        for (int i = 0; i < group.size(); i++) {
            ResourceLocation id = group.get(i);
            var vehicle = BuiltInRegistries.ENTITY_TYPE.get(id).create(level);
            if (vehicle == null) throw new AssertionError(id);
            double x = .5 + (i - (group.size() - 1) / 2.0) * 9;
            vehicle.moveTo(x, -60, 16.5, 155, 0);
            if (!level.addFreshEntity(vehicle)) throw new AssertionError(id);
            vehicles.add(vehicle);
        }
        row = new Row(end, group);
    }

    void rendered(Entity entity) {
        var id = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        if (id.getNamespace().equals("mcsp")) frames.merge(id, 1, Integer::sum);
    }

    void client(Minecraft mc, int ticks) {
        Row current = row;
        if (ticks > 1800) throw new AssertionError("Incomplete render " + current + " frames=" + frames);
        if (ticks < 40 || completed >= current.end()) return;
        for (var id : current.ids()) if (frames.getOrDefault(id, 0) < MIN_FRAMES) return;
        try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            image.writeToFile(Path.of("row-" + current.end() + ".png"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        for (var id : current.ids()) System.out.println("MCSP MODEL " + id + " frames=" + frames.get(id));
        completed = current.end();
        if (completed == TOTAL) {
            System.out.println("MCSP DONE fleet " + completed);
            mc.stop();
        }
    }
}
