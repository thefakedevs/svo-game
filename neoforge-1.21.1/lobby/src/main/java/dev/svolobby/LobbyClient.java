package dev.svolobby;

import com.google.gson.*;
import dev.svolobby.art.PictureCache;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import static dev.svolobby.SvoLobby.*;
import static dev.svolobby.Round.Step.*;

final class LobbyClient implements ClientSink {
    private static final Gson JSON = new Gson();
    static Minecraft mc;
    static Round round;
    static LobbyServer.Layout layout;
    private static ClientLevel level;
    private static LobbyMedia media;
    private static boolean pendingVote;
    private static long tick, nextPoll, nextClick;

    LobbyClient() {
        var bus = NeoForge.EVENT_BUS;
        bus.addListener(LobbyClient::update);
        bus.addListener(LobbyClient::input);
        bus.addListener(RadioActionBar::tick);
        bus.addListener(StationRender::draw);
    }
    static boolean connected() {
        if (mc == null || mc.player == null || mc.level == null || mc.level.dimension() != Level.OVERWORLD ||
            mc.hasSingleplayerServer()) return false;
        var link = mc.getConnection();
        return link != null && link.hasChannel(Request.TYPE) && link.hasChannel(Device.TYPE) &&
            link.hasChannel(Bridge.TYPE) && link.hasChannel(Poster.TYPE);
    }
    static boolean valid() { return round != null && layout != null && level == mc.level && connected(); }
    static Station station() { return layout.station(); }
    static boolean aiming() {
        return valid() && station().radio() != null && station().radio().looking(mc.player, layout.range());
    }
    static PictureCache.Artwork picture(String id) { return media == null ? null : media.art().get(id); }
    static int artVersion() { return media == null ? 0 : System.identityHashCode(media.art()); }

    private static void clear() {
        if (mc.screen instanceof Panel) mc.setScreen(null);
        pendingVote = false;
        round = null;
        layout = null;
        if (media != null) {
            media.close(); media = null;
            StationRender.release();
            if (Panel.window != null) Panel.window.release();
        }
        nextPoll = nextClick = 0;
    }

    private static void update(ClientTickEvent.Post event) {
        mc = Minecraft.getInstance();
        tick++;
        var next = connected() ? mc.level : null;
        if (level != next) {
            clear();
            level = next;
        }
        if (level == null) return;
        if (layout != null && station().empty()) return;
        if (tick >= nextPoll) {
            boolean hello = layout == null;
            nextPoll = tick + (hello ? 40 : layout.pollTicks());
            send(action(hello ? "HELLO" : "STATUS"));
        }
        if (layout == null) return;
        if (media != null) media.tick(station().screen() != null && station().screen().near(mc.player, layout.distance()));
        if (round != null && System.nanoTime() - round.received > Math.max(8, layout.pollTicks()/5) * 1_000_000_000L) {
            clear();
            return;
        }
        if (round == null) return;
        if (mc.screen instanceof Panel panel &&
            (panel.kind == Menu.VOTE && !round.canVote() ||
             panel.kind == Menu.TEAM && (!round.canJoin() || round.phase != LIVE || station().radio() == null ||
                !station().radio().near(mc.player, layout.range() + 1)))) mc.setScreen(null);
        if (pendingVote && round.canVote() && mc.screen == null && mc.getOverlay() == null && mc.isWindowActive()) {
            pendingVote = false;
            mc.setScreen(new Panel(Menu.VOTE));
        }
    }

