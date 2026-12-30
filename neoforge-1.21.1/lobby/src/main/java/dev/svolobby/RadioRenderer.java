package dev.svolobby;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import java.io.IOException;
import java.io.UncheckedIOException;

/** Opaque world geometry. Use the same light map, face normals and pixel sampling as a chest. */
final class RadioRenderer {
    private static RadioMesh mesh;
    private static final Surface MATERIALS = new Surface("radio-materials", RadioMesh.SIZE, RadioMesh.SIZE, false);
    private static final int[][] STRIP = {
        {0x56c77b, 0x93f6a4, 0xd1ffbf}, {0xc96913, 0xffac20, 0xffea95},
        {0x3186e6, 0x53bdff, 0xbcecff}, {0x42484b, 0x303535, 0x373d40}
    };
    private static final int OFF = 3;

    static void release() {
        MATERIALS.release();
    }

    private static void load(Minecraft mc) {
        if (mesh == null) {
            try { mesh = RadioMesh.load(HUD.own("scene.dat")); }
            catch (IOException ex) { throw new UncheckedIOException(ex); }
        }
        if (MATERIALS.texture == null) MATERIALS.upload("materials", () -> {
            try {
                return mesh.texture((namespace, path) -> {
                    var id = ResourceLocation.fromNamespaceAndPath(namespace, path);
                    var resource = mc.getVanillaPackResources().getResource(PackType.CLIENT_RESOURCES, id);
                    return resource != null ? resource.get() : mc.getResourceManager().open(id);
                });
            } catch (IOException ex) { throw new UncheckedIOException(ex); }
        });
    }

    private static int strip(Round round, int slot) {
        return switch (round.phase) {
            case GATHER -> slot * round.minimum < 10L * round.totalReady() ? 0 : OFF;
            case VOTING, DRAFT -> 1;
            case LIVE, LOADING -> 2;
            default -> OFF;
        };
    }

    static void draw(RenderLevelStageEvent event, Station.Anchor anchor, Round round) {
        var mc = Minecraft.getInstance();
        if (mc.level == null) return;
        load(mc);
        var pos = new BlockPos(anchor.x(), anchor.y(), anchor.z());
        int deskLight = LevelRenderer.getLightColor(mc.level, pos);
        int radioLight = LevelRenderer.getLightColor(mc.level, pos.above());
        // Small backlit controls stay legible in darkness. The body and unlit slots receive world light only.
        int lcd = LightTexture.pack(Math.max(14, LightTexture.block(radioLight)), LightTexture.sky(radioLight));
        int led = LightTexture.pack(15, LightTexture.sky(deskLight));
        var origin = anchor.center().subtract(event.getCamera().getPosition());
        var stack = event.getPoseStack();
        stack.pushPose();
        try {
            stack.translate(origin.x, origin.y, origin.z);
            stack.mulPose(Axis.YP.rotationDegrees(-anchor.direction().toYRot()));
            var pose = stack.last();
            var buffers = mc.renderBuffers().bufferSource();
            var layer = RenderType.entitySolid(MATERIALS.id);
            var vertices = buffers.getBuffer(layer);
            for (var face : mesh.faces) {
                var part = face.part();
                int color = part.tint(), light = part.lo()[1] >= .858f ? radioLight : deskLight;
                if (part.light() == 1) light = lcd;
                if (part.light() >= 10) {
                    int i = part.light() - 10;
                    int band = strip(round, i/3);
                    color = STRIP[band][i%3];
                    if (band != OFF) light = led;
                }
                int nx = face.axis() == 0 ? face.normal() : 0;
                int ny = face.axis() == 1 ? face.normal() : 0;
                int nz = face.axis() == 2 ? face.normal() : 0;
                vertex(vertices, pose, face.p(), color, light, nx, ny, nz);
                vertex(vertices, pose, face.q(), color, light, nx, ny, nz);
                vertex(vertices, pose, face.r(), color, light, nx, ny, nz);
                vertex(vertices, pose, face.s(), color, light, nx, ny, nz);
            }
            buffers.endBatch(layer);
        } finally {
            stack.popPose();
        }
    }

    private static void vertex(VertexConsumer out, PoseStack.Pose pose, RadioMesh.Vertex p,
                               int color, int light, int x, int y, int z) {
        out.addVertex(pose, p.x(), p.y(), p.z()).setColor(color | 0xff000000).setUv(p.u(), p.v())
            .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, x, y, z);
    }
}
