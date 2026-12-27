package ru.lavafrai.svogame.gameMod.common.client

import com.atsuishio.superbwarfare.data.gun.GunData
import com.atsuishio.superbwarfare.event.ClientEventHandler
import com.atsuishio.superbwarfare.init.ModItems
import com.atsuishio.superbwarfare.item.gun.GunItem
import com.atsuishio.superbwarfare.item.misc.MonitorItem
import com.atsuishio.superbwarfare.tools.NBTTool
import com.tacz.guns.api.DefaultAssets
import com.tacz.guns.api.TimelessAPI
import com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator
import com.tacz.guns.api.item.IGun
import com.tacz.guns.api.item.attachment.AttachmentType
import dev.krutlexik.skyfront.drone.client.DroneControl
import net.minecraft.client.Minecraft
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.item.ItemStack
import net.neoforged.fml.ModList

/** Keep instrument views clear. Read live camera state so leaving a view never needs a reset packet. */
object SvoHudVisibility {
    private val skyfront = ModList.get().isLoaded("skyfront")
    private val tacz = ModList.get().isLoaded("tacz")

    fun instruments(mc: Minecraft): Boolean {
        val player = mc.player ?: return false
        if (skyfront && Skyfront.ownsScreen()) return true
        if (mc.cameraEntity != null && mc.cameraEntity !== player) return true
        if (player.isScoping || (player.isPassenger && ClientEventHandler.zoomVehicle)) return true
        val main = player.mainHandItem
        if (monitor(main) || monitor(player.offhandItem)) return true
        if (!mc.options.cameraType.isFirstPerson) return false
        val item = main.item
        if (item is GunItem && (ClientEventHandler.zoom || ClientEventHandler.zoomPos > 0.0)) {
            return item === ModItems.IGLA_9K38.get() || item === ModItems.JAVELIN.get() ||
                item.hasCustomScope(GunData.from(main))
        }
        return tacz && Tacz.scoped(player, main)
    }

    fun hasWeaponInstruments(player: LocalPlayer): Boolean =
        player.isPassenger || player.mainHandItem.item is GunItem

    private fun monitor(stack: ItemStack): Boolean {
        if (stack.item !is MonitorItem) return false
        val tag = NBTTool.getTag(stack)
        return tag.getBoolean(MonitorItem.USING) && tag.getBoolean(MonitorItem.LINKED)
    }

    // Isolate references to optional clients. A gun in hand or a linked, idle monitor is not a camera.
    private object Skyfront {
        fun ownsScreen() = DroneControl.holdsTheScreen() || DroneControl.isPictureHeld()
    }

    private object Tacz {
        fun scoped(player: LocalPlayer, gun: ItemStack): Boolean {
            val item = IGun.getIGunOrNull(gun) ?: return false
            val operator = IClientPlayerGunOperator.fromLocalPlayer(player)
            if (!operator.isAim && operator.getClientAimingProgress(1f) <= 0f) return false
            val slot = AttachmentType.SCOPE
            val attached = item.getAttachmentId(gun, slot)
            val id = if (attached != DefaultAssets.EMPTY_ATTACHMENT_ID) attached else item.getBuiltInAttachmentId(gun, slot)
            // Red dots and magnified optics share an attachment slot, but only the latter own the view.
            return id != DefaultAssets.EMPTY_ATTACHMENT_ID &&
                TimelessAPI.getClientAttachmentIndex(id).orElse(null)?.isScope == true
        }
    }
}
