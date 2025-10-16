package ru.lavafrai.svogame.gameMod.util

import models.Coordinates
import net.minecraft.world.phys.Vec3

fun Coordinates.toVec3() = Vec3(x.toDouble(), y.toDouble(), z.toDouble())