package ru.lavafrai.svogame.gameMod.trigger.client

import net.minecraft.Util
import net.minecraft.network.chat.contents.TranslatableContents
import net.neoforged.neoforge.client.event.CustomizeGuiOverlayEvent
import ru.lavafrai.svogame.gameMod.common.client.SvoHudVisibility
import net.minecraft.commands.Commands
import net.minecraft.network.chat.Component
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.ChatScreen
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.neoforge.client.event.RenderGuiEvent
import net.neoforged.neoforge.client.event.ClientTickEvent
import ru.lavafrai.svogame.gameMod.trigger.TriggerHudPacket
import java.util.UUID

/** Small team panel in the right margin, away from the crosshair, hotbar and ammo counter. */
object TriggerHud {
    private var packet: TriggerHudPacket? = null
    private var lastUpdate = 0L
    private val finished = linkedSetOf<UUID>()
    val active: Boolean get() = packet != null
    // Optional SvoShop integration. The balance is known only to this client.
    var balance: (() -> String?)? = null

    fun reset() {
        packet = null
        lastUpdate = 0L
        finished.clear()
    }

    fun update(next: TriggerHudPacket) {
        val old = packet
        if (next.rows.isEmpty()) {
            if (old?.id == next.id) packet = null
            finished.add(next.id)
            if (finished.size > 8) finished.remove(finished.first())
            return
        }
        if (next.id in finished || (old?.id == next.id && next.tick < old.tick)) return
        packet = next
        lastUpdate = Util.getMillis()
    }

    @SubscribeEvent
    fun tick(event: ClientTickEvent.Post) {
        if (packet != null && (Minecraft.getInstance().player == null || Util.getMillis() - lastUpdate > 3000L)) {
            packet = null
        }
    }

    @SubscribeEvent
    fun commands(event: RegisterClientCommandsEvent) {
        val command = Commands.literal("svohud")
        for (layout in TriggerHudSettings.Layout.entries) {
            command.then(Commands.literal(layout.name.lowercase()).executes { context ->
                TriggerHudSettings.layout.set(layout)
                TriggerHudSettings.spec.save()
                context.source.sendSuccess({ Component.literal("Trigger HUD · " + layout.name.lowercase()) }, false)
                1
            })
        }
        val zone = Commands.literal("zone")
        for (highlight in TriggerHudSettings.Highlight.entries) {
            zone.then(Commands.literal(highlight.name.lowercase()).executes { context ->
                TriggerHudSettings.highlight.set(highlight)
                TriggerHudSettings.spec.save()
                context.source.sendSuccess({ Component.literal("Trigger HUD · " + highlight.name.lowercase()) }, false)
                1
            })
        }
        event.dispatcher.register(command.then(zone))
    }

    @SubscribeEvent
    fun timer(event: CustomizeGuiOverlayEvent.BossEventProgress) {
        val name = event.bossEvent.name.contents as? TranslatableContents ?: return
        if (name.key != TriggerHudPacket.PREPARATION_KEY && name.key != TriggerHudPacket.BATTLE_KEY) return
        if (SvoHudVisibility.instruments(Minecraft.getInstance())) {
            event.increment = 0
            event.isCanceled = true
        }
    }

    @SubscribeEvent
    fun draw(event: RenderGuiEvent.Post) {
        val state = packet ?: return
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        if (mc.options.hideGui || (mc.screen != null && mc.screen !is ChatScreen)) return
        if (SvoHudVisibility.instruments(mc)) return
        val cash = if (player.isSpectator) null else balance?.invoke()
        TriggerPanel(event.guiGraphics, mc.font, state, cash).draw(TriggerHudSettings.layout.get(), player)
    }
}
