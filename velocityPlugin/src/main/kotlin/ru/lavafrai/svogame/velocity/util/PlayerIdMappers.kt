package ru.lavafrai.svogame.velocity.util

import com.velocitypowered.api.proxy.Player
import ru.lavafrai.svogame.shared.models.toPlayerId

fun Player.toPlayerId() = this.identity().uuid().toPlayerId()