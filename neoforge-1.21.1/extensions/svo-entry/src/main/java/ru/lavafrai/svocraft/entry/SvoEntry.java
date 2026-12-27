package ru.lavafrai.svocraft.entry;

import com.mojang.realmsclient.RealmsMainScreen;
import de.maxhenkel.voicechat.gui.onboarding.OnboardingManager;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DirectJoinServerScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.gui.screens.multiplayer.SafetyScreen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.client.event.ToastAddEvent;
import net.neoforged.neoforge.client.event.sound.PlaySoundEvent;
import net.neoforged.neoforge.common.NeoForge;

@Mod(value = "svoentry", dist = Dist.CLIENT)
public final class SvoEntry {
    private boolean controlsReady;
    private boolean voicePrompted;

    @SubscribeEvent
    public void onClientTick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.options == null || mc.getOverlay() != null) return;
        if (!controlsReady) {
            controlsReady = true;
            DefaultControls.apply(mc.options, mc.gameDirectory.toPath());
        }
        if (!voicePrompted && mc.screen == null && mc.player != null && mc.player.tickCount >= 20
                && ModList.get().isLoaded("voicechat")) {
            voicePrompted = true;
            if (OnboardingManager.isOnboarding()) OnboardingManager.startOnboarding(null);
        }
    }

    public SvoEntry(IEventBus modBus) {
        NeoForge.EVENT_BUS.register(this);
        ConnectedGlass.register(modBus);
    }

    @SubscribeEvent
    public void onOpening(ScreenEvent.Opening event) {
        var next = event.getNewScreen();
        if (next instanceof TitleScreen || next instanceof JoinMultiplayerScreen
                || next instanceof DirectJoinServerScreen || next instanceof SafetyScreen
                || next instanceof RealmsMainScreen || next instanceof SelectWorldScreen
                || next instanceof CreateWorldScreen) {
            event.setNewScreen(new EntryScreen(true));
        }
    }

    @SubscribeEvent
    public void onInit(ScreenEvent.Init.Post event) {
        var screen = event.getScreen();
        if (screen instanceof ConnectScreen) {
            // Vanilla positions the status at height / 2 - 50 and Cancel at height / 4 + 132.
            // Anchor both to the center so their gap does not depend on window height or GUI scale.
            for (var listener : event.getListenersList()) {
                if (listener instanceof Button button && button.getMessage().equals(CommonComponents.GUI_CANCEL)) {
                    button.setY(screen.height / 2 - 24);
                    break;
                }
            }
            return;
        }
        if (!(screen instanceof DisconnectedScreen || screen instanceof PauseScreen)) return;
        // Do not touch the disconnect reason, report links or any other mod's buttons.
        for (var listener : List.copyOf(event.getListenersList())) {
            if (!(listener instanceof Button old)) continue;
            if (screen instanceof PauseScreen && old.getMessage().equals(CommonComponents.GUI_DISCONNECT)) {
                event.removeListener(old);
                event.addListener(quit(old, 0));
                return;
            }
            if (screen instanceof DisconnectedScreen && isBackButton(old.getMessage())) {
                int half = (old.getWidth() - 4) / 2;
                event.removeListener(old);
                var retry = new RowButton(old, 0, half, "svoentry.reconnect",
                        button -> Minecraft.getInstance().setScreen(new EntryScreen(true)));
                retry.active = Minecraft.getInstance().allowsMultiplayer();
                event.addListener(retry);
                event.addListener(quit(old, half + 4));
                return;
            }
        }
    }

    private static Button quit(Button row, int offset) {
        return new RowButton(row, offset, row.getWidth() - offset, "svoentry.quit",
                button -> Minecraft.getInstance().stop());
    }

    // DisconnectedScreen moves its layout on resize without re-initializing listeners.
    // Anchor rendering, hit testing and keyboard navigation to the original layout slot.
    private static final class RowButton extends Button {
        private final Button row;
        private final int offset;

        RowButton(Button row, int offset, int width, String key, OnPress action) {
            super(row.getX() + offset, row.getY(), width, row.getHeight(),
                    Component.translatable(key), action, DEFAULT_NARRATION);
            this.row = row;
            this.offset = offset;
        }

        @Override public int getX() { return row.getX() + offset; }
        @Override public int getY() { return row.getY(); }
    }

    private static boolean isBackButton(Component text) {
        return text.getContents() instanceof TranslatableContents translation
                && switch (translation.getKey()) {
                    case "gui.toMenu", "gui.toTitle", "gui.back" -> true;
                    default -> false;
                };
    }

    @SubscribeEvent
    public void onPlayerReviveSound(PlaySoundEvent event) {
        // Existing launcher installs may retain personal PlayerRevive music settings.
        if ("playerrevive".equals(event.getOriginalSound().getLocation().getNamespace())) {
            event.setSound(null);
        }
    }

    @SubscribeEvent
    public void onToast(ToastAddEvent event) {
        if (event.getToast() instanceof SystemToast system) {
            var id = system.getToken();
            if (id != SystemToast.SystemToastId.UNSECURE_SERVER_WARNING
                    && id != SystemToast.SystemToastId.PERIODIC_NOTIFICATION
                    && id != SystemToast.SystemToastId.NARRATOR_TOGGLE) {
                // Keep actionable system failures such as low disk space and missing resources.
                return;
            }
        }
        event.setCanceled(true);
    }
}
