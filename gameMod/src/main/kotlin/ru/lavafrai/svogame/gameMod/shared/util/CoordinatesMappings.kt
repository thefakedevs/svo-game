package ru.lavafrai.svogame.gameMod.shared.util

import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.phys.Vec3
import ru.lavafrai.svogame.shared.models.Coordinates

fun Coordinates.toVec3() = Vec3(x.toDouble(), y.toDouble(), z.toDouble())

fun toCoordinates(level: ServerLevel, pos: BlockPos): Coordinates = Coordinates(
    dimension = level.dimension().location().toString(),
    x = pos.x.toLong(),
    y = pos.y.toLong(),
    z = pos.z.toLong(),
)
