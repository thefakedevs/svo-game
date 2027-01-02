package ru.lavafrai.svocraft.entry;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import java.io.IOException;
import java.time.LocalTime;
import java.util.EnumSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.neoforge.common.NeoForge;

import static ru.lavafrai.svocraft.entry.PanoramaSchedule.Phase;
import static ru.lavafrai.svocraft.entry.PanoramaSchedule.Selection;

/** Supplies at most two cube maps to the vanilla renderer on its render thread. */
public final class PanoramaCycle {
    private static final System.Logger LOG = System.getLogger("SvoCraft Panorama");
    private static final String BASE = "textures/gui/title/background/panorama_";
    private static final String MOD_PACK = "mod/svoentry";
    private static final EnumSet<Phase> resident = EnumSet.noneOf(Phase.class);
    private static ShaderInstance shader;
    private static boolean checked;
    private static boolean enabled;
    private static long lastRender;

    private PanoramaCycle() {}

    static void register(IEventBus modBus) {
        modBus.addListener(PanoramaCycle::registerShader);
        modBus.addListener(PanoramaCycle::registerReload);
        NeoForge.EVENT_BUS.addListener(PanoramaCycle::tick);
    }

    private static void registerShader(RegisterShadersEvent event) {
        shader = null;
        try {
            event.registerShader(new ShaderInstance(event.getResourceProvider(),
                    ResourceLocation.fromNamespaceAndPath("svoentry", "panorama_blend"),
                    DefaultVertexFormat.POSITION_TEX_COLOR), loaded -> shader = loaded);
        } catch (IOException | RuntimeException failure) {
            LOG.log(System.Logger.Level.WARNING, "Panorama shader unavailable; using the standard background", failure);
        }
    }

    private static void registerReload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) manager -> {
            var mc = Minecraft.getInstance();
            release(mc.getTextureManager(), EnumSet.noneOf(Phase.class));
            checked = false;
        });
    }

    private static void tick(ClientTickEvent.Post event) {
        if (!resident.isEmpty() && System.nanoTime() - lastRender > 2_000_000_000L) {
            release(Minecraft.getInstance().getTextureManager(), EnumSet.noneOf(Phase.class));
        }
    }

    public static boolean isStandard(ResourceLocation location) {
        return location.equals(face(Phase.NIGHT, 0));
    }

    public static ResourceLocation face(Phase phase, int side) {
        if (phase == Phase.NIGHT) return ResourceLocation.withDefaultNamespace(BASE + side + ".png");
        return ResourceLocation.fromNamespaceAndPath("svoentry",
                "textures/gui/panorama/" + phase.folder + "/panorama_" + side + ".png");
    }

    public static ShaderInstance blendShader() {
        return shader;
    }

    public static Selection select(Minecraft mc) {
        lastRender = System.nanoTime();
        if (!checked) {
            checked = true;
            enabled = true;
            // A resource pack can replace even one standard face. Respect the effective
            // resource stack and let Minecraft render that entire cube as usual.
            for (int i = 0; i < 6; i++) {
                var resource = mc.getResourceManager().getResource(face(Phase.NIGHT, i));
                if (resource.isEmpty() || !MOD_PACK.equals(resource.get().sourcePackId())) {
                    enabled = false;
                    break;
                }
            }
            if (enabled) resident.add(Phase.NIGHT); // vanilla preloads the standard cube
        }
        if (!enabled) return null;

        Selection selection = PanoramaSchedule.at(LocalTime.now());
        if (selection.current() != selection.next()
                && (shader == null || shader.getUniform("PanoramaBlend") == null)) {
            return fallback(mc);
        }
        var required = EnumSet.of(selection.current(), selection.next());
        release(mc.getTextureManager(), required);
        for (Phase phase : required) {
            if (resident.contains(phase)) continue;
            resident.add(phase);
            for (int i = 0; i < 6; i++) {
                var location = face(phase, i);
                if (!loadFace(mc, location)) {
                    LOG.log(System.Logger.Level.WARNING, "Panorama face unavailable: " + location);
                    return fallback(mc);
                }
            }
        }
        return selection;
    }

    private static boolean loadFace(Minecraft mc, ResourceLocation location) {
        if (mc.getResourceManager().getResource(location).isEmpty()) return false;
        var manager = mc.getTextureManager();
        manager.getTexture(location);
        // The first getTexture call can return its original SimpleTexture even
        // when TextureManager has registered the missing-texture substitute.
        var missing = MissingTextureAtlasSprite.getTexture();
        return manager.getTexture(location, missing) != missing;
    }

    private static Selection fallback(Minecraft mc) {
        release(mc.getTextureManager(), EnumSet.of(Phase.NIGHT));
        enabled = false; // retry after the next resource reload
        resident.clear(); // vanilla owns the fallback cube now
        return null;
    }

    private static void release(TextureManager manager, EnumSet<Phase> keep) {
        for (Phase phase : EnumSet.copyOf(resident)) {
            if (keep.contains(phase)) continue;
            for (int i = 0; i < 6; i++) manager.release(face(phase, i));
            resident.remove(phase);
        }
    }
}
