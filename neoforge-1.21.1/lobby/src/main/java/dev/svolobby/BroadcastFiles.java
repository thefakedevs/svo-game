package dev.svolobby;

import com.google.gson.Gson;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Only files named in the server playlist are offered. Clients receive content hashes. */
final class BroadcastFiles {
    static final int LIMIT = 512 << 20;
    static final int MAX_SLOTS = 48;
    record Item(String file, int durationSeconds, String type) {}
    record Playlist(String screensaverText, List<Item> playlist) {}
    record Slot(String hash, int durationSeconds, int length) {}
    record Program(String screensaverText, List<Slot> playlist) {
        static final Program EMPTY = new Program("SVO", List.of());
    }

    private record FileRef(Path file, int length) {}
    final Program program;
    private final Map<String, FileRef> files;
    private BroadcastFiles(Program program, Map<String, FileRef> files) {
        this.program = program;
        this.files = Map.copyOf(files);
    }

    static String digest(Path file) throws IOException {
        try {
            var sha = MessageDigest.getInstance("SHA-256");
            try (var stream = new DigestInputStream(Files.newInputStream(file, NOFOLLOW_LINKS), sha)) {
                stream.transferTo(OutputStream.nullOutputStream());
            }
            return HexFormat.of().formatHex(sha.digest());
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    static BroadcastFiles load(Path root) throws IOException {
        Path config = root.resolve("screen.json");
        if (!Files.isRegularFile(config, NOFOLLOW_LINKS)) return new BroadcastFiles(Program.EMPTY, Map.of());
        var spec = new Gson().fromJson(Files.readString(config), Playlist.class);
        String label = spec.screensaverText;
        if (label == null || !label.matches("[A-Za-zА-Яа-яЁё0-9]{1,8}")) label = "SVO";
        if (spec.playlist == null || spec.playlist.size() > MAX_SLOTS) throw new IOException("Invalid playlist");
        var slots = new ArrayList<Slot>();
        var media = new HashMap<String, FileRef>();
        var known = new HashMap<Path,String>();
        long total = 0;
        var folder = root.resolve("videos");
        for (var item : spec.playlist) {
            if (item == null || item.durationSeconds < 1 || item.durationSeconds > 3600) continue;
            if ("screensaver".equals(item.type)) {
                slots.add(new Slot("", item.durationSeconds, 0));
                continue;
            }
            if (item.file == null || !item.file.matches("[\\p{L}0-9_-][\\p{L}0-9 _.-]{0,110}\\.mjpg") ||
                item.file.contains("..") || !Files.isDirectory(folder, NOFOLLOW_LINKS)) continue;
            var path = folder.resolve(item.file);
            if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) continue;
            long length = Files.size(path);
            if (length < 4 || length > LIMIT) continue;
            String hash = known.get(path);
            if (hash == null) { hash = digest(path); known.put(path, hash); }
            if (!media.containsKey(hash)) total += length;
            if (total > LIMIT) throw new IOException("Playlist larger than 512 MiB");
            media.put(hash, new FileRef(path, (int)length));
            slots.add(new Slot(hash, item.durationSeconds, (int)length));
        }
        return new BroadcastFiles(new Program(label, List.copyOf(slots)), media);
    }

    // One bounded, cancellable stream per viewer. A worker reads off the server thread.
    void send(String hash, ServerPlayer player, java.util.function.BooleanSupplier active) throws IOException, InterruptedException {
        var file = files.get(hash);
        if (file == null || !active.getAsBoolean()) return;
        byte[] key = HexFormat.of().parseHex(hash);
        try (var in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file.file, NOFOLLOW_LINKS)))) {
            for (int offset = 0; offset < file.length && active.getAsBoolean();) {
                int count = Math.min(file.length - offset, SvoLobby.CHUNK);
                var frame = ByteBuffer.allocate(41 + count);
                frame.put((byte)1).put(key).putInt(offset).putInt(file.length);
                in.readFully(frame.array(), frame.position(), count);
                var next = new SvoLobby.Device(frame.array());
                var server = Objects.requireNonNull(player.getServer());
                server.execute(() -> {
                    if (active.getAsBoolean() && !player.hasDisconnected() && player.connection.hasChannel(SvoLobby.Device.TYPE))
                        PacketDistributor.sendToPlayer(player, next);
                });
                offset += count;
                Thread.sleep(24);
            }
        }
    }
}
