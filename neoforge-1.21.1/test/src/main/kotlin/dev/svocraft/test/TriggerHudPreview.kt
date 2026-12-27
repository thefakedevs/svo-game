package dev.svocraft.test

import com.tacz.guns.api.item.builder.GunItemBuilder
import com.tacz.guns.api.item.gun.FireMode
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.neoforged.bus.api.EventPriority
import net.neoforged.neoforge.client.event.RenderGuiEvent
import net.neoforged.neoforge.common.NeoForge
import ru.lavafrai.svogame.gameMod.trigger.TriggerZone
import ru.lavafrai.svogame.gameMod.trigger.client.TriggerPanel
import ru.lavafrai.svogame.gameMod.trigger.client.TriggerHudSettings.Highlight
import net.minecraft.client.Screenshot
import net.minecraft.core.BlockPos
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import ru.lavafrai.svogame.gameMod.trigger.TriggerHudPacket
import ru.lavafrai.svogame.gameMod.trigger.client.TriggerHud
import ru.lavafrai.svogame.gameMod.trigger.client.TriggerHudSettings
import ru.lavafrai.svogame.score.economy.PlayerBalanceManager
import ru.lavafrai.svogame.score.gui.SvoShopClientState
import java.nio.file.Path

/** Fixed client-only numbers let all three native layouts be compared over the same scene.
 * Normal match timing and actual packets are tested separately before this preview. */
object TriggerHudPreview {
    private var frame = 0
    private var changedAt = 0L
    private var original: ((TriggerHudPacket) -> Unit)? = null
    private val layouts = TriggerHudSettings.Layout.entries
    @Volatile private var enabled = false
    @Volatile private var ready = false
    @Volatile private var next = 0
    @Volatile var complete = false
    private var previous: TriggerHudSettings.Layout? = null

    private var sample: TriggerHudPacket? = null
    private var compared = 0
    private var cleanFrame = false

    fun register() {
        NeoForge.EVENT_BUS.addListener<RenderGuiEvent.Post>(EventPriority.LOWEST) { event ->
            val hud = sample ?: return@addListener
            if (!enabled || next >= layouts.size) return@addListener
            if (next == 0 && frame >= 4 && compared < hud.rows.size) {
                val side = hud.rows[compared].side
                compare(event.guiGraphics, hud.copy(own = side))
                event.guiGraphics.flush()
                Screenshot.takeScreenshot(Minecraft.getInstance().mainRenderTarget).use {
                    it.writeToFile(Path.of("hud-zones-$side.png"))
                }
                println("SUITE PASS trigger-highlight-$side")
                compared++
                cleanFrame = false
            } else {
                cleanFrame = true
            }
        }
    }

    /** Draw both proposed states with the production renderer on identical terrain. */
    private fun compare(gui: GuiGraphics, example: TriggerHudPacket) {
        val font = Minecraft.getInstance().font
        val w = gui.guiWidth()
        val h = gui.guiHeight()
        val x = w / 2 - 254
        val y = h / 2 - 118
        val muted = 0xffb3c2c8.toInt()
        val white = 0xfff1f5f6.toInt()
        fun label(s: String, dx: Int, dy: Int, tint: Int = white) =
            gui.drawString(font, s, x + dx, y + dy, tint, false)
        gui.pose().pushPose()
        gui.pose().translate(0f,0f,150f)
        gui.fill(0,0,w,h,0xce081016.toInt())
        gui.fill(x,y,x+508,y+236,0xff121c24.toInt())
        gui.fill(x,y,x+508,y+2,0xffffdb59.toInt())
        label("TRIGGER",18,16,0xffffdb59.toInt())
        label("Подсветка своей команды",84,16)
        val side = when(example.own) { "blue" -> "Синие" ; "red" -> "Красные" ; else -> "Зелёные" }
        label("Своя команда  /  $side",488 - font.width("Своя команда  /  $side"),16,muted)
        gui.fill(x+18,y+37,x+490,y+38,0xff3d4c55.toInt())
        label("01",18,79,muted)
        label("Рамка",18,92)
        label("02",18,157,muted)
        label("Карточка",18,170)
        for ((i,zone) in TriggerZone.entries.withIndex()) {
            val left = x + 98 + 142 * i
            val title = listOf("Вне зоны","Горячая зона","Триггер")[i]
            val color = listOf(muted,0xff92dfff.toInt(),0xffffdb59.toInt())[i]
            gui.drawString(font,title,left+53-font.width(title)/2,y+49,color,false)
            val state = example.copy(zone = zone)
            for ((j,highlight) in listOf(Highlight.FRAME,Highlight.CARD).withIndex()) {
                TriggerPanel(gui,font,state,"134 890 Ƶ",highlight)
                    .paint(TriggerHudSettings.Layout.COLUMNS,left,y+67+78*j)
            }
        }
        label("Флажок — цель матча    /    Число под счётом — бойцы в триггере",18,214,muted)
        gui.pose().popPose()
    }

