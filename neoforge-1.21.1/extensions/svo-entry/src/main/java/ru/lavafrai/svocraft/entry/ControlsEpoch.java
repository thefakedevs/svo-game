package ru.lavafrai.svocraft.entry;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Durable high-water mark, independent of the legacy R9 defaults history. */
final class ControlsEpoch {
    static final String EPOCH = "controls.epoch";
    private final Path options, state, pending;

    ControlsEpoch(Path root) {
        options = root.resolve("options.txt");
        var directory = root.resolve("config/svocraft");
        state = directory.resolve("controls-epoch.properties");
        pending = directory.resolve("controls-epoch.pending.properties");
    }

    static long epoch(Properties properties) throws IOException {
        var value = properties.getProperty(EPOCH);
        if (value == null || !value.matches("0|[1-9][0-9]*"))
            throw new IOException("Missing or invalid " + EPOCH);
        try { return Long.parseLong(value); }
        catch (NumberFormatException e) { throw new IOException("Epoch overflow", e); }
    }

    Long recoverAndRead() throws IOException {
        Long applied = Files.exists(state) ? epoch(read(state)) : null;
        if (Files.exists(pending)) {
            var journal = read(pending);
            long target = epoch(journal);
            if (applied != null && applied >= target) {
                // A durable receipt wins over an orphaned journal. For same-epoch missing
                // keys, the normal pass will fill only entries still absent from options.
                Files.delete(pending);
                return applied;
            }
            var actual = fingerprint(options);
            if (actual.equals(journal.getProperty("after"))) {
                // The options replacement completed; never replay it over later user edits.
                if (applied == null || applied < target) writeEpoch(target);
            } else if (!actual.equals(journal.getProperty("before"))) {
                throw new IOException("Ambiguous controls transaction: keep files and inspect " + pending);
            }
            Files.delete(pending);
            applied = Files.exists(state) ? epoch(read(state)) : null;
        }
        return applied;
    }

    void commit(long offered, Long applied, Map<String, String> changes) throws IOException {
        long next = applied == null ? offered : Math.max(offered, applied);
        byte[] before = Files.exists(options) ? Files.readAllBytes(options) : null;
        String text = before == null ? "" : new String(before, java.nio.charset.StandardCharsets.UTF_8);
        var newline = text.contains("\r\n") ? "\r\n" : "\n";
        for (var entry : changes.entrySet()) {
            var pattern = Pattern.compile("(?m)^key_" + Pattern.quote(entry.getKey()) + ":[^\\r\\n]*");
            var matcher = pattern.matcher(text);
            String line = "key_" + entry.getKey() + ":" + entry.getValue();
            if (matcher.find()) text = matcher.replaceAll(Matcher.quoteReplacement(line));
            else {
                if (!text.isEmpty() && !text.endsWith("\n") && !text.endsWith("\r")) text += newline;
                text += line + newline;
            }
        }
        byte[] after = text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        boolean changed = before == null ? !changes.isEmpty() : !java.util.Arrays.equals(before, after);
        if (!changed) {
            if (applied == null || applied != next) writeEpoch(next);
            return;
        }
        var journal = new Properties();
        journal.setProperty(EPOCH, Long.toString(next));
        journal.setProperty("before", hash(before));
        journal.setProperty("after", hash(after));
        write(pending, journal);
        // Catch a concurrent writer before replacing options. Never rewrite a whole Options object.
        if (!fingerprint(options).equals(hash(before))) throw new IOException("options.txt changed during controls update");
        atomicWrite(options, after);
        writeEpoch(next);
        Files.delete(pending);
    }

    private void writeEpoch(long value) throws IOException {
        var properties = new Properties();
        properties.setProperty(EPOCH, Long.toString(value));
        write(state, properties);
    }

    static Properties read(Path path) throws IOException {
        var properties = new Properties();
        try (var reader = Files.newBufferedReader(path)) { properties.load(reader); }
        return properties;
    }

    static void write(Path path, Properties properties) throws IOException {
        var writer = new java.io.StringWriter();
        properties.store(writer, "SvoCraft controls state; preserve with config");
        atomicWrite(path, writer.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static void atomicWrite(Path path, byte[] bytes) throws IOException {
        Files.createDirectories(path.getParent());
        var temporary = Files.createTempFile(path.getParent(), "controls-", ".tmp");
        try {
            Files.write(temporary, bytes);
            Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally { Files.deleteIfExists(temporary); }
    }

    private static String fingerprint(Path path) throws IOException {
        return hash(Files.exists(path) ? Files.readAllBytes(path) : null);
    }

    private static String hash(byte[] bytes) {
        if (bytes == null) return "missing";
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }
}
