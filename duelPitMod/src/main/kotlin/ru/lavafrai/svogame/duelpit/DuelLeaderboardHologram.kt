package ru.lavafrai.svogame.duelpit

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import net.minecraft.ChatFormatting
import net.minecraft.core.registries.Registries
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.world.entity.Display.BillboardConstraints
import net.minecraft.world.entity.Display.TextDisplay
import net.minecraft.world.entity.EntityType
import net.minecraft.world.phys.AABB
import net.minecraftforge.event.TickEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import org.slf4j.Logger
import redis.clients.jedis.JedisPooled
import ru.lavafrai.svogame.shared.models.duel.DuelLeaderboardSnapshot
import ru.lavafrai.svogame.shared.models.duel.DuelLeaderboardWorldConfig
import ru.lavafrai.svogame.shared.redis.RedisPaths
import java.lang.reflect.Method

/**
 * Лидерборд: один [TextDisplay] с тегом [LEADERBOARD_TAG] (многострочный текст через `\n`).
 * При обновлении все такие сущности в мире удаляются и создаются заново.
 * Конфиг и снимок топа приходят из Redis (пишет Velocity).
 */
class DuelLeaderboardHologram(
    private val server: MinecraftServer,
    private val jedis: JedisPooled,
    private val json: Json,
    private val logger: Logger,
) {
    private var tickCounter: Int = 0
    private var lastConfigRaw: String? = null
    private var lastSnapshotRaw: String? = null

    @SubscribeEvent
    fun onServerTick(event: TickEvent.ServerTickEvent) {
        if (event.phase != TickEvent.Phase.END) return
        if (event.server != server) return
        tickCounter++
        if (tickCounter % 40 != 0) return
        refreshFromRedis()
    }

    private fun refreshFromRedis() {
        val cfgRaw = try {
            jedis.get(RedisPaths.DUEL_LEADERBOARD_CONFIG_KEY)
        } catch (e: Exception) {
            logger.warn("[duel_pit] leaderboard redis config: {}", e.message)
            null
        }
        val snapRaw = try {
            jedis.get(RedisPaths.DUEL_LEADERBOARD_SNAPSHOT_KEY)
        } catch (e: Exception) {
            logger.warn("[duel_pit] leaderboard redis snapshot: {}", e.message)
            null
        }
        if (cfgRaw == null || snapRaw == null) {
            if (lastConfigRaw != null) {
                clearAllTaggedLeaderboardDisplays()
                lastConfigRaw = null
                lastSnapshotRaw = null
            }
            return
        }
        if (cfgRaw == lastConfigRaw && snapRaw == lastSnapshotRaw) return
        val cfg = runCatching { json.decodeFromString<DuelLeaderboardWorldConfig>(cfgRaw) }.getOrElse { e ->
            logger.warn("[duel_pit] leaderboard config parse: {}", e.message)
            return
        }
        val snap = runCatching { json.decodeFromString<DuelLeaderboardSnapshot>(snapRaw) }.getOrElse { e ->
            logger.warn("[duel_pit] leaderboard snapshot parse: {}", e.message)
            return
        }
        lastConfigRaw = cfgRaw
        lastSnapshotRaw = snapRaw
        apply(cfg, snap)
    }

    private fun apply(cfg: DuelLeaderboardWorldConfig, snap: DuelLeaderboardSnapshot) {
        clearAllTaggedLeaderboardDisplays()
        if (!cfg.enabled) return
        val dim = ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(cfg.dimension))
        val level = server.getLevel(dim) ?: run {
            logger.warn("[duel_pit] leaderboard: dimension not loaded: {}", cfg.dimension)
            return
        }
        val display = EntityType.TEXT_DISPLAY.create(level) ?: return
        display.setPos(cfg.anchorX, cfg.anchorY, cfg.anchorZ)
        // Не использовать -1: в ванильном разбиении строк ширина ≤0 часто приводится к 1 px → каждый символ с новой строки.
        TextDisplayAccess.setLineWidth(display, LINE_WIDTH_NO_WRAP_PX)
        TextDisplayAccess.setText(display, buildLeaderboardComponent(snap))
        TextDisplayAccess.setTransparentBackground(display)
        TextDisplayAccess.setBillboardConstraints(display, BillboardConstraints.CENTER)
        display.isNoGravity = true
        display.isInvulnerable = true
        display.addTag(LEADERBOARD_TAG)
        level.addFreshEntity(display)
    }

    private fun buildLeaderboardComponent(snap: DuelLeaderboardSnapshot): Component {
        val lines = ArrayList<Component>()
        lines.add(
            Component.literal(snap.title).withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD),
        )
        if (snap.entries.isEmpty()) {
            lines.add(
                Component.literal("No ranked players yet.")
                    .withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC),
            )
            return joinWithNewlines(lines)
        }
        lines.add(Component.literal("──────────────").withStyle(ChatFormatting.DARK_GRAY))
        for (e in snap.entries) {
            val name = truncateForDisplay(e.name, MAX_NAME_CHARS)
            val row = Component.empty()
                .append(Component.literal(String.format("%2d.", e.rank)).withStyle(ChatFormatting.WHITE))
                .append(Component.literal(" ").withStyle(ChatFormatting.RESET))
                .append(Component.literal(name).withStyle(ChatFormatting.WHITE))
                .append(Component.literal("  ").withStyle(ChatFormatting.GRAY))
                .append(Component.literal(String.format("%3d%%", e.winRatePercent)).withStyle(ChatFormatting.GREEN))
                .append(Component.literal("  ").withStyle(ChatFormatting.GRAY))
                .append(Component.literal("${e.wins}W/${e.losses}L").withStyle(ChatFormatting.GRAY))
                .append(Component.literal("  ").withStyle(ChatFormatting.GRAY))
                .append(Component.literal("${e.gamesPlayed}g").withStyle(ChatFormatting.GRAY))
            lines.add(row)
        }
        return joinWithNewlines(lines)
    }

    private fun joinWithNewlines(lines: List<Component>): Component {
        var result = Component.empty()
        lines.forEachIndexed { i, line ->
            if (i > 0) result = result.append(Component.literal("\n"))
            result = result.append(line)
        }
        return result
    }

    /**
     * Обрезка ника, чтобы при сбое [TextDisplayAccess.setLineWidth] строка всё равно не разъезжалась.
     */
    private fun truncateForDisplay(s: String, maxChars: Int): String {
        if (s.length <= maxChars) return s
        if (maxChars <= 1) return s.take(1)
        return s.take(maxChars - 1) + ELLIPSIS
    }

    private fun clearAllTaggedLeaderboardDisplays() {
        for (level in server.allLevels) {
            val found = level.getEntitiesOfClass(TextDisplay::class.java, FULL_WORLD_AABB) { e ->
                e.tags.contains(LEADERBOARD_TAG)
            }
            for (e in found) {
                e.discard()
            }
        }
    }

    private companion object {
        const val LEADERBOARD_TAG: String = "duels_leaderboard"
        const val MAX_NAME_CHARS: Int = 14
        private const val ELLIPSIS: String = "\u2026"
        /** Достаточно большая ширина в пикселях, чтобы строки не переносились посимвольно (см. [TextDisplayAccess.setLineWidth]). */
        private const val LINE_WIDTH_NO_WRAP_PX: Int = 4096

        /** Охват всех загруженных сущностей в измерении (границы мира по Y). */
        private val FULL_WORLD_AABB = AABB(
            -3.0E7,
            -2048.0,
            -3.0E7,
            3.0E7,
            2048.0,
            3.0E7,
        )
    }
}

