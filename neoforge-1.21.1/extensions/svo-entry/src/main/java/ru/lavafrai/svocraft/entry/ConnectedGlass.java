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

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Optional;

/** Keep the existing local pack usable on profiles that installed it before manual setup. */
final class ConnectedGlass {
    static void register(IEventBus modBus) {
        if (ModList.get().isLoaded("fusion")) modBus.addListener(ConnectedGlass::addPack);
    }

    private static void addPack(AddPackFindersEvent event) {
        if (event.getPackType() != PackType.CLIENT_RESOURCES) return;
        event.addRepositorySource(consumer -> {
            Path folder = FMLPaths.GAMEDIR.get().resolve("svo-assets");
            Path path = folder.resolve("fusion-connected-glass-1.0.1.zip");
            if (Files.isSymbolicLink(folder) || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return;
            var location = new PackLocationInfo("svocraft:connected_glass",
                    Component.literal("Fusion Connected Glass · SuperMartijn642"), PackSource.BUILT_IN, Optional.empty());
            var pack = Pack.readMetaAndCreate(location, new FilePackResources.FileResourcesSupplier(path),
                    PackType.CLIENT_RESOURCES, new PackSelectionConfig(true, Pack.Position.TOP, false));
            if (pack != null) consumer.accept(pack);
        });
    }
}
