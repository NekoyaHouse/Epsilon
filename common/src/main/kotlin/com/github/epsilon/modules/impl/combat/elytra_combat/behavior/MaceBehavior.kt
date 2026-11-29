package com.github.epsilon.modules.impl.combat.elytra_combat.behavior

import com.github.epsilon.modules.impl.combat.elytra_combat.ElytraCombat
import com.github.epsilon.modules.impl.combat.elytra_combat.combat.CombatHitTracker
import com.github.epsilon.modules.impl.combat.elytra_combat.combat.CombatWeaponController
import com.github.epsilon.modules.impl.combat.elytra_combat.flight.*
import com.github.epsilon.modules.impl.combat.elytra_combat.target.TargetSnapshot
import net.minecraft.core.BlockPos
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.tan

/**
 * SlimefunHelper ElytraBot 的空中/地面重锤行为，统一输出 Epsilon FlightIntent。
 * 每 tick 有界执行状态迁移；攻击走 InteractionManager，确认猛击后才强制开始下一轮拉升。
 * 地面目标和有顶维度使用外扩拉升，顶棚附近单独下降，避免一直等待不可到达的高度。
 */
class MaceBehavior : ElytraCombatBehavior {
    private enum class State { NONE, PULL_UP, FOLLOW, WAIT_ATTACK, CEILING_FOLLOW }
    private var state = State.NONE
    private var pullUpStart = 0
    private var waitTicks = 0
    private var lastFallDistance = 0.0
    private var lastAttackTick = Int.MIN_VALUE
    private var lastConfirmedTick = Int.MIN_VALUE
    private var target: TargetSnapshot? = null
    private var direction = Vec3.ZERO
    private var headBlocked = false
    private var feetBlocked = false
    private var nearCeiling = false
    private var groundBehavior = false
    private var heightLimited = false
    private var lastGroundCandidate: BlockPos? = null

    override fun reset() {
        state = State.NONE
        pullUpStart = 0
        waitTicks = 0
        lastFallDistance = 0.0
        lastAttackTick = Int.MIN_VALUE
        lastConfirmedTick = Int.MIN_VALUE
        target = null
        direction = Vec3.ZERO
        lastGroundCandidate = null
    }

