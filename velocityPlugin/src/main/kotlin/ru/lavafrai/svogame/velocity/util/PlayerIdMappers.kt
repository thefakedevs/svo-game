package ru.lavafrai.svogame.velocity.util

import com.velocitypowered.api.proxy.Player
import models.toPlayerId

fun Player.toPlayerId() = this.identity().uuid().toPlayerId()