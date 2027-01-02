package ru.lavafrai.svocraft.entryprobe;

import java.util.List;
import java.util.ArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.components.toasts.AdvancementToast;
import net.minecraft.client.gui.components.toasts.RecipeToast;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.components.toasts.Toast;
import net.minecraft.client.gui.components.toasts.TutorialToast;
import net.minecraft.client.gui.screens.AccessibilityOnboardingScreen;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.tutorial.TutorialSteps;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ConfigTracker;
import net.neoforged.fml.config.ModConfigs;
import java.nio.file.Files;
import de.maxhenkel.voicechat.VoicechatClient;
import de.maxhenkel.voicechat.gui.onboarding.OnboardingManager;
import de.maxhenkel.voicechat.voice.client.MicrophoneActivationType;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.client.event.ToastAddEvent;
import net.neoforged.neoforge.client.event.sound.PlaySoundEvent;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.neoforged.neoforge.common.NeoForge;

@Mod(value = "entryprobe", dist = Dist.CLIENT)
public final class EntryProbe {
    private static final String HOST = "play.svocraft.xyz";
    private static int attempts;
    private static Screen resume;
    private int ticks;
    private int held;
    private int step;
    private Screen rendered;
    private int frames;
    private java.util.concurrent.CompletableFuture<List<com.mojang.authlib.GameProfile>> profiles;

    @SubscribeEvent
    public void onDraw(ScreenEvent.Render.Post event) {
        if (rendered != event.getScreen()) {
            rendered = event.getScreen();
            frames = 0;
        }
        frames++;
    }

    public EntryProbe() {
        if (PanoramaProbe.enabled()) NeoForge.EVENT_BUS.register(new PanoramaProbe());
        else NeoForge.EVENT_BUS.register(this);
    }

    private static void check(boolean value, String test) {
        if (!value) throw new AssertionError("ENTRY FAIL " + test);
        System.out.println("ENTRY PASS " + test);
    }

    public static void observe(Screen parent, Minecraft mc, ServerAddress address, ServerData data) {
        check(HOST.equals(address.getHost()) && address.getPort() == 25565 && HOST.equals(data.ip),
                "domain + default port for SRV");
        if (PanoramaProbe.enabled()) {
            PanoramaProbe.open(parent, mc);
            return;
        }
        attempts++;
        resume = parent;
        mc.setScreen(new DisconnectedScreen(parent, Component.translatable("connect.failed"),
                Component.translatable("disconnect.timeout")));
    }

    private static boolean blocked(Toast toast) {
        return NeoForge.EVENT_BUS.post(new ToastAddEvent(toast)).isCanceled();
    }

    private static boolean soundBlocked(String id) {
        var sound = SimpleSoundInstance.forUI(SoundEvent.createVariableRangeEvent(ResourceLocation.parse(id)), 1F);
        // Dispatch only the event. Never play the sound or access a real speaker.
        return NeoForge.EVENT_BUS.post(new PlaySoundEvent(null, sound)).getSound() == null;
    }

