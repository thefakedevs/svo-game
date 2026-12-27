package ru.lavafrai.svocraft.entry;

import com.mojang.blaze3d.platform.InputConstants;
import com.tacz.guns.config.client.KeyConfig;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Options;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.client.settings.KeyModifier;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Properties;

public final class DefaultControls {
    private static final System.Logger LOGGER = System.getLogger(DefaultControls.class.getName());
    private static final String APPLIED_FILE = "applied-keys.properties";
    private static final String CRAWL = "tacz.HoldToCrawl";

    private DefaultControls() {}

    static void apply(Options options, Path gameDirectory) {
        var shippedFile = gameDirectory.resolve("svo-profile/keys.properties");
        if (!Files.isRegularFile(shippedFile)) return;
        var appliedFile = gameDirectory.resolve("config/svocraft").resolve(APPLIED_FILE);
        try {
            var shipped = readProperties(shippedFile);
            // Legacy presets remain usable on rollback, but cannot lower the high-water mark.
            if (!shipped.containsKey(ControlsEpoch.EPOCH)) shipped.setProperty(ControlsEpoch.EPOCH, "0");
            long offered = ControlsEpoch.epoch(shipped);
            var epochs = new ControlsEpoch(gameDirectory);
            Long previousEpoch = epochs.recoverAndRead();
            // Pre-epoch R9 clients are epoch zero, including players who skip R10.
            boolean replace = offered > (previousEpoch == null ? 0 : previousEpoch);
            var saved = readOptions(gameDirectory.resolve("options.txt"));
            var applied = new Properties();
            // Keep the legacy settings default in history without changing the setting itself.
            var crawl = shipped.getProperty(CRAWL);
            if ("true".equals(crawl) || "false".equals(crawl)) applied.setProperty(CRAWL, crawl);
            var targets = new java.util.LinkedHashMap<KeyMapping, Binding>();
            var changes = new java.util.LinkedHashMap<String, String>();
            for (var mapping : options.keyMappings) {
                var name = mapping.getName();
                var value = shipped.getProperty(name);
                if (value == null) continue;
                var target = Binding.parse(value);
                // Validate the entire available layout before changing any binding or state.
                if (target == null) throw new IOException("Invalid SvoCraft binding for " + name);
                targets.put(mapping, target);
                applied.setProperty(name, value);
                // Absence differs from an explicit unbind, even on first migration from R9.
                if (replace || !saved.containsKey(name)) changes.put(name, value);
            }
            // Durable key-only edit preserves settings, audio, foreign binds and their formatting.
            epochs.commit(offered, previousEpoch, changes);
            boolean changed = false;
            for (var entry : targets.entrySet()) {
                var mapping = entry.getKey();
                var target = entry.getValue();
                ((PresetKey) mapping).svoentry$setDefault(target.key(), target.modifier());
                if (changes.containsKey(mapping.getName())) changed |= setBinding(mapping, target);
            }
            if (changed) KeyMapping.resetMapping();
            // TaCZ has already created its config by this tick. Only a fresh controls profile
            // may receive the initial crawl default; migrations and epoch bumps preserve it.
            if (ModList.get().isLoaded("tacz") && saved.isEmpty() && previousEpoch == null && !Files.exists(appliedFile))
                Tacz.applyCrawl(shipped, new Properties(), applied);
            if (!Files.exists(appliedFile) || !applied.equals(readProperties(appliedFile))) {
                Files.createDirectories(appliedFile.getParent());
                writeProperties(appliedFile, applied);
            }
        } catch (IOException | IllegalArgumentException e) {
            LOGGER.log(System.Logger.Level.WARNING, "Cannot apply SvoCraft client defaults from " + shippedFile, e);
        }
    }

    private static boolean setBinding(KeyMapping mapping, Binding binding) {
        if (binding == null || (binding.key().equals(mapping.getKey())
                && binding.modifier() == mapping.getKeyModifier())) {
            return false;
        }
        mapping.setKeyModifierAndCode(binding.modifier(), binding.key());
        return true;
    }

    private static Properties readProperties(Path file) throws IOException {
        var result = new Properties();
        try (var reader = Files.newBufferedReader(file)) {
            result.load(reader);
        }
        return result;
    }

    private static Properties readOptions(Path file) throws IOException {
        var result = new Properties();
        if (!Files.exists(file)) return result;
        for (var line : Files.readAllLines(file)) {
            int colon = line.indexOf(':');
            if (colon >= 4 && line.startsWith("key_")) {
                result.setProperty(line.substring(4, colon), line.substring(colon + 1));
            }
        }
        return result;
    }

    private static void writeProperties(Path file, Properties properties) throws IOException {
        var temp = Files.createTempFile(file.getParent(), "applied-keys-", ".tmp");
        try {
            try (var writer = Files.newBufferedWriter(temp)) {
                properties.store(writer, "SvoCraft presets previously applied to this client");
            }
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    public interface PresetKey {
        void svoentry$setDefault(InputConstants.Key key, KeyModifier modifier);
    }

    private record Binding(InputConstants.Key key, KeyModifier modifier) {
        static Binding parse(String value) {
            var parts = value.split(":", 2);
            try {
                var modifier = parts.length == 2 ? KeyModifier.valueOf(parts[1]) : KeyModifier.NONE;
                return new Binding(InputConstants.getKey(parts[0]), modifier);
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
    }

    private static final class Tacz {
        static void applyCrawl(Properties shipped, Properties previous, Properties applied) {
            var value = shipped.getProperty(CRAWL);
            if (!"true".equals(value) && !"false".equals(value)) return;
            var option = KeyConfig.HOLD_TO_CRAWL;
            var current = option.get();
            var savedDefault = previous.getProperty(CRAWL);
            if ((savedDefault == null && current.equals(option.getDefault()))
                    || current.toString().equals(savedDefault)) {
                var target = Boolean.valueOf(value);
                if (!target.equals(current)) {
                    option.set(target);
                    option.save();
                }
            }
            applied.setProperty(CRAWL, value);
        }
    }
}
