package ru.lavafrai.svocraft.entryprobe;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.PanoramaRenderer;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;

/** Separate local scenario: same entry screen, controlled clock and actual resource reload. */
public final class PanoramaProbe {
    private static final String EXTERNAL = "file/ulyupinsk-winter-panorama-1.21.1.zip";
    private static final String BROKEN = "file/panorama-broken-test.zip";
    private static LocalTime time = LocalTime.MIDNIGHT;
    private static Screen menu;
    private final String[] shots = {"night", "day", "before-transition", "transition", "sunset", "late-night", "midnight",
            "external", "reload-day", "reload-transition", "fallback", "recovered"};
    private int step, frames, ticks;
    private boolean tookShot;
    private float spin = Float.NaN;
    private CompletableFuture<Void> reload;

    public static boolean enabled() { return Boolean.getBoolean("svo.probe.panorama"); }
    public static LocalTime time() { return time; }

    public static void open(Screen parent, Minecraft mc) {
        menu = parent;
        mc.setScreen(parent);
    }

    private static void check(boolean valid, String test) {
        if (!valid) throw new AssertionError("PANORAMA FAIL " + test);
        System.out.println("PANORAMA PASS " + test);
    }

    private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static Set<String> resident(Minecraft mc) throws ReflectiveOperationException {
        var textures = (Map<?, ?>) field(TextureManager.class, "byPath").get(mc.getTextureManager());
        Set<String> result = new HashSet<>();
        for (Object key : textures.keySet()) {
            var id = (ResourceLocation) key;
            String path = id.getPath();
            if (path.matches("textures/gui/title/background/panorama_[0-5]\\.png")) result.add("00/" + path.substring(path.length()-14));
            else if (id.getNamespace().equals("svoentry") && path.startsWith("textures/gui/panorama/")) {
                result.add(path.substring("textures/gui/panorama/".length()));
            }
        }
        return result;
    }

    private static Set<String> faces(String... phases) {
        Set<String> result = new HashSet<>();
        for (String phase : phases) for (int i = 0; i < 6; i++) result.add(phase + "/panorama_" + i + ".png");
        return result;
    }

    private void verify(Minecraft mc) throws Exception {
        var expected = switch (step) {
            case 0, 5, 6, 7, 10 -> faces("00");
            case 1, 8, 11 -> faces("12");
            case 2 -> faces("15");
            case 3, 9 -> faces("15", "18");
            case 4 -> faces("18");
            default -> throw new AssertionError(step);
        };
        check(resident(mc).equals(expected), shots[step] + " textures " + resident(mc));
        var glfw = Class.forName("org.lwjgl.glfw.GLFW");
        int focusAttribute = glfw.getField("GLFW_FOCUSED").getInt(null);
        boolean focused = (Integer) glfw.getMethod("glfwGetWindowAttrib", long.class, int.class)
                .invoke(null, mc.getWindow().getWindow(), focusAttribute) != 0;
        check(!mc.mouseHandler.isMouseGrabbed() && !focused, shots[step] + " no mouse or focus"
                + " (mouse=" + mc.mouseHandler.isMouseGrabbed() + ", focused=" + focused + ")");
        PanoramaRenderer renderer = (PanoramaRenderer) field(Screen.class, "PANORAMA").get(null);
        float currentSpin = field(PanoramaRenderer.class, "spin").getFloat(renderer);
        if (step > 0 && step < 7) {
            float delta = (currentSpin - spin + 360) % 360;
            check(delta > 0 && delta < 30, shots[step] + " preserves rotation " + delta);
        }
        spin = currentSpin;
        var id = ResourceLocation.withDefaultNamespace("textures/gui/title/background/panorama_0.png");
        var source = mc.getResourceManager().getResource(id).orElseThrow().sourcePackId();
        check(source.equals(step == 7 ? EXTERNAL : "mod/svoentry"), shots[step] + " resource " + source);
    }

