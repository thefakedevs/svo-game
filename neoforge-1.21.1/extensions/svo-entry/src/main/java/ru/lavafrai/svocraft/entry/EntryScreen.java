package ru.lavafrai.svocraft.entry;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.Component;

/** Landing page for the dedicated SvoLauncher profile. A cancelled connection never loops. */
public final class EntryScreen extends Screen {
    static final String HOST = "play.svocraft.xyz";
    private static final int WIDTH = 224;
    private static final System.Logger LOG = System.getLogger("SvoCraft Entry");
    private boolean automatic;
    private boolean allowed;

    public EntryScreen(boolean automatic) {
        super(Component.literal("SvoCraft"));
        this.automatic = automatic;
    }

    @Override
    protected void init() {
        allowed = minecraft.allowsMultiplayer();
        int left = (width - WIDTH) / 2;
        int top = height / 2 + 10;
        if (!allowed) automatic = false;
        if (allowed && !automatic) {
            addRenderableWidget(Button.builder(Component.translatable("svoentry.connect"), button -> connect())
                    .bounds(left, top, WIDTH, 20).build());
        }
        addRenderableWidget(Button.builder(Component.translatable("svoentry.quit"), button -> minecraft.stop())
                .bounds(left, top + 24, WIDTH, 20).build());
    }

    @Override
    public void tick() {
        // Never start from init(), where setScreen is re-entrant on resize and pack reload.
        if (automatic && minecraft.screen == this && minecraft.getOverlay() == null) {
            automatic = false;
            connect();
        }
    }

    private void connect() {
        if (minecraft.screen != this || !minecraft.allowsMultiplayer()) return;
        // Let Minecraft resolve SRV on every attempt. Keep the domain for the virtual host.
        LOG.log(System.Logger.Level.INFO, "Connecting SvoCraft profile to " + HOST);
        var address = ServerAddress.parseString(HOST);
        var server = new ServerData("SvoCraft", HOST, ServerData.Type.OTHER);
        ConnectScreen.startConnecting(new EntryScreen(false), minecraft, address, server, false, null);
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        super.render(graphics, mouseX, mouseY, delta);
        int x = width / 2;
        int y = height / 2 - 47;
        graphics.drawCenteredString(font, title, x, y, 0xFFE6C770);
        graphics.drawCenteredString(font, HOST, x, y + 14, 0xFFC6D3DD);
        if (!allowed || automatic) {
            var text = Component.translatable(allowed ? "svoentry.pending" : "svoentry.blocked");
            int lineY = y + 31;
            for (var line : font.split(text, Math.min(300, width - 18))) {
                graphics.drawCenteredString(font, line, x, lineY, 0xFFFFFFFF);
                lineY += font.lineHeight + 1;
            }
        }
    }
}
