package dev.svocraft.test.session;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientChatReceivedEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;

/** Local-only demo client. Not included in the published mods. */
@Mod(value = "svosessionprobe", dist = Dist.CLIENT)
public final class SessionProbe {
    private final String address = System.getProperty("svo.session.address", "");
    private boolean started;
    private boolean tab;
    private net.minecraft.client.KeyMapping throttle;
    private int ticks;
    private int seq;
    private int wait;
    private int ready;
    private String photo;
    private java.lang.reflect.Field boundary;
    private Object lastBoundary;

    public SessionProbe() {
        if (!address.matches("127[.]0[.]0[.]1:[0-9]{1,5}")) throw new AssertionError("Localhost only");
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, this::screen);
        NeoForge.EVENT_BUS.addListener(this::tick);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, this::incoming);
    }

    private void screen(ScreenEvent.Opening event) {
        var next = event.getNewScreen();
        if (next != null && next.getClass().getName().equals("ru.lavafrai.svocraft.entry.EntryScreen")) {
            event.setNewScreen(new Screen(Component.literal("Loopback")) {
                @Override public void tick() {
                    if (started || minecraft.getOverlay() != null) return;
                    started = true;
                    var server = new ServerData("Loopback", address, ServerData.Type.OTHER);
                    ConnectScreen.startConnecting(this, minecraft, ServerAddress.parseString(address), server, false, null);
                }
            });
        }
    }

    private void incoming(ClientChatReceivedEvent event) {
        System.out.println("SESSION CHAT " + event.getMessage().getString());
    }

    // Read the released HUD after normal packet handling, without replacing the network handler.
    private void boundary(Minecraft mc) throws ReflectiveOperationException {
        Object current = boundary.get(null);
        if (lastBoundary != current) {
            lastBoundary = current;
            System.out.println("SESSION BOUNDS " + ticks + " " + current
                    + " mounted=" + mc.player.isPassenger() + " alive=" + mc.player.isAlive());
        }
    }

    private void status(Minecraft mc) {
        var player = mc.player;
        var menu = player.containerMenu;
        var first = menu.slots.isEmpty() ? "none" : menu.slots.getFirst().getItem().toString();
        System.out.println("SESSION STATUS " + player.position() + " yaw=" + player.getYRot()
                + " pitch=" + player.getXRot() + " " + mc.gameMode.getPlayerMode()
                + " " + menu.getClass().getSimpleName() + " first=" + first
                + " screen=" + (mc.screen == null ? "-" : mc.screen.getClass().getSimpleName()));
        for (var entry : mc.getConnection().getOnlinePlayers()) {
            var name = entry.getTabListDisplayName();
            var out = new StringBuilder("SESSION TAB " + entry.getProfile().getName() + " ");
            if (name != null) name.visit((style, s) -> {
                if (!s.isBlank()) out.append(s).append("=").append(style.getColor()).append(" ");
                return Optional.empty();
            }, Style.EMPTY);
            System.out.println(out);
        }
    }

    private void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (++ticks % 4 == 0 && Files.exists(Path.of("finish"))) {
            mc.stop();
            return;
        }
        if (mc.player == null || mc.getConnection() == null || mc.gameMode == null || mc.level == null) {
            ready = 0;
            return;
        }
        if (mc.getCurrentServer() == null || !address.equals(mc.getCurrentServer().ip))
            throw new AssertionError("Wrong server");
        if (++ready == 25) System.out.println("SESSION READY");
        mc.options.keyPlayerList.setDown(tab);
        try {
            if (throttle != null) {
                boolean riding = mc.player.isPassenger() && mc.player.isAlive() && mc.screen == null;
                throttle.setDown(riding);
                if (!riding) throttle = null;
            }
            if (boundary != null) boundary(mc);
            if (ready < 25 || mc.getOverlay() != null || --wait > 0) return;
            if (photo != null) {
                try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
                    image.writeToFile(Path.of("screenshots", photo + ".png"));
                }
                System.out.println("SESSION SHOT " + photo);
                photo = null;
            }
            if (ticks % 2 != 0) return;
            var file = Path.of("ops", Integer.toString(seq));
            if (!Files.isRegularFile(file)) return;
            var op = Files.readString(file).strip().split(" ", 2);
            String arg = op.length == 1 ? "" : op[1];
            switch (op[0]) {
                case "parachute" -> {
                    // Same request as SBW's key binding. The server checks equipment, speed and fall distance.
                    Object packet = Class.forName("com.atsuishio.superbwarfare.network.message.send.ParachuteMessage")
                            .getField("INSTANCE").get(null);
                    net.neoforged.neoforge.network.PacketDistributor.sendToServer(
                            (net.minecraft.network.protocol.common.custom.CustomPacketPayload) packet);
                }
                case "canopy" -> {
                    var item = Class.forName("com.atsuishio.superbwarfare.item.curio.ParachuteItem");
                    var open = item.getMethod("isParachuteOpen", net.minecraft.world.entity.LivingEntity.class);
                    System.out.println("SESSION CANOPY " + open.invoke(null, mc.player)
                            + " y=" + mc.player.getY() + " dy=" + mc.player.getDeltaMovement().y);
                }
                case "throttle" -> {
                    if (throttle != null) throttle.setDown(false);
                    throttle = null;
                    if (!arg.equals("off")) {
                        String name = switch (arg) {
                            case "on" -> "MOVE_FORWARD";
                            case "down" -> "MOVE_BACKWARD";
                            default -> throw new IllegalArgumentException(arg);
                        };
                        throttle = (net.minecraft.client.KeyMapping)
                                Class.forName("com.atsuishio.superbwarfare.init.ModKeyMappings")
                                        .getField(name).get(null);
                    }
                    System.out.println("SESSION THROTTLE " + arg);
                }
                case "bounds" -> {
                    if (arg.equals("off")) boundary = null;
                    else {
                        boundary = Class.forName("ru.lavafrai.svogame.gameMod.ctf.client.CtfBoundaryHud")
                                .getDeclaredField("state");
                        boundary.setAccessible(true);
                        lastBoundary = null;
                    }
                }
                case "respawn" -> {
                    if (!mc.player.isAlive()) mc.player.respawn();
                }
                case "camera" -> mc.options.setCameraType(net.minecraft.client.CameraType.valueOf(arg));
                case "chat" -> mc.getConnection().sendChat(arg);
                case "tell" -> mc.getConnection().sendCommand("tell " + arg);
                case "team" -> mc.getConnection().sendCommand("svo team " + arg);
                case "show" -> mc.setScreen(new ChatScreen(""));
                case "close" -> {
                    if (mc.player.containerMenu != mc.player.inventoryMenu) mc.player.closeContainer();
                    mc.setScreen(null);
                    tab = false;
                    mc.options.hideGui = false;
                }
                case "hud" -> mc.options.hideGui = arg.equals("off");
                case "tab" -> tab = arg.equals("on");
                case "clear" -> mc.gui.getChat().clearMessages(true);
                case "use", "break", "read" -> {
                    String[] coords = arg.split(" ");
                    var pos = new BlockPos(Integer.parseInt(coords[0]), Integer.parseInt(coords[1]), Integer.parseInt(coords[2]));
                    if (op[0].equals("use")) {
                        var hit = new BlockHitResult(Vec3.atCenterOf(pos).add(.5, 0, 0), Direction.EAST, pos, false);
                        mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
                    }
                    if (op[0].equals("break")) mc.gameMode.startDestroyBlock(pos, Direction.UP);
                    System.out.println("SESSION BLOCK " + pos.toShortString() + " " + mc.level.getBlockState(pos));
                }
                case "info" -> status(mc);
                case "wait" -> wait = Integer.parseInt(arg);
                case "shot" -> {
                    if (!arg.matches("[a-zA-Z0-9_-]+")) throw new IllegalArgumentException(arg);
                    photo = arg;
                    wait = 6;
                }
                default -> throw new IllegalArgumentException(op[0]);
            }
            System.out.println("SESSION OP " + seq++ + " " + op[0]);
        } catch (IOException | ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