    override fun tick(bot: ElytraCombat, target: TargetSnapshot?, planner: FlightIntentPlanner, planConfig: FlightPlanConfig): FlightIntent {
        if (target == null) {
            reset()
            return FlightIntent.idle(bot.playerLook())
        }
        this.target = target
        val player = bot.player()
        if (pullUpStart == -1) pullUpStart = player.tickCount
        val dimension = player.level().dimensionType()
        heightLimited = bot.netherOptimize && dimension.hasCeiling() && player.y < dimension.minY() + dimension.logicalHeight()
        val useGround = target.supported || heightLimited
        if (useGround != groundBehavior) {
            state = State.NONE
            lastGroundCandidate = null
        }
        groundBehavior = useGround
        headBlocked = blocked(bot, 0.25)
        feetBlocked = blocked(bot, -0.25)
        nearCeiling = blocked(bot, bot.ceilingFallHeight)
        val position = if (bot.maceUsePredictor) target.predictedPosition else target.position
        if (feetBlocked && state != State.PULL_UP) enter(State.PULL_UP, bot)
        // 上游 StateMachine 会在同一 tick 继续执行新状态；设置上限避免几何边界造成环路。
        val visited = mutableSetOf<State>()
        for (iteration in 0 until 8) {
            val before = state
            visited.add(before)
            direction = when (state) {
                State.NONE -> {
                    enter(if (player.fallDistance > 4.0 && player.y > target.position.y + 4.0) State.FOLLOW else State.PULL_UP, bot)
                    Vec3.ZERO
                }
                State.PULL_UP -> {
                    val height = pullUpHeight(bot, position)
                    val threshold = if (bot.maceTryFollowPredictor) position.y else target.position.y
                    val extraTicks = if (heightLimited) bot.netherPullUpTicks else bot.macePullUpTicks
                    val reached = player.y >= threshold + height ||
                        player.y > threshold && player.tickCount - pullUpStart > extraTicks + height
                    if (!feetBlocked && !belowReach(bot, target) && (headBlocked || reached) && !mustWaitForUse(bot)) {
                        enter(State.FOLLOW, bot)
                        Vec3.ZERO
                    } else if (mustWaitForUse(bot) && headBlocked) {
                        player.position().subtract(position).multiply(1.0, 0.0, 1.0)
                    } else pullUp(bot, target, position, height)
                }
                State.FOLLOW -> {
                    val follow = follow(bot, target, position, if (target.supported) bot.followGroundHeight else 0.0)
                    when {
                        player.fallDistance < 1.0E-6 && lastFallDistance > 1.0E-6 || mustWaitForUse(bot) -> enter(State.PULL_UP, bot)
                        headBlocked && belowReach(bot, target) -> enter(State.PULL_UP, bot)
                        bot.ceilingOptimize && nearCeiling && (player.fallDistance < bot.ceilingFallHeight || follow.y >= 0.0) &&
                            (!bot.ceilingSkipSpear || !CombatWeaponController.isHoldingSpear(player)) -> enter(State.CEILING_FOLLOW, bot)
                        follow.y >= 0.0 -> {
                            if (bot.ceilingOptimize && nearCeiling && bot.ceilingSkipSpear && CombatWeaponController.isHoldingSpear(player)) {
                                // 持矛时沿顶棚水平飞行，避免抬头撞顶。
                            } else enter(State.PULL_UP, bot)
                        }
                        target.supported && !inAttackRange(bot, target) && !LocalFlightAvoidance.isSegmentClear(
                            player, player.position(), player.position().add(follow.normalize().scale(0.1))) -> enter(State.PULL_UP, bot)
                    }
                    if (follow.y >= 0.0 && nearCeiling) Vec3(follow.x, 0.0, follow.z) else follow
                }
                State.WAIT_ATTACK -> {
                    if (++waitTicks > 1) enter(if (target.supported) State.NONE else State.FOLLOW, bot)
                    follow(bot, target, position, 0.0)
                }
                State.CEILING_FOLLOW -> {
                    val descended = player.y < target.position.y - bot.ceilingFallHeight
                    if (!bot.ceilingOptimize || descended || !nearCeiling || mustWaitForUse(bot)) {
                        // 先保留本 tick 的下降完成状态，让攻击调度可检查下降阈值。
                        if (descended && bot.ceilingAttackAfterDescent) tryAttack(bot, target)
                        enter(if (!bot.ceilingOptimize) State.FOLLOW else State.PULL_UP, bot)
                        Vec3.ZERO
                    } else {
                        val down = follow(bot, target, position, -bot.ceilingFallHeight)
                        Vec3(down.x, minOf(0.0, down.y), down.z)
                    }
                }
            }
            if (before == state) break
            if (state in visited) {
                // 拉升高度已到但下降方向仍无效时先沿拉升机动飞一 tick，不能输出零速度。
                direction = pullUp(bot, target, position, pullUpHeight(bot, position))
                if (direction.lengthSqr() < 1.0E-8) direction = Vec3(player.lookAngle.x, 1.0, player.lookAngle.z)
                break
            }
        }
        if (state == State.FOLLOW || feetBlocked || state == State.CEILING_FOLLOW && !bot.ceilingAttackAfterDescent) {
            tryAttack(bot, target)
        }
        lastFallDistance = player.fallDistance
        val pullingUp = state == State.PULL_UP
        direction = SpearThreat.adjustMace(bot, target, direction, pullingUp)
        ElytraDebug.log(ElytraDebug.SLOT_MACE_STATE, "mace.state", "$state ground=$groundBehavior ceiling=$nearCeiling feet=$feetBlocked")
        if (direction.lengthSqr() < 1.0E-8) return FlightIntent.idle(bot.playerLook())
        val desired = direction.normalize().scale(10.0)
        return planner.plan(player, FlightIntent(desired, desired.normalize(), bot.controlMode == ElytraCombat.ControlMode.DirectVelocity, true),
            player.position().add(direction), planConfig.copy(stopDistance = 0.5))
    }

    private fun enter(next: State, bot: ElytraCombat) {
        if (state == next) return
        state = next
        if (next == State.PULL_UP) pullUpStart = bot.player().tickCount
        if (next == State.WAIT_ATTACK) waitTicks = 0
    }

    private fun pullUpHeight(bot: ElytraCombat, position: Vec3): Double {
        var height = if (heightLimited) bot.netherHeight else if (groundBehavior) bot.maceGroundHeight else bot.maceHeight
        if (bot.maceChaseYBias) {
            height += maxOf(0.0, bot.player().position().subtract(position).horizontalDistance() - bot.maceChaseBiasRange) * bot.maceChaseBiasPerBlock
        }
        return height
    }