/**
 * Приватные сеттеры [TextDisplay] вызываем через рефлексию.
 * На выделенном сервере имена методов SRG (`m_…`), не Mojang — ищем по сигнатуре `void(T)`.
 */
private object TextDisplayAccess {
    /** См. [net.minecraft.world.entity.Display.TextDisplay.FLAG_USE_DEFAULT_BACKGROUND]. */
    private const val FLAG_USE_DEFAULT_BACKGROUND: Int = 0x04

    private val setTextMethod by lazy {
        resolveVoidUnaryMethod(TextDisplay::class.java, Component::class.java)
    }

    private val setBillboardMethod by lazy {
        resolveVoidUnaryMethod(TextDisplay::class.java, BillboardConstraints::class.java)
    }

    private val setLineWidthMethod by lazy {
        resolveVoidIntMethod(TextDisplay::class.java, "setLineWidth", "m_269174_")
    }

    private val setBackgroundColorMethod by lazy {
        resolveVoidIntMethod(TextDisplay::class.java, "setBackgroundColor", "m_269001_")
    }

    private val getFlagsMethod by lazy {
        resolveParameterlessByteGetter(TextDisplay::class.java, "getFlags", "m_269327_")
    }

    private val setFlagsMethod by lazy {
        resolveVoidByteMethod(TextDisplay::class.java, "setFlags", "m_269559_")
    }

