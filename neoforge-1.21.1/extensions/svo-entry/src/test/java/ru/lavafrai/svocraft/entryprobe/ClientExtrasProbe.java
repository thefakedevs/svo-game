package ru.lavafrai.svocraft.entryprobe;

import de.maxhenkel.voicechat.gui.volume.AdjustVolumesScreen;
import de.maxhenkel.voicechat.plugins.impl.VolumeCategoryImpl;
import de.maxhenkel.voicechat.voice.client.ClientManager;
import net.minecraft.client.Minecraft;

/** Offline render test. Registers the match categories locally, never opens a microphone or sends packets. */
final class ClientExtrasProbe {
    static String mode() throws Exception {
        var type = Class.forName("dev.kirant.cwb.FullscreenManager");
        var manager = type.getMethod("getInstance").invoke(null);
        return ((Enum<?>)type.getMethod("getFullscreenMode").invoke(manager)).name();
    }

    static void open(Minecraft mc) throws Exception {
        if (!mode().equals("OFF")) throw new AssertionError("Expected initial windowed mode");
        var channels = Class.forName("ru.lavafrai.svocraft.voice.Channel");
        var categories = ClientManager.getCategoryManager();
        for (Object channel : channels.getEnumConstants()) {
            var id = (String) channels.getField("id").get(channel);
            var title = (String) channels.getField("title").get(channel);
            var description = (String) channels.getField("description").get(channel);
            categories.addCategory(new VolumeCategoryImpl(id, title, null, description, null, null));
        }
        if (categories.getCategories().size() != 2) throw new AssertionError("Expected two local SVC categories");
        // Class loading applies and verifies the client-side mixin without opening a device.
        Class.forName("de.maxhenkel.voicechat.voice.client.AudioChannel", false, ClientExtrasProbe.class.getClassLoader());
        mc.setScreen(new AdjustVolumesScreen());
    }
}
