package com.github.epsilon.modules.impl.combat.pearlcombat

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.ClientEntityEvent
import com.github.epsilon.events.impl.ClientTickEvent
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.RespawnEvent
import com.github.epsilon.kernel.gameplay.inventory.FindItemResult
import com.github.epsilon.kernel.gameplay.inventory.InvUtils
import com.github.epsilon.kernel.gameplay.player.DamageUtils
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.managers.FriendManager
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.managers.TargetManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.InterceptSolver
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.PearlChaseSolver
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.PearlChaseSolver.Landing
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.PearlNetwork
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.observePearl
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.ProjectileUtil
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl
import net.minecraft.world.item.Items
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.material.FluidIds
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3

object PearlChase : Module("Pearl Chase", Category.COMBAT) {
    private val ignoreFriends by boolSetting("Ignore Friends", true)
    private val lowHealthPause by boolSetting("Low Health Pause", true)
    private val usingItemPause by boolSetting("Using Item Pause", true)
    private val silentSwap by boolSetting("Silent Swap", true)
    private val swingHand by boolSetting("Swing Hand", true)
    private val minFollowDistance by doubleSetting("Min Follow Distance", 3.0, 0.0..8.0, 0.25)
    private val maxError by doubleSetting("Max Error", 2.0, 0.25..8.0, 0.25)
    private val rotateDelay by intSetting("Rotate Delay", 2, 0..5, 1)
    private val earlyCollisionTicks by intSetting("Early Collision Ticks", 4, 0..10, 1)
    private val preferLast by boolSetting("Prefer Last Landing", true)
    private val landingMargin by intSetting("Landing Tick Margin", 3, 0..20, 1, { preferLast })
    private val maxPendingTicks by intSetting("Max Pending Ticks", 20, 5..60, 1)
    private val simulationSteps by intSetting("Simulation Steps", 400, 100..1200, 20)
    private val timeWeight by doubleSetting("Time Weight", 0.012, 0.0..0.08, 0.001)

    private val tracked = linkedMapOf<ThrownEnderpearl, Int>()
    private var locked: ThrownEnderpearl? = null
    private var lockedAt = 0
    private var previousSlot = -1

    init {
        onEnable {
            PearlNetwork.acquire()
        }

        onDisable {
            PearlNetwork.release()
            clear()
        }

        handler<GameLeftEvent> {
            clear()
        }

        handler<RespawnEvent> {
            clear()
        }

        safeEventHandler<ClientEntityEvent.Added> {
            val pearl = it.entity as? ThrownEnderpearl ?: return@safeEventHandler
            // 生成时可能还拿不到投掷者，后续在主线程重新查询。
            if (pearl.owner !== player) tracked[pearl] = player.tickCount
        }

        handler<ClientEntityEvent.Removed> {
            val pearl = it.entity as? ThrownEnderpearl ?: return@handler
            tracked.remove(pearl)
            if (pearl === locked) locked = null
        }

        safeEventHandler<ClientTickEvent.Pre>(EventPriority.LOWEST) {
            if (tracked.isEmpty()) return@safeEventHandler
            val tick = player.tickCount
            tracked.entries.removeIf { (pearl, added) ->
                !pearl.isAlive || tick - added >= maxPendingTicks || level.getEntity(pearl.id) !== pearl
            }
            if (tracked.isEmpty() || !player.isAlive || player.isSpectator || player.isPassenger ||
                mc.cameraEntity !== player || PearlCatch.isEnabled || usingItemPause && player.isUsingItem
            ) {
                locked = null
                return@safeEventHandler
            }
            val slot = InvUtils.findInHotbar(Items.ENDER_PEARL)
            if (!slot.found() || player.cooldowns.isOnCooldown(player.inventory.getItem(slot.slot)) ||
                lowHealthPause && DamageUtils.enderPearlDamage(player) >= player.health + player.absorptionAmount
            ) {
                locked = null
                return@safeEventHandler
            }

            val motion = InterceptSolver.launchMotion(player) ?: return@safeEventHandler
            val origin = player.eyePosition.subtract(0.0, 0.1f.toDouble(), 0.0)
            // 等待期间每刻从实际出手点重新求解，避免移动、跳跃或落地后沿用旧角度。
            val choices = candidates(origin)
            fun replay(rotation: Rotation) = trace(origin, PearlChaseSolver.launch(rotation, motion))
            for (choice in choices) {
                val aim = PearlChaseSolver.solve(
                    origin, motion, choice.landing, simulationSteps, maxError, timeWeight, ::replay
                ) ?: continue
                if (locked !== choice.pearl) {
                    locked = choice.pearl
                    lockedAt = tick
                }
                RotationManager.updateSmoothed(false)
                RotationManager.setRotations(aim.rotation, 360.0, RotationPriority.Highest)
                if (tick - lockedAt < rotateDelay) return@safeEventHandler

                val actual = replay(RotationManager.getRotation()) ?: return@safeEventHandler
                if (actual.position.distanceToSqr(choice.landing.position) > maxError * maxError) return@safeEventHandler
                if (throwPearl(slot)) {
                    // 同一轮连投只跟一次，随后新生成的珍珠可以再次触发。
                    tracked.keys.removeIf { it.owner === choice.owner }
                    locked = null
                }
                return@safeEventHandler
            }
            locked = null
        }

        safeEventHandler<ClientTickEvent.Post> {
            if (previousSlot != -1) {
                val target = previousSlot
                previousSlot = -1
                if (silentSwap && player.inventory.selectedSlot != target) {
                    player.inventory.selectedSlot = target
                }
            }
        }
    }

