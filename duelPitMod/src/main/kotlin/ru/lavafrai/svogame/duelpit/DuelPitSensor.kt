package ru.lavafrai.svogame.duelpit

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.Level
import net.minecraftforge.event.TickEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import org.slf4j.Logger
import redis.clients.jedis.JedisPooled
import ru.lavafrai.svogame.shared.models.duel.DuelPitRegionConfig
import ru.lavafrai.svogame.shared.models.duel.DuelPitSnapshot
import ru.lavafrai.svogame.shared.redis.RedisPaths
import java.util.UUID
import kotlin.math.sin
import kotlin.random.Random

/** Грань объёма ямки (блоки min..max по каждой оси, мир [min, max+1) по осям). */
private enum class PitFace {
    FLOOR,
    CEILING,
    WEST,
    EAST,
    NORTH,
    SOUTH,
}

/**
 * Dedicated server: reads pit region from Redis (key set by Velocity), publishes UUID snapshot.
 * Порядок UUID в снимке — по **времени первого входа в ямку** в текущей «сессии» в ямке (FIFO).
 *
 * Почему «не видит» игрока или ведёт себя странно:
 * - **Регион из Redis** — пока ключ не опубликован прокси или неверный JSON, ямка пустая.
 * - **Измерение** — игрок должен быть в том же dimension, что в конфиге (например overworld).
 * - **Проверка по ногам** — [DuelPitRegionConfig.containsPlayerFeet] по координатам стоп; на границе блока или при неверных min/max легко «выпасть».
 * - **Только игроки на лобби-сервере** — в списке [MinecraftServer.playerList], не «висящие» только на прокси.
 * - **Снимок раз в ~1 с** — не мгновенная реакция.
 * - **Выход из ямки** сбрасывает FIFO до следующего входа.
 */