    @Override public void layout(byte[] data) {
        if (!connected() || level != mc.level) return;
        if (data[0] == 1) {
            if (media != null) media.video(data);
            return;
        }
        try {
            var next = JSON.fromJson(new String(data, StandardCharsets.UTF_8), LobbyServer.Layout.class);
            if (next.station() == null || next.pollTicks() < 5 || next.pollTicks() > 100 ||
                !(next.range() >= 1 && next.range() <= 8) || next.distance() < 8 || next.distance() > 256 ||
                next.program().playlist().size() > BroadcastFiles.MAX_SLOTS) return;
            if (layout != null && next.revision() == layout.revision()) return;
            // A width change needs only a transform. Keep the current video, ballot and ready sound state.
            if (layout != null && station().width() != next.station().width() &&
                Objects.equals(station().radio(), next.station().radio()) && Objects.equals(station().screen(), next.station().screen()) &&
                next.program().equals(layout.program())) {
                layout = next;
                nextPoll = tick + next.pollTicks();
                return;
            }
            clear();
            layout = next;
            nextPoll = tick + next.pollTicks();
            if (!station().empty()) media = new LobbyMedia(mc, next.program());
        } catch (Exception e) { LOG.warn("Cannot load lobby layout ({})", e.getClass().getSimpleName()); }
    }
    @Override public void picture(byte[] data) {
        if (media != null && level == mc.level && connected()) media.picture(data);
    }
    @Override public void state(byte[] data) {
        if (layout == null || station().empty() || !connected() || level != mc.level) return;
        try {
            var snapshot = JSON.fromJson(new String(data, StandardCharsets.UTF_8), Round.Snapshot.class);
            var prior = round;
            if (prior != null && prior.snapshot.now() > snapshot.now()) return;
            var next = new Round(snapshot, prior);
            round = next;
            if (snapshot.error() != null) mc.gui.setOverlayMessage(Component.literal(snapshot.error()).withColor(0xffad81), false);
            if (!next.canVote()) pendingVote = false;
            else if (prior == null || !prior.ready || !Objects.equals(prior.state.votingId(), next.state.votingId())) {
                pendingVote = true;
                cue("call");
            }
            if (next.phase == LOADING && next.state.committed() && prior != null && prior.phase != LOADING) cue("start");
            if (prior != null && mc.screen instanceof Panel &&
                (prior.phase != next.phase || !Objects.equals(next.state.matchId(), prior.state.matchId()) ||
                 !Objects.equals(next.state.votingId(), prior.state.votingId()) || !next.ready && prior.ready)) mc.setScreen(null);
        } catch (Exception e) { LOG.warn("Invalid lobby state ({})", e.getClass().getSimpleName()); }
    }
    static JsonObject action(String name) {
        var request = new JsonObject();
        request.addProperty("action", name);
        return request;
    }
    static void send(JsonObject request) {
        if (level != null && level == mc.level && connected())
            PacketDistributor.sendToServer(new Request(request.toString().getBytes(StandardCharsets.UTF_8)));
    }
    static void setReady(boolean value) {
        if (!valid() || !round.has("READY") || round.ready == value) return;
        var request = action("READY");
        request.addProperty("ready", value);
        send(request);
    }
    static void vote(int index) {
        if (!valid() || !round.canVote() || index < 0 || index >= round.ballot.count) return;
        var request = action("VOTE");
        request.addProperty("votingId", round.state.votingId());
        request.addProperty("preset", round.ballot.options[index].id());
        send(request);
    }
    static void join(int index) {
        if (!valid() || !round.canJoin() || index >= 0 && !round.allowed(index)) return;
        var request = action("JOIN");
        request.addProperty("matchId", round.state.matchId());
        if (index >= 0) request.addProperty("team", round.sides.get(index).id());
        send(request);
    }
    static void tone(float pitch) { mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, pitch)); }
    static void cue(String name) {
        var event = SoundEvent.createVariableRangeEvent(ResourceLocation.fromNamespaceAndPath("svolobby", name));
        mc.getSoundManager().play(SimpleSoundInstance.forUI(event, 1f, .93f));
    }
    private static void input(InputEvent.InteractionKeyMappingTriggered event) {
        if (!valid() || mc.screen != null || mc.getOverlay() != null || !event.isUseItem() ||
            event.getHand() != InteractionHand.MAIN_HAND) return;
        var hint = RadioHint.forPlayer(round, aiming(), mc.player.getMainHandItem().isEmpty(), Screen.hasShiftDown());
        if (hint == null || hint == RadioHint.CONFIRMED || hint == RadioHint.LOADING ||
            hint == RadioHint.ASSIGNED || hint == RadioHint.QUEUED || hint == RadioHint.RESULT) return;
        event.setCanceled(true);
        event.setSwingHand(false);
        if (tick < nextClick) return;
        nextClick = tick + 5;
        switch (hint) {
            case WITHDRAW -> {
                if (Screen.hasShiftDown()) { setReady(false); tone(.81f); }
            }
            case READY, JOIN_VOTE, JOIN_DRAFT -> { setReady(true); tone(1.17f); }
            case OPEN_VOTE -> { pendingVote = false; mc.setScreen(new Panel(Menu.VOTE)); }
            case QUEUE -> join(-1);
            case TEAM -> { mc.setScreen(new Panel(Menu.TEAM)); tone(1.03f); }
            default -> { }
        }
    }
}
