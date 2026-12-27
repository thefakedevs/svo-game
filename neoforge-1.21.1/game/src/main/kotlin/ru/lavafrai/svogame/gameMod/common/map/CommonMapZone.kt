package ru.lavafrai.svogame.gameMod.common.map

import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import ru.lavafrai.svogame.gameMod.shared.api.MapZone
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

/** Operator preview scoped to the current world and match. Live mode data takes precedence. */
object CommonMapZone {
    private data class Display(val squares: MapZone, val match: UUID?, val previewStart: Int? = null)
    private val byLevel = mutableMapOf<ServerLevel, Display>()

    @JvmStatic
    fun update(level: ServerLevel, zone: MapZone) {
        check(level.server.isSameThread)
        byLevel[level] = Display(zone, MapMatch.current(level.server).gameId)
    }

    @JvmStatic
    fun clear(level: ServerLevel) {
        check(level.server.isSameThread)
        byLevel.remove(level)
    }

    fun preview(level: ServerLevel) {
        val b = CommonMapServerState.metadata(level.server).bounds
        val x = (b.minX + b.maxX) / 2.0
        val z = (b.minZ + b.maxZ) / 2.0
        val size = minOf(b.maxX - b.minX, b.maxZ - b.minZ) * 0.62
        byLevel[level] = Display(MapZone(x, z, size, x, z, size / 6), MapMatch.current(level.server).gameId, level.server.tickCount)
    }

    fun current(player: ServerPlayer): MapZone? = current(player.serverLevel())

    fun current(level: ServerLevel): MapZone? {
        val display = byLevel[level] ?: return null
        if (display.match != MapMatch.current(level.server).gameId) {
            clear(level)
            return null
        }
        val zone = display.squares
        val started = display.previewStart ?: return zone
        val phase = (level.server.tickCount - started) * (2 * Math.PI / (20 * 48))
        val r = 0.44 * (zone.areaSize - zone.triggerSize)
        return zone.copy(triggerX = zone.areaX + sin(phase) * r, triggerZ = zone.areaZ + cos(phase * 2) * r)
    }

    internal fun clearAll() = byLevel.clear()
}
