package ru.lavafrai.svocraft.entryprobe;

import com.mojang.authlib.GameProfile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerSkinWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.network.chat.Component;

/** Test-only. Looks up public signed profiles through the same authlib agent as the launcher. */
final class SkinProbe extends Screen {
    private final List<GameProfile> profiles;
    private final List<PlayerInfo> players = new ArrayList<>();
    private final List<CompletableFuture<PlayerSkin>> skins = new ArrayList<>();
    private boolean checked;

    static CompletableFuture<List<GameProfile>> load(Minecraft mc) throws Exception {
        var ids = Files.readAllLines(Path.of("skin-profiles.txt"));
        return CompletableFuture.supplyAsync(() -> ids.stream().map(line -> {
            var id = UUID.fromString(line);
            var result = mc.getMinecraftSessionService().fetchProfile(id, true);
            if (result == null || !result.profile().getId().equals(id)
                    || result.profile().getProperties().get("textures").stream().noneMatch(p -> p.hasSignature())) {
                throw new IllegalStateException("Public signed profile unavailable");
            }
            return result.profile();
        }).toList());
    }

    SkinProbe(List<GameProfile> profiles) {
        super(Component.literal("SvoCraft"));
        this.profiles = profiles;
        var mc = Minecraft.getInstance();
        for (var profile : profiles) {
            players.add(new PlayerInfo(profile, false));
            skins.add(mc.getSkinManager().getOrLoad(profile));
        }
    }

    @Override protected void init() {
        int w = Math.min(140, width / profiles.size());
        for (int i = 0; i < profiles.size(); i++) {
            var view = new PlayerSkinWidget(w, height - 60, minecraft.getEntityModels(), players.get(i)::getSkin);
            view.setPosition((width - w * profiles.size()) / 2 + i * w, 26);
            addRenderableWidget(view);
        }
    }

    boolean ready() {
        if (checked) return true;
        if (!skins.stream().allMatch(CompletableFuture::isDone)) return false;
        var seen = new HashSet<String>();
        for (int i = 0; i < skins.size(); i++) {
            var loaded = skins.get(i).join();
            var shown = players.get(i).getSkin();
            if (!shown.texture().equals(loaded.texture()) || shown.textureUrl() == null || !shown.secure()
                    || !seen.add(shown.texture().toString())) {
                throw new AssertionError("PlayerInfo used an insecure, duplicate or default skin, secure=" + shown.secure());
            }
            System.out.printf("ENTRY PASS peer skin %d secure=%s model=%s%n", i, shown.secure(), shown.model());
        }
        checked = true;
        return true;
    }

    @Override public void render(GuiGraphics graphics, int x, int y, float delta) {
        graphics.fill(0, 0, width, height, 0xff17212b);
        super.render(graphics, x, y, delta);
        int w = Math.min(140, width / profiles.size());
        for (int i = 0; i < profiles.size(); i++) {
            graphics.drawCenteredString(font, profiles.get(i).getName(), (width - w * profiles.size()) / 2 + i * w + w / 2,
                    height - 22, 0xffdfedf6);
        }
    }
}