    private fun pullUp(bot: ElytraCombat, target: TargetSnapshot, position: Vec3, height: Double): Vec3 {
        val player = bot.player()
        var result: Vec3? = null
        if (groundBehavior && target.supported && position.y <= player.y) {
            val delta = player.position().subtract(position)
            val horizontal = delta.horizontalDistance()
            result = if (horizontal < height && delta.y > horizontal) delta else {
                var outward = Vec3(delta.x, 0.0, delta.z).normalize()
                if (outward.lengthSqr() < 1.0E-8) outward = Vec3(1.0, 0.0, 0.0)
                outward.scale(height).add(0.0, height, 0.0).subtract(delta)
            }
        } else if (groundBehavior && !target.supported && !target.entity.level().noCollision(
                target.entity, target.entity.boundingBox.move(position.subtract(target.position)).expandTowards(0.0, 1.0, 0.0))) {
            result = position.add(0.0, 1.0, 0.0).subtract(player.position())
        } else if (bot.maceSmoothFlight && !target.supported && position.y >= player.y) {
            var radius = bot.maceEngageRange
            if (bot.maceDynamicCircle) radius += minOf(maxOf(0.0, position.y - player.y - bot.maceCircleHeight), bot.maceCircleMaxHeight) * bot.maceCircleGrowth
            if (groundBehavior) radius *= 0.5
            radius += bot.maceCircleExtraRange
            val center = position.add(0.0, target.entity.bbHeight * 0.5, 0.0)
            var tangent = CombatFlightMath.upperTangent(center, radius, player.eyePosition)
            val delta = player.eyePosition.subtract(center)
            val distance = if (bot.maceOutPullHorizontal) delta.horizontalDistance() else delta.length()
            if (distance < bot.maceOutPullRange) {
                tangent = tangent.normalize().add(Vec3(delta.x, 0.0, delta.z).normalize().scale(bot.maceOutPullRatio))
            }
            if (tangent.y > 0.0) result = tangent.normalize().scale(10.0)
        }
        if (result == null && bot.macePullUpAttack && !target.supported) {
            val delta = position.subtract(player.position())
            if (delta.horizontalDistance() < bot.macePullAttackHorizontal) {
                val sign = if (player.y < position.y + bot.macePullAttackMinY) -1.0 else 1.0
                if (player.y < position.y + bot.macePullAttackMaxY) result = delta.normalize().multiply(sign * 10.0, 0.0, sign * 10.0).add(0.0, 10.0, 0.0)
            }
        }
        var movement = result ?: position.add(0.0, height, 0.0).subtract(player.position())
        if (!target.supported && movement.horizontalDistance() < bot.macePersistentDirection && movement.dot(player.deltaMovement.multiply(1.0, 0.0, 1.0)) < 0.0) {
            movement = movement.multiply(-1.0, 1.0, -1.0)
        }
        return movement
    }

    private fun follow(bot: ElytraCombat, target: TargetSnapshot, predicted: Vec3, offset: Double): Vec3 {
        if (groundBehavior && target.supported) return groundApproach(bot, target, offset)
        val player = bot.player()
        val realY = target.position.y + offset
        val lerpY = predicted.y * bot.maceYLevelWeight + target.position.y * (1.0 - bot.maceYLevelWeight) + offset
        var point = Vec3(predicted.x, lerpY, predicted.z)
        fun valid(vector: Vec3): Boolean {
            if (vector.y >= 0.0) return false
            val pitch = Math.toDegrees(atan2(-vector.y, vector.horizontalDistance()))
            return pitch >= bot.maceMinDownPitch || target.entity.boundingBox.distanceToSqr(
                player.eyePosition.add(vector.normalize().scale(bot.maxFlightSpeed))) < player.entityInteractionRange() * player.entityInteractionRange()
        }
        if (bot.macePredictLine) {
            val distance = player.position().distanceTo(point)
            if (distance > bot.macePredictStartDistance) {
                val extra = minOf((distance - bot.macePredictStartDistance) * bot.macePredictPerBlock, bot.maceMaxPrediction)
                val extraPosition = predicted.add(target.velocity.scale(extra))
                val candidate = Vec3(extraPosition.x, extraPosition.y * bot.maceYLevelWeight + target.position.y * (1.0 - bot.maceYLevelWeight) + offset, extraPosition.z)
                    .subtract(player.position())
                if (valid(candidate)) return optimizeDown(bot, candidate)
                if (bot.maceContinuePullUp) {
                    val climb = pullUp(bot, target, predicted, pullUpHeight(bot, predicted))
                    return Vec3(climb.x, maxOf(0.01, climb.y), climb.z)
                }
            }
        }
        var movement = point.subtract(player.position())
        if (point.distanceToSqr(player.position()) < bot.maceChooseDownDistance * bot.maceChooseDownDistance ||
            movement.y >= 0.0 && bot.maceFollowDownWhenLow) {
            point = Vec3(point.x, realY, point.z)
            movement = point.subtract(player.position())
            if (!valid(movement)) movement = Vec3(point.x, lerpY - bot.maceFollowMinHeight, point.z).subtract(player.position())
        }
        if (!valid(movement) || lerpY - bot.maceFollowMinHeight > player.y) movement = Vec3(movement.x, 0.0, movement.z)
        return optimizeDown(bot, movement)
    }

