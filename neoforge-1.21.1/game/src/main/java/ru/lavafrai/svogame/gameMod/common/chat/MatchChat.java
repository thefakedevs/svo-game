package ru.lavafrai.svogame.gameMod.common.chat;

import java.util.Iterator;
import java.util.List;
import java.util.function.Predicate;
import javax.annotation.Nullable;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import ru.lavafrai.svogame.gameMod.shared.api.SvoTeamAssignment;
import ru.lavafrai.svogame.gameMod.shared.api.SvoTeamResolver;

/** Built once on the server thread, after vanilla validation, moderation and chat decoration. */
public record MatchChat(ServerPlayer author, String mode, @Nullable String side,
                        PlayerChatMessage message, ChatType.Bound type) implements Predicate<ServerPlayer> {
    private static final ResourceKey<ChatType> CHANNEL = ResourceKey.create(Registries.CHAT_TYPE,
            ResourceLocation.fromNamespaceAndPath("svocraft", "channel"));

    public enum Channel { TEAM, GLOBAL, NO_SIDE, EMPTY }

    public static Channel channel(String raw, boolean inMatch, SvoTeamAssignment member) {
        if (raw.isBlank() || raw.startsWith("!") && raw.substring(1).isBlank()) return Channel.EMPTY;
        if (!inMatch || member.getObserver() || raw.startsWith("!")) return Channel.GLOBAL;
        return member.getTeamId() == null ? Channel.NO_SIDE : Channel.TEAM;
    }

    /** Do not turn a team message into a broadcast during a roster transition. */
    @Nullable
    public static MatchChat route(ServerPlayer player, PlayerChatMessage original, ChatType.Bound vanilla) {
        var mode = SvoTeamResolver.activeMode(player.server);
        boolean active = !SvoTeamResolver.DEFAULT_MODE.equals(mode);
        var member = active ? SvoTeamResolver.resolve(player, mode) : SvoTeamAssignment.SOLO;
        String raw = original.signedContent();
        var channel = channel(raw, active, member);
        if (channel == Channel.EMPTY || channel == Channel.NO_SIDE) {
            String hint = channel == Channel.EMPTY ? "После ! напишите сообщение"
                    : "Команда пока не назначена. Для общего чата начните сообщение с !";
            player.displayClientMessage(Component.literal(hint).withStyle(ChatFormatting.YELLOW), true);
            return null;
        }
        boolean team = channel == Channel.TEAM;
        var prefix = team ? Component.literal("[Команда]").withStyle(ChatFormatting.AQUA)
                : Component.literal("[Общий]").withStyle(ChatFormatting.GOLD);
        var type = ChatType.bind(CHANNEL, player.registryAccess(), vanilla.name()).withTargetName(prefix);
        var message = original;
        // Never reconstruct text that a chat decorator has already changed. Leave the signed body intact.
        if (raw.startsWith("!") && original.decoratedContent().getString().equals(raw)) {
            var text = Component.literal(raw.substring(1).stripLeading()).setStyle(original.decoratedContent().getStyle());
            message = original.withUnsignedContent(text);
        }
        return new MatchChat(player, mode, team ? member.getTeamId() : null, message, type);
    }

    /** This predicate controls vanilla text filtering, not whether the recipient may see a message. */
    @Override public boolean test(ServerPlayer target) {
        return author.shouldFilterMessageTo(target);
    }

    public Iterator<ServerPlayer> recipients(List<ServerPlayer> online) {
        if (side == null) return online.iterator();
        return online.stream().filter(p -> side.equals(SvoTeamResolver.resolve(p, mode).getTeamId())).iterator();
    }
}
