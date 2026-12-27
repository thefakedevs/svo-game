// SPDX-License-Identifier: GPL-3.0-only
package dev.svocraft.skyfix;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;

/** Local to one JetFlames.render call. The original source still owns all batches. */
public final class FlameBuffers implements MultiBufferSource {
    private final MultiBufferSource source;
    private RenderType current;
    private VertexConsumer consumer;

    public FlameBuffers(MultiBufferSource source) {
        this.source = source;
    }

    @Override
    public VertexConsumer getBuffer(RenderType layer) {
        return new Writer(layer);
    }

    // Skyfront obtains glow, then flame, then writes to glow again. Minecraft
    // may have ended the old batch when switching to the flame render type.
    private final class Writer implements VertexConsumer {
        private final RenderType layer;

        private Writer(RenderType layer) {
            this.layer = layer;
        }

        private VertexConsumer active() {
            if (current != layer) {
                consumer = source.getBuffer(layer);
                current = layer;
            }
            return consumer;
        }

        @Override public VertexConsumer addVertex(float x, float y, float z) {
            return active().addVertex(x, y, z);
        }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) {
            return active().setColor(r, g, b, a);
        }
        @Override public VertexConsumer setUv(float u, float v) { return active().setUv(u, v); }
        @Override public VertexConsumer setUv1(int u, int v) { return active().setUv1(u, v); }
        @Override public VertexConsumer setUv2(int u, int v) { return active().setUv2(u, v); }
        @Override public VertexConsumer setNormal(float x, float y, float z) {
            return active().setNormal(x, y, z);
        }
    }
}
