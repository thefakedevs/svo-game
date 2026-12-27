package ru.lavafrai.svocraft.entry;

import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.FilePackResources;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackSource;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.event.AddPackFindersEvent;

import java.net.URI;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

/** Load Fusion Connected Glass as a built-in client pack without rewriting options.txt. */
final class ConnectedGlass {
    private static final ClientAsset PACK = new ClientAsset("fusion-connected-glass-1.0.1.zip",
            URI.create("https://cdn.modrinth.com/data/xuN3KzPl/versions/oYKivjVk/Fusion%20Connected%20Glass%20v1.0.1%20for%20Minecraft%201.20-1.21.8.zip"),
            191578, "52eb4da683dffa4cf25d26b79e420d5488509128567ca6ec447859ae9e6bd855"
                  + "ad0cc722b45731f151b0a919283514d2f449e655e273ac86e9ab937e048e889b");
    private final CompletableFuture<Path> file;

    static void register(IEventBus modBus) {
        if (ModList.get().isLoaded("fusion")) modBus.addListener(new ConnectedGlass()::addPack);
    }

    private ConnectedGlass() {
        file = PACK.prepare(FMLPaths.GAMEDIR.get().resolve("svo-assets"));
    }

    private void addPack(AddPackFindersEvent event) {
        if (event.getPackType() != PackType.CLIENT_RESOURCES) return;
        event.addRepositorySource(consumer -> {
            Path path;
            try {
                // A slow or unreachable CDN must not prevent login. A late download works on reload.
                path = file.get(3500, TimeUnit.MILLISECONDS);
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                return;
            } catch (TimeoutException | ExecutionException unavailable) {
                return;
            }
            if (path == null) return;
            var location = new PackLocationInfo("svocraft:connected_glass",
                    Component.literal("Fusion Connected Glass · SuperMartijn642"), PackSource.BUILT_IN, Optional.empty());
            var pack = Pack.readMetaAndCreate(location, new FilePackResources.FileResourcesSupplier(path),
                    PackType.CLIENT_RESOURCES, new PackSelectionConfig(true, Pack.Position.TOP, false));
            if (pack != null) consumer.accept(pack);
        });
    }
}
