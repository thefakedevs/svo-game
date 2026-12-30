package ru.lavafrai.svocraft.entry;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/** Optional bridge to Flashback's replay list, loaded through Connector with intermediary-to-Mojmap names. */
final class FlashbackReplays {
    private static final String SELECT_REPLAY_SCREEN =
            "com.moulberry.flashback.screen.select_replay.SelectReplayScreen";
    private static final System.Logger LOG = System.getLogger("SvoCraft Entry");

    private FlashbackReplays() {
    }

    static Class<?> selectScreenClass() {
        ClassLoader[] loaders = {
                FlashbackReplays.class.getClassLoader(),
                Thread.currentThread().getContextClassLoader(),
                Minecraft.class.getClassLoader()
        };
        for (var loader : loaders) {
            if (loader == null) continue;
            try {
                return Class.forName(SELECT_REPLAY_SCREEN, false, loader);
            } catch (ClassNotFoundException | LinkageError ignored) {
            }
        }
        return null;
    }

    static void open(Screen parent, Class<?> selectScreenClass) {
        try {
            var replayScreen = selectScreenClass.getConstructor(Screen.class).newInstance(parent);
            Minecraft.getInstance().setScreen((Screen) replayScreen);
        } catch (ReflectiveOperationException | LinkageError | ClassCastException failure) {
            LOG.log(System.Logger.Level.WARNING, "Unable to open the Flashback replay list", failure);
        }
    }
}
