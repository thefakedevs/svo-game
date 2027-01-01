package dev.svolobby;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.imageio.ImageIO;

/** Bake the outside of the radio once. Never retain UVs from Minecraft's stitched block atlas. */
final class RadioMesh {
    static final int TILE = 16, COLS = 4, SIZE = TILE * COLS;
    final List<String> materials = new ArrayList<>();
    final List<Face> faces = new ArrayList<>();

    record Part(int tile, int tint, int light, float[] lo, float[] hi) {}
    record Rect(float a, float b, float A, float B) {
        // Remove the intersection, leaving disjoint strips. Shared edges have identical coordinates.
        void cut(Rect other, List<Rect> out) {
            float l = Math.max(a, other.a), r = Math.min(A, other.A);
            float d = Math.max(b, other.b), u = Math.min(B, other.B);
            if (l >= r || d >= u) { out.add(this); return; }
            if (a < l) out.add(new Rect(a,b,l,B));
            if (r < A) out.add(new Rect(r,b,A,B));
            if (b < d) out.add(new Rect(l,b,r,d));
            if (u < B) out.add(new Rect(l,u,r,B));
        }
    }
    record Vertex(float x, float y, float z, float u, float v) {}
    record Face(Part part, int axis, int normal, float plane, Rect rect, Vertex p, Vertex q, Vertex r, Vertex s) {}

    static RadioMesh load(InputStream input) throws IOException {
        var model = new RadioMesh();
        var parts = new ArrayList<Part>();
        try (var in = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            for (String line; (line = in.readLine()) != null;) {
                if (line.isBlank()) continue;
                String[] t = line.trim().split("\\s+");
                if (!model.materials.contains(t[1])) model.materials.add(t[1]);
                float[] lo = new float[3], hi = new float[3];
                for (int k = 0; k < 3; k++) {
                    lo[k] = Float.parseFloat(t[4+k]);
                    hi[k] = Float.parseFloat(t[7+k]);
                    if (!(lo[k] < hi[k])) throw new IOException("Invalid radio box");
                }
                parts.add(new Part(model.materials.indexOf(t[1]), Integer.parseInt(t[2],16),
                    Integer.parseInt(t[3]), lo, hi));
            }
        }
        if (parts.isEmpty() || model.materials.size() > COLS * COLS) throw new IOException("Invalid radio materials");
        for (int i = 0; i < parts.size(); i++) {
            for (int axis = 0; axis < 3; axis++) {
                model.expose(parts, i, axis, -1);
                model.expose(parts, i, axis, 1);
            }
        }
        return model;
    }

    private void expose(List<Part> parts, int index, int axis, int normal) {
        Part part = parts.get(index);
        float plane = normal > 0 ? part.hi[axis] : part.lo[axis];
        int a = (axis + 1) % 3, b = (axis + 2) % 3;
        List<Rect> visible = new ArrayList<>();
        visible.add(new Rect(part.lo[a], part.lo[b], part.hi[a], part.hi[b]));
        for (int j = 0; j < parts.size() && !visible.isEmpty(); j++) {
            if (j == index) continue;
            Part other = parts.get(j);
            if (other.lo[axis] > plane || other.hi[axis] < plane ||
                other.lo[a] >= part.hi[a] || other.hi[a] <= part.lo[a] ||
                other.lo[b] >= part.hi[b] || other.hi[b] <= part.lo[b]) continue;
            // A solid on the outside hides the face. For flush trim, only the last material owns it.
            if (j < index && (normal > 0 ? other.hi[axis] : other.lo[axis]) == plane) continue;
            Rect mask = new Rect(other.lo[a], other.lo[b], other.hi[a], other.hi[b]);
            List<Rect> next = new ArrayList<>();
            for (Rect rect : visible) rect.cut(mask, next);
            visible = next;
        }
        for (Rect rect : visible) {
            float l = normal > 0 ? rect.a : rect.A, r = normal > 0 ? rect.A : rect.a;
            faces.add(new Face(part, axis, normal, plane, rect,
                vertex(part,axis,normal,plane,l,rect.b), vertex(part,axis,normal,plane,r,rect.b),
                vertex(part,axis,normal,plane,r,rect.B), vertex(part,axis,normal,plane,l,rect.B)));
        }
    }

    private static Vertex vertex(Part p, int axis, int sign, float plane, float a, float b) {
        float x = axis == 0 ? plane : axis == 1 ? b : a;
        float y = axis == 1 ? plane : axis == 2 ? b : a;
        float z = axis == 2 ? plane : axis == 0 ? b : a;
        int u = axis == 0 ? 2 : 0, v = axis == 1 ? 2 : 1;
        float horizontal = (u == 2 ? z : x) - (p.lo[u] + p.hi[u]) * .5f;
        float vertical = (v == 2 ? z : y) - (p.lo[v] + p.hi[v]) * .5f;
        // Project at block scale, keeping the same UVs on either side of every cut.
        return new Vertex(x+2.5f, y, z-6.5f,
            uv(p.tile % COLS, horizontal * (axis == 0 ? -sign : axis == 1 ? 1 : sign)),
            uv(p.tile / COLS, vertical * (axis == 1 ? sign : -1)));
    }
    private static float uv(int cell, float offset) {
        return (cell * TILE + TILE * .5f + Math.clamp(offset * TILE, .5f - TILE/2, TILE/2 - .5f)) / SIZE;
    }

    BufferedImage texture(LobbyAssets blocks) throws IOException {
        var sheet = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
        for (int i = 0; i < materials.size(); i++) {
            String name = "textures/block/" + materials.get(i) + ".png";
            try (var stream = blocks.open("minecraft", name)) {
                var image = ImageIO.read(stream);
                if (image == null) throw new IOException("Missing " + name);
                for (int y = 0; y < TILE; y++) for (int x = 0; x < TILE; x++) {
                    sheet.setRGB(i % COLS * TILE+x, i / COLS * TILE+y,
                        image.getRGB(x*image.getWidth()/TILE, y*image.getHeight()/TILE));
                }
            }
        }
        return sheet;
    }
}