    fun stage(p: ServerPlayer, preview: Boolean = true) {
        val level = p.serverLevel()
        val pos = BlockPos.MutableBlockPos()
        fun set(x: Int, y: Int, z: Int, b: Block) {
            level.setBlock(pos.set(x, y - 60, z), b.defaultBlockState(), 2)
        }
        // A short village street with a road, windowed facades, trees and a low wall.
        for (z in -3..43) for (x in -6..6) {
            set(x,-1,z, when {
                x == 0 && Math.floorMod(z, 8) <= 3 -> Blocks.WHITE_TERRACOTTA
                kotlin.math.abs(x) == 5 -> Blocks.SMOOTH_STONE
                kotlin.math.abs(x) == 6 -> Blocks.GRAVEL
                else -> Blocks.GRAY_CONCRETE_POWDER
            })
        }
        fun house(start: Int, end: Int, z: Int, floors: Int, wall: Block) {
            val h = floors * 4
            for (x in start..end) for (dz in 0..8) {
                val edge = x == start || x == end || dz == 0 || dz == 8
                for (y in 0..h) {
                    if (!edge && y != h) continue
                    val offset = if (dz == 0 || dz == 8) x - start else dz
                    val material = when {
                        y == h -> Blocks.POLISHED_DEEPSLATE
                        y == 0 -> Blocks.ANDESITE
                        y % 4 == 0 -> Blocks.LIGHT_GRAY_TERRACOTTA
                        y % 4 in 1..2 && offset % 4 in 1..2 -> Blocks.CYAN_STAINED_GLASS
                        else -> wall
                    }
                    set(x,y,z+dz,material)
                }
                if (dz == 0 && (x - start) in 4..5) {
                    for (dy in 0..2) set(x, dy, z, Blocks.DARK_OAK_PLANKS)
                }
            }
        }
        house(-19,-8,8,2,Blocks.BRICKS)
        house(8,19,12,2,Blocks.TERRACOTTA)
        house(-20,-8,26,3,Blocks.WHITE_TERRACOTTA)
        house(8,21,30,3,Blocks.STONE_BRICKS)
        house(-6,7,40,2,Blocks.MUD_BRICKS)
        for ((x,z) in listOf(8 to 5,-8 to 21,9 to 24,-11 to 5,7 to 38,-7 to 37)) {
            for (y in 0..6) set(x,y,z,Blocks.OAK_LOG)
            for (i in -3..3) for (j in -3..3) for (k in -2..2) {
                if (i*i+j*j+k*k*2 < 11 && (k > 0 || i != 0 || j != 0))
                    set(x+i,6+k,z+j,Blocks.OAK_LEAVES)
            }
        }
        for (x in -4..4) if (x !in -1..1) set(x,0,19,if (x % 2 == 0) Blocks.RED_CONCRETE else Blocks.WHITE_CONCRETE)
        for (z in 2..12) set(6,0,z,Blocks.COBBLESTONE_WALL)
        val rifle = GunItemBuilder.create().setId(ResourceLocation.parse("tacz:ak47")).setCount(1)
            .setFireMode(FireMode.AUTO).setAmmoCount(29).setAmmoInBarrel(true).build(p.registryAccess())
        check(!rifle.isEmpty)
        p.setItemInHand(InteractionHand.MAIN_HAND, rifle)
        p.connection.teleport(1.5, -60.0, 0.5, -7f, 3f)
        PlayerBalanceManager.get(level).setBalance(p.uuid, 134890)
        enabled = preview
    }

