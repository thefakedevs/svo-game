package ru.lavafrai.svogame.shared.pictures;

import java.io.*;
import java.util.*;
import java.util.regex.Pattern;

/** Only preset ids and content hashes cross the network. The channel name versions the wire format. */
public final class PictureWire {
    private PictureWire() {}

    public static final String CHANNEL = "svocraft:preset_pictures_v1";
    public static final int MAX_STILL = 2 * 1024 * 1024;
    public static final int MAX_BYTES = 4 * 1024 * 1024;
    public static final int CHUNK = 24 * 1024;
    public static final int MAX_PACKET = CHUNK + 64;
    public static final int MAX_SLOTS = 8; // six ballot cards, running match and previous result
    public static final int MAX_REQUEST = 2 + MAX_SLOTS * 2 * 32;
    public static final int HELLO = 0, CATALOG = 1, FETCH = 2, DATA = 3;
    private static final Pattern ID = Pattern.compile("[a-zA-Z0-9_-]{1,128}");
    private static final HexFormat HEX = HexFormat.of();

    public static boolean validId(String id) { return id != null && ID.matcher(id).matches(); }
    public static byte[] hello() { return new byte[]{HELLO}; }

    private interface Write { void to(DataOutputStream out) throws IOException; }
    private static byte[] packet(int kind, Write fn) {
        try {
            var bytes = new ByteArrayOutputStream();
            var out = new DataOutputStream(bytes);
            out.writeByte(kind);
            fn.to(out);
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static DataInputStream input(byte[] packet, int kind) throws IOException {
        if (packet.length < 2 || packet.length > MAX_PACKET || packet[0] != kind) throw new IOException("Picture packet");
        return new DataInputStream(new ByteArrayInputStream(packet, 1, packet.length - 1));
    }

    private static void writeHash(DataOutputStream out, String hash) throws IOException {
        if (hash.length() != 64) throw new IllegalArgumentException("Invalid digest");
        out.write(HEX.parseHex(hash));
    }
    private static String hash(DataInputStream in) throws IOException {
        var b = new byte[32];
        in.readFully(b);
        return HEX.formatHex(b);
    }

    /** A still can be used without a hover clip. Two slots can play the same clip in opposite directions. */
    public record Slot(String image, String motion, int durationMs, boolean reverse) {
        public Slot {
            if (motion != null && (durationMs < 200 || durationMs > 5000))
                throw new IllegalArgumentException("Invalid motion duration");
        }
        public Slot(String image) { this(image, null, 0, false); }
    }

    public static byte[] catalog(Map<String, Slot> slots) {
        if (slots.size() > MAX_SLOTS) throw new IllegalArgumentException("Too many picture slots");
        return packet(CATALOG, out -> {
            out.writeByte(slots.size());
            for (var entry : slots.entrySet()) {
                if (!validId(entry.getKey())) throw new IllegalArgumentException("Preset id");
                out.writeUTF(entry.getKey());
                var slot = entry.getValue();
                writeHash(out, slot.image());
                out.writeBoolean(slot.motion() != null);
                if (slot.motion() != null) {
                    writeHash(out, slot.motion());
                    out.writeShort(slot.durationMs());
                    out.writeBoolean(slot.reverse());
                }
            }
        });
    }

    public static Map<String,Slot> readCatalog(byte[] packet) throws IOException {
        var in = input(packet, CATALOG);
        int n = in.readUnsignedByte();
        if (n > MAX_SLOTS) throw new IOException("Picture count");
        var slots = new LinkedHashMap<String,Slot>();
        for (int i = 0; i < n; i++) {
            var id = in.readUTF();
            if (!validId(id) || slots.containsKey(id)) throw new IOException("Preset id");
            var image = hash(in);
            if (in.readBoolean()) {
                var clip = hash(in);
                int duration = in.readUnsignedShort();
                if (duration < 200 || duration > 5000 || image.equals(clip)) throw new IOException("Motion metadata");
                slots.put(id, new Slot(image, clip, duration, in.readBoolean()));
            } else slots.put(id, new Slot(image));
        }
        if (in.available() != 0) throw new IOException("Extra catalog bytes");
        return Collections.unmodifiableMap(slots);
    }

    public static byte[] fetch(Set<String> hashes) {
        if (hashes.isEmpty() || hashes.size() > MAX_SLOTS * 2) throw new IllegalArgumentException("Fetch count");
        return packet(FETCH, out -> {
            out.writeByte(hashes.size());
            for (String id : hashes) writeHash(out, id);
        });
    }

    public static Set<String> readFetch(byte[] packet) throws IOException {
        var in = input(packet, FETCH);
        int n = in.readUnsignedByte();
        if (n < 1 || n > MAX_SLOTS * 2 || in.available() != n * 32) throw new IOException("Fetch count");
        var hashes = new LinkedHashSet<String>();
        for (int i = 0; i < n; i++) if (!hashes.add(hash(in))) throw new IOException("Duplicate image");
        return hashes;
    }

    static byte[] data(String hash, byte[] bytes, int offset) {
        if (offset < 0 || offset >= bytes.length || offset % CHUNK != 0) throw new IllegalArgumentException("Image offset");
        return packet(DATA, out -> {
            writeHash(out, hash);
            out.writeInt(bytes.length);
            out.writeInt(offset);
            out.write(bytes, offset, Math.min(CHUNK, bytes.length - offset));
        });
    }

    public record Part(String hash, int total, int offset, byte[] bytes) {}

    public static Part readData(byte[] packet) throws IOException {
        var in = input(packet, DATA);
        var digest = hash(in);
        int total = in.readInt(), offset = in.readInt();
        if (total < 1 || total > MAX_BYTES || offset < 0 || offset >= total || offset % CHUNK != 0 ||
            in.available() != Math.min(CHUNK, total - offset)) throw new IOException("Picture chunk");
        return new Part(digest, total, offset, in.readAllBytes());
    }
}