    private static List<Button> buttons(Screen screen, String key) {
        return screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b -> b.getMessage().getContents() instanceof TranslatableContents t && key.equals(t.getKey())).toList();
    }

    private static void grab(Minecraft mc, String name) {
        Screenshot.grab(mc.gameDirectory, name + ".png", mc.getMainRenderTarget(),
                message -> System.out.println("ENTRY screenshot " + name));
    }

    private static void routing(Minecraft mc, Screen next) {
        ScreenEvent.Opening event = NeoForge.EVENT_BUS.post(new ScreenEvent.Opening(mc.screen, next));
        check(event.getNewScreen().getClass().getName().equals("ru.lavafrai.svocraft.entry.EntryScreen"),
                "redirect " + next.getClass().getSimpleName());
    }

    private static void checkVoiceSettings() {
        var client = VoicechatClient.CLIENT_CONFIG;
        var activation = client.microphoneActivationType.get();
        var finished = client.onboardingFinished.get();
        var muted = client.muted.get();
        var disabled = client.disabled.get();
        try {
            client.onboardingFinished.set(false);
            client.microphoneActivationType.set(MicrophoneActivationType.PTT);
            check(OnboardingManager.isOnboarding(), "offer microphone setup on first PTT login");
            client.microphoneActivationType.set(MicrophoneActivationType.VOICE);
            check(OnboardingManager.isOnboarding(), "preserve opt-in to voice activation");
            client.onboardingFinished.set(true);
            check(!OnboardingManager.isOnboarding(), "keep completed voice setup");
            check(client.muted.get().equals(muted) && client.disabled.get().equals(disabled),
                    "keep mute and disabled settings");
        } finally {
            client.microphoneActivationType.set(activation);
            client.onboardingFinished.set(finished);
        }
    }

    @SubscribeEvent
    public void onTick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.getOverlay() != null || mc.screen == null) return;
        try {
            if (++ticks > (profiles == null ? 400 : 1300) || mc.screen instanceof AccessibilityOnboardingScreen) {
                throw new AssertionError("unexpected screen " + mc.screen.getClass().getName()
                        + " attempts=" + attempts + " allowed=" + mc.allowsMultiplayer());
            }
            if (rendered != mc.screen || frames < 4) return;
            if (step == 0 && mc.screen instanceof DisconnectedScreen && ++held >= 14) {
                check(attempts == 1, "one automatic attempt");
                var expectedScale = Integer.getInteger("svo.probe.guiScale");
                if (expectedScale != null) {
                    var window = mc.getWindow();
                    check(expectedScale.equals(mc.options.guiScale().get())
                                    && window.getGuiScale() == window.calculateScale(expectedScale, mc.isEnforceUnicode()),
                            "GUI scale " + expectedScale + " (rendered " + window.getGuiScale() + ")");
                    mc.options.save();
                }
                check(!mc.options.onboardAccessibility && mc.options.joinedFirstServer
                        && mc.options.hideBundleTutorial && mc.options.tutorialStep == TutorialSteps.NONE, "tutorials off");
                check(blocked(new TutorialToast(TutorialToast.Icons.MOVEMENT_KEYS, Component.literal("test"), null, false)), "tutorial toast");
                check(blocked(new AdvancementToast(null)), "advancement toast");
                check(blocked(new RecipeToast(null)), "recipe toast");
                check(blocked(new SystemToast(SystemToast.SystemToastId.UNSECURE_SERVER_WARNING,
                        Component.literal("test"), null)), "unsigned chat notification hidden");
                check(!blocked(new SystemToast(SystemToast.SystemToastId.LOW_DISK_SPACE, Component.literal("test"), null)), "keep system error");
                check(soundBlocked("playerrevive:death") && soundBlocked("playerrevive:revived")
                        && soundBlocked("playerrevive:tension") && soundBlocked("playerrevive:hightension")
                        && !soundBlocked("minecraft:entity.player.hurt") && !soundBlocked("tacz:gun"),
                        "PlayerRevive namespace only");
                if (ModList.get().isLoaded("suppressionmod")) {
                    var name = "suppressionmod-server.toml";
                    var config = ModConfigs.getFileMap().get(name);
                    var data = Files.readAllBytes(mc.gameDirectory.toPath().resolve("config").resolve(name));
                    for (int i = 0; i < 3; i++) ConfigTracker.acceptSyncedConfig(config, data);
                    check(config.getLoadedConfig() != null, "suppression config sync on login and transfers");
                }
                checkVoiceSettings();
                routing(mc, new TitleScreen());
                routing(mc, new JoinMultiplayerScreen(mc.screen));
                routing(mc, new SelectWorldScreen(mc.screen));
                var retry = buttons(mc.screen, "svoentry.reconnect");
                check(retry.size() == 1 && retry.getFirst().active && buttons(mc.screen, "svoentry.quit").size() == 1,
                        "retry and quit");
                var button = retry.getFirst();
                check(mc.font.width(button.getMessage()) <= button.getWidth() - 6, "retry label fits");
                int x = button.getX();
                var width = mc.screen.width;
                mc.screen.resize(mc, width + 100, mc.screen.height);
                check(button.getX() == x + 50, "retry moves with resize");
                mc.screen.resize(mc, width, mc.screen.height);
                var listeners = new ArrayList<GuiEventListener>();
                listeners.add(Button.builder(CommonComponents.GUI_DISCONNECT, b -> {}).bounds(32, 90, 204, 20).build());
                NeoForge.EVENT_BUS.post(new ScreenEvent.Init.Post(new PauseScreen(true), listeners,
                        listeners::add, listeners::remove));
                check(listeners.size() == 1 && listeners.getFirst() instanceof Button quit &&
                        quit.getMessage().equals(Component.translatable("svoentry.quit")), "pause exits application");
                grab(mc, "lost");
                retry.getFirst().onPress();
                step++;
                held = 0;
            } else if (step == 1 && mc.screen instanceof DisconnectedScreen && ++held >= 10) {
                check(attempts == 2, "one retry");
                // Open the actual Minecraft layout without starting a network connection.
                var constructor = ConnectScreen.class.getDeclaredConstructor(Screen.class, Component.class);
                constructor.setAccessible(true);
                mc.setScreen(constructor.newInstance(resume, Component.translatable("connect.failed")));
                step = 12;
                held = 0;
            } else if (step == 12 && mc.screen instanceof ConnectScreen screen && ++held >= 5) {
                int width = screen.width;
                int height = screen.height;
                for (int h : new int[]{240, 360, 540, 720, 1080}) {
                    screen.resize(mc, width, h);
                    var cancel = buttons(screen, "gui.cancel").getFirst();
                    check(cancel.getY() - (h / 2 - 50 + mc.font.lineHeight) >= 12
                            && cancel.getY() + cancel.getHeight() < h, "Cancel clear of status at height " + h);
                }
                screen.resize(mc, width, height);
                step = 13;
                held = 0;
            } else if (step == 13 && mc.screen instanceof ConnectScreen && ++held >= 5) {
                grab(mc, "connecting");
                buttons(mc.screen, "gui.cancel").getFirst().onPress();
                check(mc.screen == resume, "Cancel returns to the manual entry screen");
                step = 2;
                held = 0;
            } else if (step == 2 && ++held >= 16) {
                check(attempts == 2 && !mc.screen.shouldCloseOnEsc()
                        && buttons(mc.screen, "svoentry.connect").size() == 1, "cancel has no retry loop");
                grab(mc, "cancel");
                if (!Boolean.getBoolean("svo.probe.extras") && !Files.isRegularFile(java.nio.file.Path.of("skin-profiles.txt"))) {
                    mc.setScreen(new net.minecraft.client.gui.screens.ReceivingLevelScreen(
                            () -> false, net.minecraft.client.gui.screens.ReceivingLevelScreen.Reason.OTHER));
                    step = 10;
                    held = 0;
                    return;
                }
                if (Files.isRegularFile(java.nio.file.Path.of("skin-profiles.txt"))) {
                    profiles = SkinProbe.load(mc);
                    step++;
                    held = 0;
                    return;
                }
                step = 5;
                held = 0;
            } else if (step == 3 && profiles != null && profiles.isDone()) {
                mc.setScreen(new SkinProbe(profiles.join()));
                step++;
            } else if (step == 4 && mc.screen instanceof SkinProbe probe && probe.ready() && ++held >= 30) {
                grab(mc, "skins");
                step++;
            } else if (step == 5 && ++held >= 40) {
                if (!Boolean.getBoolean("svo.probe.extras")) {
                    finish(mc);
                    return;
                }
                ClientExtrasProbe.open(mc);
                held = 0;
                step++;
            } else if (step == 6 && ++held >= 20) {
                grab(mc, "voice");
                mc.getWindow().toggleFullScreen();
                held = 0;
                step++;
            } else if (step == 7 && ++held >= 35) {
                check(ClientExtrasProbe.mode().equals("BORDERLESS"), "F11 borderless mode");
                grab(mc, "borderless");
                mc.getWindow().toggleFullScreen();
                held = 0;
                step++;
            } else if (step == 8 && ++held >= 35) {
                check(ClientExtrasProbe.mode().equals("OFF"), "F11 windowed mode restored");
                finish(mc);
            } else if (step == 10 && ++held >= 18) {
                grab(mc, "loading");
                step = 11;
                held = 0;
            } else if (step == 11 && ++held >= 14) {
                finish(mc);
            }
        } catch (Throwable failure) {
            System.out.println("ENTRY FAIL " + failure);
            failure.printStackTrace();
            mc.stop();
        }
    }

    private void finish(Minecraft mc) {
        step = 9;
        System.out.println("ENTRY DONE");
        mc.stop();
    }
}