    private data class Choice(val pearl: ThrownEnderpearl, val owner: Player, val landing: Landing, val score: Double)

    private fun NonNullContext.candidates(origin: Vec3): List<Choice> {
        val timing = PearlNetwork.timing()
        val choices = tracked.keys.mapNotNull { pearl ->
            val owner = pearl.owner as? Player ?: return@mapNotNull null
            if (owner === player || !owner.isAlive || owner.isSpectator || TargetManager.isSameTeam(owner) ||
                ignoreFriends && FriendManager.isFriend(owner)
            ) return@mapNotNull null
            val observed = observePearl(pearl, owner, timing) ?: return@mapNotNull null
            val hit = trace(observed.position, observed.velocity, pearl, observed.age) ?: return@mapNotNull null
            // 传送点由碰撞前的位置决定，网络延迟只改变剩余时间和选珠顺序。
            val landing = hit.copy(ticks = hit.ticks - observed.remainingTicks)
            if (player.position().distanceToSqr(landing.position) < minFollowDistance * minFollowDistance) {
                return@mapNotNull null
            }
            val distance = origin.distanceTo(landing.position)
            val wait =
                if (pearl === locked) (rotateDelay - (player.tickCount - lockedAt)).coerceAtLeast(0) else rotateDelay
            val late = maxOf(0.0, distance / 1.35 + wait - landing.ticks)
            val score = late * 1.8 + landing.ticks * 0.1 + distance * 0.015
            Choice(pearl, owner, landing, score)
        }
        val byOwner = choices.groupBy { it.owner }
        // 先按玩家分组，只有同一人连投时才比较最后落地的时间。
        return byOwner.values.map { group ->
            val last = group.maxOf { it.landing.ticks }
            group.filter { !preferLast || last - it.landing.ticks <= landingMargin }.minBy { it.score }
        }.sortedBy { if (it.owner === locked?.owner) -1.0 else it.score }
    }

    /** 同一套逐刻碰撞检测用于在飞珍珠与试投角度。未加载的区块和无碰撞的轨迹没有可信落点。 */
    private fun NonNullContext.trace(
        origin: Vec3, initial: Vec3, pearl: ThrownEnderpearl? = null, age: Int = 0
    ): Landing? {
        val source = pearl ?: player
        val owner = pearl?.owner ?: player
        val gravity = pearl?.gravity ?: 0.03
        var from = origin
        var velocity = initial
        var water = pearl?.isInWater ?: false
        for (step in 1..simulationSteps) {
            velocity = PearlChaseSolver.advance(velocity, water, gravity)
            val to = from.add(velocity)
            if (to.y < level.minY || !level.chunkSource.hasChunk(
                    SectionPos.blockToSectionCoord(to.x), SectionPos.blockToSectionCoord(to.z)
                )
            ) return null
            val block = level.clipIncludingBorder(
                ClipContext(
                    from,
                    to,
                    ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE,
                    source
                )
            )
            val end = if (block.type == HitResult.Type.MISS) to else block.location
            val entity = ProjectileUtil.getEntityHitResult(
                level, source, from, end, AABB(from, end).inflate(1.0),
                { it !== owner && it.canBeHitByProjectile() }, InterceptSolver.margin(age + step).toFloat()
            )
            if (entity != null) {
                if (entity.entity === player || pearl == null && step <= earlyCollisionTicks && entity.entity is Player) return null
                return Landing(from, entity.location, step)
            }
            if (block.type != HitResult.Type.MISS) return Landing(from, end, step)
            val pos = BlockPos.containing(to)
            val fluid = level.getFluidState(pos)
            water = fluid.typeHolder().`is`(FluidIds.WATER) && pos.y + fluid.getHeight(level, pos) > to.y
            from = to
        }
        return null
    }

    private fun NonNullContext.throwPearl(slot: FindItemResult): Boolean {
        val stack = player.inventory.getItem(slot.slot)
        if (stack.item !== Items.ENDER_PEARL || player.cooldowns.isOnCooldown(stack)) return false
        if (slot.isMainHand() && player.inventory.selectedSlot != slot.slot) {
            if (silentSwap && previousSlot == -1) previousSlot = player.inventory.selectedSlot
            player.inventory.selectedSlot = slot.slot
        }
        val hand = slot.getHand()
        if (!gameMode.useItem(player, hand).consumesAction()) return false
        SwingMode.of(swingHand).interactSwing(hand)
        return true
    }

    private fun clear() {
        tracked.clear()
        locked = null
        previousSlot = -1
    }
}
