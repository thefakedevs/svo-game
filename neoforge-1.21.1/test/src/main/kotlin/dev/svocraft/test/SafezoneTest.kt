package dev.svocraft.test

import com.atsuishio.superbwarfare.tools.CustomExplosion
import com.atsuishio.superbwarfare.init.ModEntities
import com.atsuishio.superbwarfare.init.ModItems
import com.mojang.authlib.GameProfile
import kotlinx.datetime.Instant
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.damagesource.DamageTypes
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.Explosion
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.Vec3
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.common.damagesource.DamageContainer
import net.neoforged.neoforge.common.util.BlockSnapshot
import net.neoforged.neoforge.common.util.FakePlayer
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent
import net.neoforged.neoforge.event.level.BlockEvent
import net.neoforged.neoforge.event.level.ExplosionEvent
import ru.lavafrai.svogame.gameMod.ctf.listeners.SafezoneListener
import ru.lavafrai.svogame.gameMod.ctf.usecases.BoundsPenaltySource
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.MatchState
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.gameMod.shared.modes.ActiveModeGuard
import ru.lavafrai.svogame.gameMod.shared.runtime.MatchRuntimeAccess
import ru.lavafrai.svogame.gameMod.shared.runtime.MatchRuntimeView
import ru.lavafrai.svogame.shared.models.AABB
import ru.lavafrai.svogame.shared.models.Coordinates
import ru.lavafrai.svogame.shared.models.MapInfoResult
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import java.util.UUID