    fun server(p: ServerPlayer, elapsed: Int) {
        if (elapsed == 90) ready = true
        if (next == 3) {
            next++
            p.server.commands.performPrefixedCommand(p.server.createCommandSourceStack(), "gamerule showSvoBalanceHud false")
        }
        if (next == 5) {
            next++
            PlayerBalanceManager.get(p.serverLevel()).setBalance(p.uuid, -20000)
            p.server.commands.performPrefixedCommand(p.server.createCommandSourceStack(), "gamerule showSvoBalanceHud true")
        }
    }

    fun render(mc: Minecraft, live: TriggerHudPacket?) {
        if (!enabled || mc.screen != null || mc.overlay != null) return
        mc.toasts.clear()
        mc.gui.chat.clearMessages(false)
        if (!ready || next >= 3 || live == null) {
            if (next == 4 && !SvoShopClientState.balanceHudVisible) {
                check(TriggerHud.balance?.invoke() == null)
                next++
            }
            if (next == 6 && SvoShopClientState.balanceHudVisible && SvoShopClientState.latestBalance == -20000) {
                check(TriggerHud.balance?.invoke() == "-20 000 Ƶ")
                println("SUITE PASS trigger-wallet")
                enabled = false
                complete = true
            }
            return
        }
        check(SvoShopClientState.balanceHudVisible && TriggerHud.balance?.invoke() == "134 890 Ƶ") {
            "Wallet ${SvoShopClientState.balanceHudVisible} ${SvoShopClientState.balanceText}"
        }
        if (original == null) {
            original = checkNotNull(TriggerHudPacket.client)
            previous = TriggerHudSettings.layout.get()
            TriggerHudPacket.client = {}
        }
        val layout = layouts[next]
        if (frame == 0) {
            changedAt = net.minecraft.Util.getMillis()
            checkNotNull(mc.player).connection.sendCommand("svohud " + layout.name.lowercase())
        }
        val example = live.copy(tick = 40000, rows = listOf(
            TriggerHudPacket.Row("blue", 7, 326),
            TriggerHudPacket.Row("red", 12, 461),
            TriggerHudPacket.Row("green", 5, 219),
        ))
        sample = example
        TriggerHud.update(example)
        val readyForShot = cleanFrame && compared == example.rows.size
        cleanFrame = false
        // Writing a command preference triggers an asynchronous NeoForge config reload.
        // Wait for that round trip, rather than assuming twelve frames is a stable time interval.
        val elapsed = net.minecraft.Util.getMillis() - changedAt
        if (++frame < 12 || elapsed < 750 || !readyForShot) return
        if (TriggerHudSettings.layout.get() != layout) {
            check(elapsed < 3500) { "HUD command failed $layout, got ${TriggerHudSettings.layout.get()}" }
            return
        }
        val file = Path.of("hud-${layout.name.lowercase()}.png")
        Screenshot.takeScreenshot(mc.mainRenderTarget).use { it.writeToFile(file) }
        println("SUITE PASS trigger-preview-${layout.name.lowercase()}")
        frame = 0
        if (next == 2) {
            TriggerHud.reset()
            TriggerHudPacket.client = original
            checkNotNull(mc.player).connection.sendCommand("svohud " + checkNotNull(previous).name.lowercase())
        }
        next++
    }
}
