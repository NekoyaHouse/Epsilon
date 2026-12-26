package com.github.epsilon.modules.impl.combat.pearlcombat

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.*
import com.github.epsilon.kernel.gameplay.inventory.InvUtils
import com.github.epsilon.kernel.gameplay.player.PlayerUtils
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.managers.FriendManager
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.InterceptSolver
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.PearlFlight
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.ProjectileUtil
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl
import net.minecraft.world.item.Items
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3

object PearlGuard : Module("Pearl Guard", Category.COMBAT) {
    private val pauseOnScreen by boolSetting("Pause On Screen", false)
    private val pauseOnEat by boolSetting("Pause On Eat", false)
    private val swingHand by boolSetting("Swing Hand", true)
    private val detectRange by doubleSetting("Detect Range", 32.0, 6.0..64.0, 1.0)
    private val interceptRange by doubleSetting("Intercept Range", 22.0, 3.0..42.0, 1.0)
    private val ignoreFriends by boolSetting("Ignore Friends", true)

    private const val MAX_FLIGHT_TICKS = 32

    private val flight = PearlFlight()
    private val spawns = mutableMapOf<Int, Spawn>()
    private val fired = mutableSetOf<Int>()

    init {
        onDisable {
            clearState()
        }

        handler<GameLeftEvent> {
            clearState()
        }

        handler<RespawnEvent> {
            clearState()
        }

        handler<ClientEntityEvent.Added> {
            val pearl = it.entity as? ThrownEnderpearl ?: return@handler
            spawns[pearl.id] = Spawn(pearl.position(), pearl.deltaMovement)
        }

        handler<ClientEntityEvent.Removed> {
            fired.remove(it.entity.id)
            spawns.remove(it.entity.id)
        }

        safeEventHandler<ClientTickEvent.Pre>(EventPriority.LOWEST) {
            if (pauseOnScreen && mc.gui.screen() != null) return@safeEventHandler
            if (pauseOnEat && PlayerUtils.isEating()) return@safeEventHandler

            val slot = InvUtils.findInHotbar(Items.WIND_CHARGE)
            if (!slot.found()) return@safeEventHandler
            if (player.cooldowns.isOnCooldown(player.inventory.getItem(slot.slot))) return@safeEventHandler
            val inherited = InterceptSolver.launchMotion(player) ?: return@safeEventHandler
            val plan = findPlan(player.eyePosition, inherited) ?: return@safeEventHandler

            RotationManager.updateSmoothed(false)
            RotationManager.setRotations(plan.shot.rotation, 360.0, RotationPriority.Highest)

            if (!plan.shot.canHit(RotationManager.getRotation())) return@safeEventHandler
            val previous = player.inventory.selectedSlot
            try {
                val stack = player.inventory.getItem(slot.slot)
                if (stack.item !== Items.WIND_CHARGE || player.cooldowns.isOnCooldown(stack)) return@safeEventHandler
                if (slot.isMainHand()) player.inventory.selectedSlot = slot.slot
                val hand = slot.getHand()
                if (gameMode.useItem(player, hand).consumesAction()) {
                    fired.add(plan.pearl.id)
                    SwingMode.of(swingHand).interactSwing(hand)
                }
            } finally {
                if (player.inventory.selectedSlot != previous) {
                    player.inventory.selectedSlot = previous
                }
            }
        }
    }

    private fun NonNullContext.findPlan(eye: Vec3, inherited: Vec3): Plan? {
        val pearls = level.getEntitiesOfClass(ThrownEnderpearl::class.java, player.boundingBox.inflate(detectRange))
        if (pearls.isEmpty()) return null
        var best: Plan? = null
        for (pearl in pearls) {
            val owner = pearl.owner as? Player ?: continue
            if (owner.uuid == player.uuid || ignoreFriends && FriendManager.isFriend(owner)) continue
            val distanceSq = pearl.position().distanceToSqr(eye)
            if (!pearl.isAlive || pearl.id in fired || distanceSq > detectRange * detectRange) continue

            val spawn = spawns[pearl.id]
            val from = predictionStart(pearl, owner, spawn) ?: continue
            // 出生后可能已经飞过一段，按实际轨迹计算碰撞箱余量。
            val age = spawn?.let { InterceptSolver.airTicks(it.origin, from, pearl.deltaMovement, pearl.gravity, 64) }
                ?: pearl.tickCount
            val shot = flight.findShot(
                pearl, from, eye, inherited, lead = 1, limit = best?.shot?.ticks ?: MAX_FLIGHT_TICKS,
                range = interceptRange, startAge = age
            ) ?: continue
            if (best == null || shot.ticks < best.shot.ticks || shot.clearance > best.shot.clearance) {
                best = Plan(pearl, shot)
            }
        }
        return best
    }

    private fun NonNullContext.predictionStart(pearl: ThrownEnderpearl, owner: Player, spawn: Spawn?): Vec3? {
        val actual = pearl.position()
        if (pearl.tickCount == 0 || pearl.isInWater || actual == pearl.positionCodec.base) return actual
        val next = pearl.oldPosition().add(pearl.deltaMovement)
        val expected = spawn?.let {
            InterceptSolver.recoverPosition(it.origin, it.velocity, actual, pearl.deltaMovement, pearl.gravity)
        } ?: next
        if (expected.distanceToSqr(actual) < 1.0e-8) return actual
        val clipped = next.distanceToSqr(actual) >= 1.0e-8
        val from = if (clipped) pearl.oldPosition() else actual
        val margin = InterceptSolver.margin(pearl.tickCount)
        val ownerBox = owner.boundingBox.inflate(margin)
        if (clipped && !ownerBox.inflate(1.0e-5).contains(actual)) return null
        if (expected.subtract(actual).dot(pearl.deltaMovement) <= 0.0) return null
        val synced = ownerBox.move(owner.positionCodec.base.subtract(owner.position()))
        if (synced.clip(from, expected).isPresent) return null
        val context = ClipContext(from, expected, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, pearl)
        if (level.clipIncludingBorder(context).type != HitResult.Type.MISS) return null
        val hit = ProjectileUtil.getEntityHitResult(
            level, pearl, from, expected, AABB(from, expected).inflate(1.0),
            { it !== owner && it.canBeHitByProjectile() }, margin.toFloat()
        )
        return if (hit == null) expected else null
    }

    private fun clearState() {
        fired.clear()
        spawns.clear()
    }

    private data class Spawn(val origin: Vec3, val velocity: Vec3)
    private data class Plan(val pearl: ThrownEnderpearl, val shot: InterceptSolver.Shot)
}