/** Simulate a match solely during one server tick in the disposable demo world. */
object SafezoneTest {
    fun run(p: ServerPlayer) {
        check(!p.server.isDedicatedServer && java.lang.Boolean.getBoolean("svo.suite.test"))
        check(MatchRuntimeAccess.currentOrNull() == null && ActiveModeGuard.getActiveModeValue() == null)
        val level = p.serverLevel()
        val inside = BlockPos(0, 80, 7)
        val outside = inside.west()
        val originals = listOf(inside, outside).associateWith { level.getBlockState(it) }
        check(originals.values.all { it.isAir })
        val spawn = Coordinates("overworld", 0, 80, 7)
        val zone = AABB("overworld", 0, 81, 7, 0, 80, 7)
        val map = MapInfoResult.Success(
            "safezone_probe", "", "", spawn, spawn, listOf(zone), zone,
            AABB("minecraft:overworld", -16, -64, -16, 16, 319, 16),
        )
        val now = Instant.fromEpochMilliseconds(System.currentTimeMillis())
        val game = OngoingGame(
            gameId = UUID.randomUUID(), startTime = now, expectedPreparationsEnd = now, expectedEnd = now,
            players = emptyList(), attackTeam = emptyList(), defenseTeam = emptyList(), spectatorTeam = emptyList(),
            mapInfo = map,
        )
        val runtime = object : MatchRuntimeView {
            override val state = GameServerState.InGame(MatchState(game, game.modeId))
            override val teams = TeamManager(p.server)
            override fun isStateInitialized() = true
            override fun isCtfActive() = ActiveModeGuard.isCtfActive()
            override fun getOngoingGameOrNull() = game
        }
        val listener = SafezoneListener(runtime)
        val bus = NeoForge.EVENT_BUS
        // FakePlayer cannot mount. Simulate both a vetoed dismount and a successful
        // one and capture the actual damage the timeout would have sent.
        val covered = object : FakePlayer(level, GameProfile(UUID.randomUUID(), "SafeIn")) {
            var mounted = false
            var refuseDismount = true
            var received: DamageSource? = null
            override fun isPassenger() = mounted
            override fun stopRiding() {
                if (!refuseDismount) mounted = false
            }
            override fun hurt(source: DamageSource, amount: Float): Boolean {
                check(!mounted && amount == Float.MAX_VALUE)
                received = source
                return true
            }
        }
        val exposed = FakePlayer(level, GameProfile(UUID.randomUUID(), "SafeOut"))
        covered.setPos(0.1, 80.5, 7.5)
        exposed.setPos(-0.1, 80.5, 7.5)
        fun damage(player: ServerPlayer, source: DamageSource) =
            bus.post(LivingIncomingDamageEvent(player, DamageContainer(source, 1f))).isCanceled
        fun blast(x: Double) = Explosion(level, exposed, x, 80.5, 7.5, 1f, false, Explosion.BlockInteraction.DESTROY)

        bus.register(listener)
        try {
            MatchRuntimeAccess.install(runtime)
            ActiveModeGuard.setFromState(runtime.state)
            check(damage(covered, level.damageSources().generic()))
            check(!damage(exposed, level.damageSources().generic()))
            covered.mounted = true
            BoundsPenaltySource.applyTo(covered)
            check(covered.received == null)
            covered.refuseDismount = false
            BoundsPenaltySource.applyTo(covered)
            val penalty = checkNotNull(covered.received)
            check(penalty is BoundsPenaltySource)
            val vanillaKill = level.damageSources().genericKill()
            check(penalty.`is`(DamageTypes.GENERIC_KILL))
            check(damage(covered, vanillaKill)) { "Unrelated /kill escaped safe zone protection" }
            check(!damage(covered, penalty)) { "Safe zone cancelled the boundary penalty" }

            val revive = Class.forName("team.creative.playerrevive.server.ReviveEventServer")
            val handler = revive.getConstructor().newInstance()
            val bypass = revive.getDeclaredMethod("doesByPass", Player::class.java, DamageSource::class.java)
            check(bypass.trySetAccessible())
            check(bypass.invoke(handler, covered, penalty) == true) { "PlayerRevive intercepted boundary timeout" }
            check(bypass.invoke(handler, covered, vanillaKill) == false) { "PlayerRevive bypass leaked to /kill" }

            val changes = listOf(outside, inside).map { BlockSnapshot.create(level.dimension(), level, it) }
            val glass = Blocks.GLASS.defaultBlockState()
            for (pos in originals.keys) check(level.setBlock(pos, glass, Block.UPDATE_CLIENTS))
            check(bus.post(BlockEvent.EntityMultiPlaceEvent(changes, glass, exposed)).isCanceled)
            check(bus.post(BlockEvent.EntityPlaceEvent(changes.last(), glass, exposed)).isCanceled)
            check(!bus.post(BlockEvent.EntityPlaceEvent(changes.first(), glass, exposed)).isCanceled)
            check(bus.post(BlockEvent.BreakEvent(level, inside, glass, exposed)).isCanceled)
            check(!bus.post(BlockEvent.BreakEvent(level, outside, glass, exposed)).isCanceled)
            check(!level.destroyBlock(inside, false) && level.getBlockState(inside) == glass)

            check(bus.post(ExplosionEvent.Start(level, blast(0.0))).isCanceled)
            check(!bus.post(ExplosionEvent.Start(level, blast(-0.1))).isCanceled)
            for (x in listOf(-0.1, 0.1)) {
                val explosion = blast(x)
                explosion.toBlow.addAll(listOf(inside, outside))
                val entities = mutableListOf<Entity>(covered, exposed)
                val result = bus.post(ExplosionEvent.Detonate(level, explosion, entities))
                check(result.affectedBlocks == if (x < 0) listOf(outside) else emptyList<BlockPos>())
                check(result.affectedEntities == if (x < 0) listOf(exposed) else emptyList<Entity>())
            }

            // The drone attachment compatibility is optional; when present it must reuse the
            // match checks for the impact point and the vehicle independently.
            val skyfrontBridge = try {
                Class.forName("ru.svocraft.superbextras.compat.SvoWorldProtection")
            } catch (_: ClassNotFoundException) {
                null
            }
            val protectsPoint = skyfrontBridge?.getMethod("protectsPoint", Level::class.java, Vec3::class.java)
            val protectsEntity = skyfrontBridge?.getMethod("protectsEntity", Entity::class.java)
            if (protectsPoint != null && protectsEntity != null) {
                check(protectsPoint.invoke(null, level, covered.position()) == true)
                check(protectsPoint.invoke(null, level, exposed.position()) == false)
                check(protectsEntity.invoke(null, covered) == true)
                check(protectsEntity.invoke(null, exposed) == false)

                // Invoke only the newly added contact component on a native Detonate event.
                // Keep the protected target in the event list deliberately, to prove the
                // explicit checks still work independently of the earlier HIGHEST filter.
                val contact = Class.forName("ru.svocraft.superbextras.compat.SkyfrontRpgImpact")
                val detonate = contact.getMethod("detonate", Entity::class.java, Entity::class.java,
                    Entity::class.java, ItemStack::class.java, Runnable::class.java)
                val onDetonate = contact.getMethod("onDetonate", ExplosionEvent.Detonate::class.java)
                fun mountedContact(center: Vec3, targetPos: Vec3, listed: Boolean, allowed: Boolean) {
                    val vehicle = checkNotNull(ModEntities.BRADLEY.get().create(level))
                    try {
                        vehicle.setPos(targetPos.x, targetPos.y, targetPos.z)
                        vehicle.health = vehicle.getMaxHealth()
                        val before = vehicle.health
                        val entities = mutableListOf<Entity>()
                        if (listed) entities.add(vehicle)
                        val event = ExplosionEvent.Detonate(level,
                            Explosion(level, exposed, center.x, center.y, center.z, 1f, false,
                                Explosion.BlockInteraction.DESTROY), entities)
                        detonate.invoke(null, exposed, p, vehicle, ItemStack(ModItems.RPG_ROCKET_STANDARD.get()),
                            Runnable { onDetonate.invoke(null, event) })
                        check((vehicle.health < before) == allowed) {
                            "Mounted RPG contact protection mismatch (center=$center, target=$targetPos, listed=$listed)"
                        }
                        check(event.affectedEntities.contains(vehicle) == (listed && !allowed))
                    } finally {
                        vehicle.discard()
                    }
                }
                mountedContact(covered.position(), exposed.position(), true, false)
                mountedContact(exposed.position(), covered.position(), true, false)
                mountedContact(exposed.position(), exposed.position(), false, false)
                mountedContact(exposed.position(), exposed.position(), true, true)
            }

            // Drive the real SBW block handler with an immutable batch. No random
            // raycasting, live entities or destructive explosion in the demo world.
            val sbw = CustomExplosion(level, exposed, 1f, -0.1, 80.5, 7.5, 1f, Explosion.BlockInteraction.DESTROY)
            sbw.toBlow.addAll(listOf(inside, outside))
            sbw.finalizeExplosion(false)
            check(level.getBlockState(inside) == glass && level.isEmptyBlock(outside)) { "SBW block protection failed" }

            ActiveModeGuard.setIdle()
            check(!damage(covered, level.damageSources().generic()))
            check(level.destroyBlock(inside, false))
            if (protectsPoint != null && protectsEntity != null) {
                check(protectsPoint.invoke(null, level, covered.position()) == false)
                check(protectsEntity.invoke(null, covered) == false)
                println("SUITE PASS skyfront-protection")
            }
            println("SUITE PASS safezone")
        } finally {
            ActiveModeGuard.setIdle()
            MatchRuntimeAccess.clear(runtime)
            bus.unregister(listener)
            for ((pos, state) in originals) level.setBlock(pos, state, Block.UPDATE_CLIENTS)
        }
    }
}
