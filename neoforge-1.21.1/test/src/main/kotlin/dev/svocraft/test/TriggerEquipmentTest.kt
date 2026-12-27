package dev.svocraft.test

import com.atsuishio.superbwarfare.data.vehicle.subdata.VehicleType
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity
import com.atsuishio.superbwarfare.init.ModItems
import com.atsuishio.superbwarfare.item.curio.ParachuteItem
import com.atsuishio.superbwarfare.tools.NBTTool
import com.mojang.authlib.GameProfile
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.phys.Vec3
import net.neoforged.neoforge.common.util.FakePlayer
import ru.lavafrai.svogame.gameMod.trigger.TriggerEligibility
import ru.lavafrai.svogame.shared.models.MapInfoResult
import team.creative.playerrevive.server.PlayerReviveServer
import top.theillusivec4.curios.api.CuriosApi
import java.util.UUID

/** Exercise the real mod state, with a test rider and controllable seat/vehicle physics. */
object TriggerEquipmentTest {
    private class Rider(level: ServerLevel) : FakePlayer(level, GameProfile(UUID.randomUUID(), "Rider")) {
        var seat: Entity? = null
        override fun getVehicle() = seat
    }

    private fun slot(player: ServerPlayer) = CuriosApi.getCuriosInventory(player).orElseThrow()
        .getStacksHandler("back").orElseThrow().stacks

    fun equip(player: ServerPlayer) {
        check(slot(player).getStackInSlot(0).isEmpty)
        slot(player).setStackInSlot(0, ItemStack(ModItems.PARACHUTE.get()))
    }

    fun run(player: ServerPlayer, info: MapInfoResult.Success) {
        val level = player.serverLevel()
        val rules = TriggerEligibility(info)
        check(rules.inside(player, "blue"))
        val stack = CuriosApi.getCuriosInventory(player).orElseThrow().findFirstCurio(ModItems.PARACHUTE.get()).orElseThrow().stack()
        val tag = NBTTool.getTag(stack)
        player.setOnGround(false)
        tag.putBoolean(ParachuteItem.TAG_OPEN, true)
        NBTTool.saveTag(stack, tag)
        check(ParachuteItem.isParachuteOpen(player) && !rules.inside(player, "blue"))
        tag.putBoolean(ParachuteItem.TAG_OPEN, false)
        NBTTool.saveTag(stack, tag)
        check(!ParachuteItem.isParachuteOpen(player) && !rules.inside(player, "blue"))
        player.setOnGround(true)
        check(rules.inside(player, "blue"))
        slot(player).setStackInSlot(0, ItemStack.EMPTY)
        println("SUITE PASS trigger-parachute")
        PlayerReviveServer.startBleeding(player, player.damageSources().generic())
        check(PlayerReviveServer.isBleeding(player) && !rules.inside(player, "blue"))
        PlayerReviveServer.revive(player)
        check(!PlayerReviveServer.isBleeding(player) && rules.inside(player, "blue"))
        player.health = player.maxHealth
        println("SUITE PASS trigger-bleeding")

        val rider = Rider(level)
        rider.setPos(player.x, player.y + 110.0, player.z)
        check(rules.inside(rider, "blue"))
        fun vehicle(id: String): VehicleEntity {
            val type = BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("superbwarfare:$id"))
            return (type.create(level) as VehicleEntity).also {
                it.setPos(rider.position())
                it.yo = it.y
            }
        }
        val truck = vehicle("truck")
        truck.deltaMovement = Vec3(0.5, 0.0, 0.0)
        rider.seat = truck
        check(rules.inside(rider, "blue"))
        val heli = vehicle("ah_6")
        check(heli.vehicleType == VehicleType.HELICOPTER)
        rider.seat = heli
        heli.setOnGround(false)
        repeat(30) { check(!rules.inside(rider, "blue")) { "hover counted" } }
        heli.setOnGround(true)
        heli.deltaMovement = Vec3(0.05, 0.0, 0.0)
        repeat(30) { check(!rules.inside(rider, "blue")) { "taxi counted" } }
        heli.deltaMovement = Vec3.ZERO
        repeat(19) { check(!rules.inside(rider, "blue")) }
        check(rules.inside(rider, "blue"))
        heli.setOnGround(false)
        check(!rules.inside(rider, "blue"))
        println("SUITE PASS trigger-vehicles height, truck, helicopter taxi/landing/takeoff")
    }
}
