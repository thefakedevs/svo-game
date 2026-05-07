package ru.lavafrai.svogame.velocity

import com.velocitypowered.api.proxy.Player
import io.github.miniplaceholders.api.Expansion;
import net.kyori.adventure.audience.Audience
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.minimessage.Context
import net.kyori.adventure.text.minimessage.tag.Tag
import net.kyori.adventure.text.minimessage.tag.resolver.ArgumentQueue
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.toPlayerId
import ru.lavafrai.svogame.velocity.backend.SquadMembershipCache
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class SvoPlaceholderExpansion(
    private val teamManager: TeamManager,
    private val squadMembershipCache: SquadMembershipCache,
) {
    private val squadColorAllocator = SquadColorAllocator()

    fun register() {
        val expansion = Expansion.builder("svo")
            .audiencePlaceholder("team_color") { audience: Audience, _: ArgumentQueue, _: Context ->
                val player = audience as? Player
                    ?: return@audiencePlaceholder Tag.preProcessParsed("")

                val team = teamManager.getPlayerTeam(player.uniqueId.toPlayerId())
                val colorCode = getTeamColorCode(team)
                Tag.preProcessParsed(colorCode)
            }
            .audiencePlaceholder("team_name") { audience: Audience, _: ArgumentQueue, _: Context ->
                val player = audience as? Player
                    ?: return@audiencePlaceholder Tag.selfClosingInserting(Component.empty())

                val team = teamManager.getPlayerTeam(player.uniqueId.toPlayerId())
                val name = getTeamName(team)
                Tag.selfClosingInserting(Component.text(name))
            }
            .audiencePlaceholder("squad_online") { audience: Audience, _: ArgumentQueue, _: Context ->
                val player = audience as? Player
                    ?: return@audiencePlaceholder Tag.selfClosingInserting(Component.empty())
                val squadId = squadMembershipCache.getSquadId(player.uniqueId)
                    ?: return@audiencePlaceholder Tag.selfClosingInserting(Component.empty())

                Tag.selfClosingInserting(Component.text("\u25CF").color(squadColorAllocator.colorFor(squadId)))
            }
            .build()

        expansion.register()
    }

    private fun getTeamColorCode(team: SvoTeam?): String {
        return when (team) {
            SvoTeam.Attack -> "<red>"
            SvoTeam.Defense -> "<blue>"
            SvoTeam.Spectators -> "<gray>"
            null -> "<white>"
        }
    }

    private fun getTeamName(team: SvoTeam?): String {
        return when (team) {
            SvoTeam.Attack -> "Attack"
            SvoTeam.Defense -> "Defense"
            SvoTeam.Spectators -> "Spectators"
            null -> ""
        }
    }

    private class SquadColorAllocator {
        private val squadIndexes = ConcurrentHashMap<String, Int>()
        private val nextSquadIndex = AtomicInteger(0)

        fun colorFor(squadId: String): TextColor {
            val index = squadIndexes.computeIfAbsent(squadId) { nextSquadIndex.getAndIncrement() }
            return if (index < namedPalette.size) {
                namedPalette[index]
            } else {
                generatedColor(index - namedPalette.size)
            }
        }

        private fun generatedColor(index: Int): TextColor {
            var attempt = 0
            while (true) {
                val hue = ((index * GOLDEN_ANGLE + attempt * HUE_STEP) % 360.0) / 360.0
                val color = hslToRgb(hue, 0.68, 0.58)
                if (isDistinctFromVanilla(color)) {
                    return TextColor.color(color)
                }
                attempt++
            }
        }

        private fun isDistinctFromVanilla(color: Int): Boolean {
            val red = color shr 16 and 0xFF
            val green = color shr 8 and 0xFF
            val blue = color and 0xFF

            return vanillaPalette.all { vanilla ->
                val vanillaRed = vanilla shr 16 and 0xFF
                val vanillaGreen = vanilla shr 8 and 0xFF
                val vanillaBlue = vanilla and 0xFF
                abs(red - vanillaRed) + abs(green - vanillaGreen) + abs(blue - vanillaBlue) >= MIN_RGB_DISTANCE
            }
        }

        private fun hslToRgb(hue: Double, saturation: Double, lightness: Double): Int {
            val chroma = (1.0 - abs(2.0 * lightness - 1.0)) * saturation
            val hueSection = hue * 6.0
            val second = chroma * (1.0 - abs(hueSection % 2.0 - 1.0))
            val match = lightness - chroma / 2.0

            val (redPrime, greenPrime, bluePrime) = when {
                hueSection < 1.0 -> Triple(chroma, second, 0.0)
                hueSection < 2.0 -> Triple(second, chroma, 0.0)
                hueSection < 3.0 -> Triple(0.0, chroma, second)
                hueSection < 4.0 -> Triple(0.0, second, chroma)
                hueSection < 5.0 -> Triple(second, 0.0, chroma)
                else -> Triple(chroma, 0.0, second)
            }

            val red = ((redPrime + match) * 255.0).toInt().coerceColorChannel()
            val green = ((greenPrime + match) * 255.0).toInt().coerceColorChannel()
            val blue = ((bluePrime + match) * 255.0).toInt().coerceColorChannel()
            return red shl 16 or (green shl 8) or blue
        }

        private fun Int.coerceColorChannel(): Int = min(255, max(0, this))

        private companion object {
            private const val GOLDEN_ANGLE = 137.508
            private const val HUE_STEP = 29.0
            private const val MIN_RGB_DISTANCE = 115

            private val namedPalette: List<TextColor> = listOf(
                NamedTextColor.GOLD,
                NamedTextColor.AQUA,
                NamedTextColor.LIGHT_PURPLE,
                NamedTextColor.GREEN,
                NamedTextColor.YELLOW,
                NamedTextColor.RED,
                NamedTextColor.BLUE,
                NamedTextColor.DARK_GREEN,
                NamedTextColor.DARK_AQUA,
                NamedTextColor.DARK_PURPLE,
                NamedTextColor.DARK_RED,
                NamedTextColor.DARK_BLUE
            )

            private val vanillaPalette = listOf(
                0x000000,
                0x0000AA,
                0x00AA00,
                0x00AAAA,
                0xAA0000,
                0xAA00AA,
                0xFFAA00,
                0xAAAAAA,
                0x555555,
                0x5555FF,
                0x55FF55,
                0x55FFFF,
                0xFF5555,
                0xFF55FF,
                0xFFFF55,
                0xFFFFFF,
            )
        }
    }
}