    @SubscribeEvent
    public void draw(ScreenEvent.Render.Post event) {
        var mc = Minecraft.getInstance();
        if (event.getScreen() != menu || mc.getOverlay() != null || tookShot || step >= shots.length) return;
        if (++frames < 30) return;
        try {
            verify(mc);
            Screenshot.grab(mc.gameDirectory, shots[step] + ".png", mc.getMainRenderTarget(),
                    message -> System.out.println("PANORAMA screenshot " + message.getString()));
            tookShot = true;
        } catch (Throwable failure) {
            failure.printStackTrace();
            mc.stop();
        }
    }

    @SubscribeEvent
    public void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (menu == null) return;
        try {
            if (++ticks > 2000) throw new AssertionError("PANORAMA FAIL timed out");
            if (step == shots.length) {
                if (!resident(mc).isEmpty()) return;
                check(true, "textures released on screen closure");
                System.out.println("PANORAMA DONE");
                mc.stop();
                return;
            }
            if (!tookShot || !Files.isRegularFile(mc.gameDirectory.toPath().resolve("screenshots/" + shots[step] + ".png"))) return;
            frames = 0;
            tookShot = false;
            step++;
            switch (step) {
                case 1 -> time = LocalTime.NOON;
                case 2 -> time = LocalTime.of(17, 20);
                case 3 -> time = LocalTime.of(17, 25);
                case 4 -> time = LocalTime.of(18, 0);
                case 5 -> time = LocalTime.of(23, 59, 59);
                case 6 -> time = LocalTime.MIDNIGHT;
                case 7 -> {
                    time = LocalTime.NOON;
                    var packs = new ArrayList<>(mc.getResourcePackRepository().getSelectedIds());
                    packs.add(EXTERNAL);
                    mc.getResourcePackRepository().setSelected(packs);
                    reload = mc.reloadResourcePacks();
                }
                case 8 -> {
                    check(reload.isDone() && !reload.isCompletedExceptionally(), "external reload complete");
                    var packs = new ArrayList<>(mc.getResourcePackRepository().getSelectedIds());
                    packs.remove(EXTERNAL);
                    mc.getResourcePackRepository().setSelected(packs);
                    reload = mc.reloadResourcePacks();
                }
                case 9 -> {
                    check(reload.isDone() && !reload.isCompletedExceptionally(), "built-in reload complete");
                    time = LocalTime.of(17, 25);
                }
                case 10 -> {
                    time = LocalTime.NOON;
                    var packs = new ArrayList<>(mc.getResourcePackRepository().getSelectedIds());
                    packs.add(BROKEN);
                    mc.getResourcePackRepository().setSelected(packs);
                    reload = mc.reloadResourcePacks();
                }
                case 11 -> {
                    check(reload.isDone() && !reload.isCompletedExceptionally(), "broken face reload complete");
                    var packs = new ArrayList<>(mc.getResourcePackRepository().getSelectedIds());
                    packs.remove(BROKEN);
                    mc.getResourcePackRepository().setSelected(packs);
                    reload = mc.reloadResourcePacks();
                }
                case 12 -> {
                    check(reload.isDone() && !reload.isCompletedExceptionally(), "fallback recovered after reload");
                    var listeners = new ArrayList<net.minecraft.client.gui.components.events.GuiEventListener>();
                    listeners.add(Button.builder(CommonComponents.GUI_DISCONNECT, b -> {}).bounds(32, 90, 204, 20).build());
                    listeners.add(Button.builder(Component.translatable("flashback.recording_controls.start"), b -> {}).bounds(32, 60, 204, 20).build());
                    NeoForge.EVENT_BUS.post(new ScreenEvent.Init.Post(new PauseScreen(true), listeners, listeners::add, listeners::remove));
                    check(listeners.size() == 1, "Flashback recording control filtered");
                    mc.setScreen(new Screen(Component.empty()) {
                        @Override public void renderBackground(net.minecraft.client.gui.GuiGraphics g, int x, int y, float partial) {}
                    });
                }
                default -> throw new AssertionError(step);
            }
        } catch (Throwable failure) {
            failure.printStackTrace();
            mc.stop();
        }
    }
}
