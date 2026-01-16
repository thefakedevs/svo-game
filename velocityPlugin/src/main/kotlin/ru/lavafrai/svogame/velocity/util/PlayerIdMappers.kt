package ru.lavafrai.svogame.velocity.util

import com.velocitypowered.api.proxy.Player
import ru.lavafrai.svogame.shared.models.PlayerId
import ru.lavafrai.svogame.shared.models.toPlayerId

fun Player.toPlayerId(): PlayerId = this.uniqueId.toPlayerId()
