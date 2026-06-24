package ru.lavafrai.svogame.gameMod.svoex.usecases

import net.minecraft.server.level.ServerPlayer
import ru.lavafrai.svogame.gameMod.svoex.kit.ExtractionKitService

/** Administrative kit operations; command adapters only parse and present results. */
class SvoexKitAdminUseCase {
    fun listIds(): List<String> = ExtractionKitService.kitIds().sorted()

    fun reload(): List<String> {
        ExtractionKitService.reload()
        return listIds()
    }

    fun apply(player: ServerPlayer, kitId: String): Boolean =
        ExtractionKitService.applyKit(player, kitId, clearInventory = true)

    fun export(player: ServerPlayer, kitId: String): Result<String> =
        runCatching { ExtractionKitService.exportFromPlayer(player, kitId).toString() }
}