class DuelPitSensor(
    private val server: MinecraftServer,
    private val jedis: JedisPooled,
    private val json: Json,
    private val logger: Logger,
    private val particles: PitParticleSettings = PitParticleSettings(),
) {
    private var region: DuelPitRegionConfig? = null
    private var dimensionKey: ResourceKey<Level>? = null
    private var tickCounter: Int = 0
    private var nextParticleTick: Int = 0
    private val rnd = Random.Default

    /** Монотонный порядок захода; сбрасывается при выходе игрока из ямки. */
    private val pitEnterOrder = mutableMapOf<UUID, Long>()
    private var nextPitOrder: Long = 0L

    @SubscribeEvent
    fun onServerTick(event: TickEvent.ServerTickEvent) {
        if (event.phase != TickEvent.Phase.END) return
        if (event.server != server) return
        tickCounter++
        if (tickCounter % 20 == 0) {
            publishSnapshot()
        }
        spawnPitHappyParticlesIfDue()
    }

    private fun refreshRegion() {
        try {
            val raw = jedis.get(RedisPaths.DUEL_PIT_REGION_KEY) ?: return
            val r = json.decodeFromString<DuelPitRegionConfig>(raw).normalized()
            region = r
            dimensionKey = ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(r.dimension))
        } catch (e: Exception) {
            logger.warn("[duel_pit] region refresh: {}", e.message)
        }
    }

    /**
     * Редкие частицы happy_villager по **всем граням** объёма (пол, потолок, 4 стены): пакет count=0 — режим скорости,
     * покачивание и разброс параметров; на стенах — лёгкий вектор внутрь, сверху — слегка вниз.
     */
    private fun spawnPitHappyParticlesIfDue() {
        if (!particles.enabled) return
        val r = region ?: return
        val dim = dimensionKey ?: return
        val level = server.getLevel(dim) ?: return

        val minI = particles.intervalTicksMin.coerceAtLeast(1)
        val maxI = particles.intervalTicksMax.coerceAtLeast(minI)
        if (tickCounter < nextParticleTick) return
        nextParticleTick = tickCounter + rnd.nextInt(minI, maxI + 1)

        spawnOneHappyParticle(level, r)
        if (rnd.nextDouble() < particles.secondParticleChance) {
            spawnOneHappyParticle(level, r)
        }
    }

    private fun spawnOneHappyParticle(level: ServerLevel, r: DuelPitRegionConfig) {
        val n = r.normalized()
        val face = PitFace.entries[rnd.nextInt(PitFace.entries.size)]
        val (x, y, z) = randomPointOnPitFace(n, face)
        val (vx, vy, vz) = randomVelocityForFace(face)

        val spLo = particles.speedScaleMin.coerceAtMost(particles.speedScaleMax)
        val spHi = particles.speedScaleMax.coerceAtLeast(particles.speedScaleMin)
        val speed = rnd.nextDouble(spLo, spHi)

        // count=0: для большинства типов частиц dx,dy,dz — скорость; speed — доп. множитель в пакете
        level.sendParticles(
            ParticleTypes.HAPPY_VILLAGER,
            x, y, z,
            0,
            vx, vy, vz,
            speed,
        )
    }

    private fun randomPointOnPitFace(n: DuelPitRegionConfig, face: PitFace): Triple<Double, Double, Double> {
        val x0 = n.minX
        val x1 = n.maxX + 1.0
        val z0 = n.minZ
        val z1 = n.maxZ + 1.0
        val yBottom = n.minY + 0.06
        val yTop = n.maxY + 1.0 - 0.06
        val ySpan = (yTop - yBottom).coerceAtLeast(1e-4)

        return when (face) {
            PitFace.FLOOR -> Triple(
                x0 + rnd.nextDouble() * (x1 - x0),
                yBottom,
                z0 + rnd.nextDouble() * (z1 - z0),
            )
            PitFace.CEILING -> Triple(
                x0 + rnd.nextDouble() * (x1 - x0),
                yTop,
                z0 + rnd.nextDouble() * (z1 - z0),
            )
            PitFace.WEST -> Triple(
                x0 + 0.07,
                yBottom + rnd.nextDouble() * ySpan,
                z0 + rnd.nextDouble() * (z1 - z0),
            )
            PitFace.EAST -> Triple(
                x1 - 0.07,
                yBottom + rnd.nextDouble() * ySpan,
                z0 + rnd.nextDouble() * (z1 - z0),
            )
            PitFace.NORTH -> Triple(
                x0 + rnd.nextDouble() * (x1 - x0),
                yBottom + rnd.nextDouble() * ySpan,
                z0 + 0.07,
            )
            PitFace.SOUTH -> Triple(
                x0 + rnd.nextDouble() * (x1 - x0),
                yBottom + rnd.nextDouble() * ySpan,
                z1 - 0.07,
            )
        }
    }

    private fun randomVelocityForFace(face: PitFace): Triple<Double, Double, Double> {
        val sway = particles.horizontalSwayStrength
        val vyLo = particles.upwardVelocityMin.coerceAtMost(particles.upwardVelocityMax)
        val vyHi = particles.upwardVelocityMax.coerceAtLeast(particles.upwardVelocityMin)
        val phase = tickCounter * 0.052 + rnd.nextDouble() * 6.28

        return when (face) {
            PitFace.FLOOR -> {
                var vx = (rnd.nextDouble() - 0.5) * 2.0 * sway
                var vz = (rnd.nextDouble() - 0.5) * 2.0 * sway
                vx += sin(phase) * 0.028
                vz += sin(phase * 1.13 + 2.1) * 0.028
                Triple(vx, rnd.nextDouble(vyLo, vyHi), vz)
            }
            PitFace.CEILING -> {
                var vx = (rnd.nextDouble() - 0.5) * 2.0 * sway
                var vz = (rnd.nextDouble() - 0.5) * 2.0 * sway
                vx += sin(phase) * 0.028
                vz += sin(phase * 1.13 + 2.1) * 0.028
                Triple(vx, -rnd.nextDouble(vyLo, vyHi), vz)
            }
            PitFace.WEST -> {
                val inward = rnd.nextDouble(0.016, 0.045)
                val vx = inward + (rnd.nextDouble() - 0.5) * sway * 0.2
                val vz = (rnd.nextDouble() - 0.5) * 2.0 * sway * 0.4 + sin(phase) * 0.022
                val vy = rnd.nextDouble(vyLo * 0.45, vyHi * 0.65) + sin(phase * 0.9) * 0.012
                Triple(vx, vy, vz)
            }
            PitFace.EAST -> {
                val inward = rnd.nextDouble(0.016, 0.045)
                val vx = -inward + (rnd.nextDouble() - 0.5) * sway * 0.2
                val vz = (rnd.nextDouble() - 0.5) * 2.0 * sway * 0.4 + sin(phase) * 0.022
                val vy = rnd.nextDouble(vyLo * 0.45, vyHi * 0.65) + sin(phase * 0.9) * 0.012
                Triple(vx, vy, vz)
            }
            PitFace.NORTH -> {
                val inward = rnd.nextDouble(0.016, 0.045)
                val vx = (rnd.nextDouble() - 0.5) * 2.0 * sway * 0.4 + sin(phase) * 0.022
                val vz = inward + (rnd.nextDouble() - 0.5) * sway * 0.2
                val vy = rnd.nextDouble(vyLo * 0.45, vyHi * 0.65) + sin(phase * 0.9) * 0.012
                Triple(vx, vy, vz)
            }
            PitFace.SOUTH -> {
                val inward = rnd.nextDouble(0.016, 0.045)
                val vx = (rnd.nextDouble() - 0.5) * 2.0 * sway * 0.4 + sin(phase) * 0.022
                val vz = -inward + (rnd.nextDouble() - 0.5) * sway * 0.2
                val vy = rnd.nextDouble(vyLo * 0.45, vyHi * 0.65) + sin(phase * 0.9) * 0.012
                Triple(vx, vy, vz)
            }
        }
    }

    private fun publishSnapshot() {
        refreshRegion()
        val r = region ?: return
        val dim = dimensionKey ?: return
        val currentInPit = LinkedHashSet<UUID>()
        for (player in server.playerList.players) {
            if (player.level().dimension() != dim) continue
            val p = player.position()
            if (r.containsPlayerFeet(p.x, p.y, p.z)) {
                currentInPit.add(player.uuid)
            }
        }
        pitEnterOrder.keys.retainAll(currentInPit)
        for (player in server.playerList.players) {
            val id = player.uuid
            if (id !in currentInPit) continue
            if (id !in pitEnterOrder) {
                pitEnterOrder[id] = nextPitOrder++
            }
        }
        val ordered = currentInPit.sortedWith(compareBy({ pitEnterOrder[it]!! }, { it.toString() }))
        val inPit = ordered.map { it.toString() }
        val snap = DuelPitSnapshot(playerUuids = inPit)
        try {
            jedis.publish(RedisPaths.DUEL_PIT_SNAPSHOT_CHANNEL, json.encodeToString(DuelPitSnapshot.serializer(), snap))
        } catch (e: Exception) {
            logger.warn("[duel_pit] publish: {}", e.message)
        }
    }
}