    fun setText(display: TextDisplay, text: Component) {
        setTextMethod.invoke(display, text)
    }

    fun setBillboardConstraints(display: TextDisplay, constraints: BillboardConstraints) {
        setBillboardMethod.invoke(display, constraints)
    }

    fun setLineWidth(display: TextDisplay, lineWidth: Int) {
        setLineWidthMethod.invoke(display, lineWidth)
    }

    /**
     * ARGB 0 = полностью прозрачный фон; плюс снимаем бит встроенной подложки, иначе клиент рисует стандартный фон.
     */
    fun setTransparentBackground(display: TextDisplay) {
        setBackgroundColorMethod.invoke(display, 0)
        val f = (getFlagsMethod.invoke(display) as Byte).toInt() and 0xFF
        val cleared = f and FLAG_USE_DEFAULT_BACKGROUND.inv()
        setFlagsMethod.invoke(display, cleared.toByte())
    }

    private fun resolveVoidIntMethod(clazz: Class<*>, vararg names: String): Method {
        val intType = Integer.TYPE
        for (name in names) {
            try {
                val m = clazz.getDeclaredMethod(name, intType)
                if (m.returnType == Void.TYPE) {
                    return m.apply { isAccessible = true }
                }
            } catch (_: NoSuchMethodException) {
            }
        }
        error("No void(int) method for ${names.joinToString()} on $clazz")
    }

    private fun resolveVoidByteMethod(clazz: Class<*>, vararg names: String): Method {
        val byteType = Byte::class.javaPrimitiveType!!
        for (name in names) {
            try {
                val m = clazz.getDeclaredMethod(name, byteType)
                if (m.returnType == Void.TYPE) {
                    return m.apply { isAccessible = true }
                }
            } catch (_: NoSuchMethodException) {
            }
        }
        error("No void(byte) method for ${names.joinToString()} on $clazz")
    }

    private fun resolveParameterlessByteGetter(clazz: Class<*>, vararg names: String): Method {
        val byteType = Byte::class.javaPrimitiveType!!
        for (name in names) {
            try {
                val m = clazz.getDeclaredMethod(name)
                if (m.parameterCount == 0 && m.returnType == byteType) {
                    return m.apply { isAccessible = true }
                }
            } catch (_: NoSuchMethodException) {
            }
        }
        error("No ()byte method for ${names.joinToString()} on $clazz")
    }

    private fun resolveVoidUnaryMethod(start: Class<*>, param: Class<*>): Method {
        var clazz: Class<*>? = start
        while (clazz != null && clazz != Any::class.java) {
            val candidates = clazz.declaredMethods.filter { m ->
                m.parameterCount == 1 &&
                    m.parameterTypes[0] == param &&
                    m.returnType == Void.TYPE
            }
            if (candidates.size == 1) {
                return candidates[0].apply { isAccessible = true }
            }
            if (candidates.size > 1) {
                return candidates.first().apply { isAccessible = true }
            }
            clazz = clazz.superclass
        }
        error("No void(${param.simpleName}) method found from $start")
    }
}