    private fun optimizeDown(bot: ElytraCombat, vector: Vec3): Vec3 {
        return if (bot.maceAngleOptimize && vector.y < 0.0) Vec3(vector.x, -vector.horizontalDistance() * tan(Math.toRadians(bot.maceDownAngle)), vector.z) else vector
    }

    private fun groundApproach(bot: ElytraCombat, target: TargetSnapshot, offset: Double): Vec3 {
        val player = bot.player()
        val targetEye = target.entity.eyePosition
        val hit = player.level().clip(ClipContext(player.eyePosition, targetEye, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player))
        val fallback = target.position.add(0.0, offset, 0.0).subtract(player.position())
        if (hit.type == HitResult.Type.MISS) {
            lastGroundCandidate = null
            return fallback
        }
        // 交战距离不等于武器攻击距离；候选落点必须能以原版近战触及目标。
        val reach = player.entityInteractionRange()
        fun usable(pos: BlockPos): Boolean {
            val center = Vec3.atCenterOf(pos)
            val eye = center.add(0.0, player.eyeHeight.toDouble(), 0.0)
            if (target.entity.boundingBox.distanceToSqr(eye) > (reach + 0.5) * (reach + 0.5)) return false
            if (!LocalFlightAvoidance.isSegmentClear(player, player.position(), center)) return false
            val box = player.getDimensions(player.pose).makeBoundingBox(center)
            return player.level().noCollision(player, box) && player.level().clip(
                ClipContext(eye, targetEye, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)).type == HitResult.Type.MISS
        }
        lastGroundCandidate?.let { if (usable(it)) return Vec3.atCenterOf(it).subtract(player.position()) }
        val radius = ceil(reach).toInt().coerceIn(1, 6)
        val origin = hit.blockPos
        val candidates = ArrayList<BlockPos>()
        for (x in -radius..radius) for (y in -radius..radius) for (z in -radius..radius) candidates.add(origin.offset(x, y, z))
        lastGroundCandidate = candidates.sortedBy { Vec3.atCenterOf(it).distanceToSqr(targetEye) }.firstOrNull(::usable)
        return lastGroundCandidate?.let { Vec3.atCenterOf(it).subtract(player.position()) } ?: fallback
    }

    private fun blocked(bot: ElytraCombat, y: Double): Boolean =
        !LocalFlightAvoidance.isSegmentClear(bot.player(), bot.player().position(), bot.player().position().add(0.0, y, 0.0))

    private fun belowReach(bot: ElytraCombat, target: TargetSnapshot) = bot.player().y < target.position.y - 4.62
    private fun mustWaitForUse(bot: ElytraCombat) = bot.maceConsiderUse && bot.player().isUsingItem
    private fun inAttackRange(bot: ElytraCombat, target: TargetSnapshot) = bot.player().isWithinEntityInteractionRange(target.entity, 0.0)

    private fun tryAttack(bot: ElytraCombat, target: TargetSnapshot) {
        val player = bot.player()
        if (lastAttackTick == player.tickCount || mustWaitForUse(bot) || !inAttackRange(bot, target)) return
        if (CombatWeaponController.attackMace(target.entity, bot.maceAntiShield, bot.maceSwingHand, 0.0,
                bot.maceMinFallDistance, bot.maceExtraAttack, bot.maceAttackThreshold.toFloat(), bot.maceGlideFix)) lastAttackTick = player.tickCount
    }

    fun postTick(bot: ElytraCombat) {
        val target = target ?: return
        if (state == State.FOLLOW) tryAttack(bot, target)
    }

    override fun onAttack(target: LivingEntity) {
        // 保持下降追击；上行或击中确认后才重开，避免普通挥击让飞行逐 tick 反向。
        if (!feetBlocked && direction.y >= 0.0) {
            state = State.PULL_UP
            pullUpStart = -1
        }
    }

    override fun onHit(hitType: CombatHitTracker.HitType) {
        val tick = target?.entity?.tickCount ?: return
        if (hitType == CombatHitTracker.HitType.MACE && (lastConfirmedTick == Int.MIN_VALUE || tick - lastConfirmedTick > 5)) {
            lastConfirmedTick = tick
            state = State.PULL_UP
            pullUpStart = -1
        }
    }

    override fun stateName() = state.name
}
