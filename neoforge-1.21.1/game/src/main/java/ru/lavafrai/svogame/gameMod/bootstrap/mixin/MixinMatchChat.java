package ru.lavafrai.svogame.gameMod.bootstrap.mixin;

import java.util.Iterator;
import java.util.List;
import java.util.function.Predicate;
import javax.annotation.Nullable;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.lavafrai.svogame.gameMod.common.chat.MatchChat;

/** Route ordinary player chat only. Commands, system messages, moderation and signature handling stay vanilla. */
@Mixin(PlayerList.class)
public abstract class MixinMatchChat {
    @Shadow
    private void broadcastChatMessage(PlayerChatMessage message, Predicate<ServerPlayer> filter,
                                      @Nullable ServerPlayer author, ChatType.Bound type) {
        throw new AssertionError();
    }

    @Inject(method = "broadcastChatMessage(Lnet/minecraft/network/chat/PlayerChatMessage;Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/network/chat/ChatType$Bound;)V",
            at = @At("HEAD"), cancellable = true, require = 1)
    private void svo$routeChat(PlayerChatMessage message, ServerPlayer player, ChatType.Bound type, CallbackInfo ci) {
        if (!type.chatType().is(ChatType.CHAT) || !player.server.isDedicatedServer()) return;
        ci.cancel();
        var chat = MatchChat.route(player, message, type);
        if (chat != null) broadcastChatMessage(chat.message(), chat, player, chat.type());
    }

    // Narrow the audience before the normal send loop. No global mutable context or second packet.
    @Redirect(method = "broadcastChatMessage(Lnet/minecraft/network/chat/PlayerChatMessage;Ljava/util/function/Predicate;Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/network/chat/ChatType$Bound;)V",
            at = @At(value = "INVOKE", target = "Ljava/util/List;iterator()Ljava/util/Iterator;"), require = 1, allow = 1)
    private Iterator<ServerPlayer> svo$recipients(List<ServerPlayer> players, PlayerChatMessage message,
                                                Predicate<ServerPlayer> filter, @Nullable ServerPlayer author,
                                                ChatType.Bound type) {
        return filter instanceof MatchChat chat ? chat.recipients(players) : players.iterator();
    }
}
