package dev.svolobby;

import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import java.io.IOException;
import java.io.InputStream;

/** Resource-pack boundary shared by the fonts, logo and table geometry. */
interface LobbyAssets {
    InputStream open(String namespace, String name) throws IOException;
    final class Source {
        private Source() {}
        static LobbyAssets current = (namespace, name) ->
            Minecraft.getInstance().getResourceManager().open(ResourceLocation.fromNamespaceAndPath(namespace, name));
    }
}
