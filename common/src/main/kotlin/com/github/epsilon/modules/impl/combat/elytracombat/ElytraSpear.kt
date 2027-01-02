package com.github.epsilon.modules.impl.combat.elytracombat

import com.github.epsilon.debugbridge.ModuleDebugBuilder
import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.*
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.gameplay.rotation.RotationUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.jvm.runSafe
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.combat.elytracombat.helper.*
import com.github.epsilon.modules.impl.movement.elytrafly.ElytraFly
import com.github.epsilon.settings.ViaVersionComparison
import com.github.epsilon.settings.viaOnly
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Pose
import net.minecraft.world.item.component.PiercingWeapon
import net.minecraft.world.phys.Vec3

object ElytraSpear : Module("Elytra Spear", Category.COMBAT) {
    private const val RETRY_TARGET_TICKS = 100
    private const val RECOVERY_GUARD_TICKS = 50

    private val targets = AerialTargets(this)
    private val fakeFly by boolSetting("Fake Fly", false)
    private val fireworkControl by boolSetting("Firework Control", false)
    private val viaPosRot by boolSetting("Via PosRot", true).viaOnly(
        ViaVersionComparison.LESS_OR_EQUAL, "1.20.6"
    )
    private val chargeLead by intSetting("Charge Lead", 4, 1..10, 1)
    private val pullUp by intSetting("Pull Up", 6, 3..12, 1)

    private val useFakeFly get() = fakeFly || (ElytraFly.isEnabled && ElytraFly.isFakeFlySettingEnabled())
    private val useFireworkControl get() = fireworkControl || (ElytraFly.isEnabled && ElytraFly.usesGrimBoost())

    fun wantsFakeFly() = isEnabled && fakeFly
    fun wantsFireworkControl() = isEnabled && fireworkControl
    fun wantsViaPosRot() = isEnabled && viaPosRot
    fun isPiloting() = isEnabled && (approach != null || recovery > 0)

    private val equipment = ElytraEquipment()
    private val boost = SpearBoost(equipment)
    private val charge = SpearCharge(equipment)
    private val unreachable = HashMap<Int, Int>()
    private var target: LivingEntity? = null
    private var approach: SpearApproach? = null
    private var jump: Boolean? = null
    private var crouch = false
    private var crouchTicks = 0
    private var ignite = false
    private var postBoostSlot: Int? = null
    private var recovery = 0
    private var exitDirection: Vec3? = null
    private var guardTicks = 0
    private var lastHitDisengageTick = Int.MIN_VALUE / 2

    init {
        onDisable {
            runSafe {
                charge.release()
                restoreOnLanding()
            }
            resetFlight()
            ElytraFly.onCombatDisable()
        }

        handler<GameLeftEvent>(alwaysListening = true) {
            clearWorld()
        }

        handler<LevelUpdateEvent>(alwaysListening = true) {
            clearWorld()
        }

        handler<RespawnEvent>(alwaysListening = true) {
            clearWorld()
        }

        safeEventHandler<StartUseItemEvent>(EventPriority.HIGH, alwaysListening = true) { event ->
            if (approach != null || recovery > 0 || equipment.originalHotbarSlot() != player.inventory.selectedSlot) {
                event.cancel()
            }
        }

        safeEventHandler<PlayerTickEvent.Pre>(EventPriority.HIGH, alwaysListening = true) {
            jump = null
            crouch = false
            ignite = false
            postBoostSlot = null
            if (it.isCancelled) return@safeEventHandler
            if (!isEnabled) {
                if (equipment.hasSwap) restoreOnLanding()
                return@safeEventHandler
            }
            tickFlight()
            val canGlide = player.isFallFlying || (jump == true && !player.onClimbable()) || (useFakeFly && !player.onGround())
            if (ignite && canGlide && !ElytraEquipment.handActionThisTick) {
                if (useFakeFly) {
                    boost.fireInFakeFly(useViaPosRot = viaPosRot)
                } else {
                    postBoostSlot = boost.prepare()
                }
            }
        }

        safeEventHandler<KeyboardInputEvent>(EventPriority.LOW) { event ->
            jump?.let {
                event.forward = if (player.isInWater) 1f else 0f
                event.strafe = 0f
                event.jump = it
                event.sneak = crouch
                event.sprint = false
            }
        }

        safeEventHandler<PlayerTickEvent.Post>(alwaysListening = true) {
            val slot = postBoostSlot
            if (slot != null) {
                boost.fire(slot, useViaPosRot = viaPosRot)
                return@safeEventHandler
            }
            // 连续使用烟花和矛时直接切槽。空闲刻在原版发送刻结束包前同步还槽。
            if (ElytraEquipment.handActionThisTick || player.isUsingItem) return@safeEventHandler
            if (equipment.restoreHotbarSlot()) gameMode.ensureHasSentCarriedItem()
        }
    }

    override fun getInfo() = target?.takeIf { it.isAlive }?.name?.string

    override fun collectDebugData(out: ModuleDebugBuilder) {
        out.put("fakeFly", useFakeFly)
        out.put("fireworkControl", useFireworkControl)
        out.put("viaPosRot", viaPosRot)
        out.put("hasTarget", target != null)
        out.put("hasApproach", approach != null)
        out.put("recovery", recovery)
        out.put("guardTicks", guardTicks)
        target?.let { out.put("targetName", it.name.string) }
        runSafe {
            out.put("holdingSpear", charge.holding(player))
            out.put("boostActive", boost.active())
        }
    }

    fun holdingSpear(player: LocalPlayer) = isEnabled && charge.holding(player)

    private fun clearWorld() {
        equipment.clear()
        boost.reset()
        charge.clear()
        resetFlight()
        ElytraFly.onCombatDisable()
    }

    private fun resetFlight() {
        target = null
        resetApproach()
        unreachable.clear()
        jump = null
        ignite = false
        postBoostSlot = null
        recovery = 0
        guardTicks = 0
        exitDirection = null
        lastHitDisengageTick = Int.MIN_VALUE / 2
    }

    private fun resetApproach() {
        approach = null
        crouchTicks = 0
    }

    // 关闭模块或目标消失时仍保留空中的鞘翅，落地再按原物品校验换回。
    private fun NonNullContext.restoreOnLanding() {
        if (player.isAlive && (player.onGround() || player.isInWater)) equipment.restoreOriginal()
    }

    private fun NonNullContext.tickFlight() {
        if (!player.isAlive || player.isSpectator || player.isPassenger || player.abilities.flying ||
            player.hasEffect(MobEffects.LEVITATION) || player.isInLava
        ) {
            charge.release()
            resetFlight()
            return
        }
        if (recovery > 0) {
            recover()
            return
        }
        // 原版仅在服务端判定蓄力刺击。反馈属于攻击者，即使受击者已移除也能拉起。
        if (charge.holding(player) &&
            player.tickCount - lastHitDisengageTick > 4 &&
            player.getTicksSinceLastKineticHitFeedback(1f) in 1f..2f
        ) {
            lastHitDisengageTick = player.tickCount
            disengage(keepCharge = useFireworkControl && !useFakeFly)
            return
        }
        if (unreachable.isNotEmpty()) unreachable.values.removeIf { it <= player.tickCount }
        val entity = targets.select(target) { it.id !in unreachable && PiercingWeapon.canHitEntity(player, it) }
        if (entity !== target) {
            target = entity
            if (approach != null) return disengage()
        }
        val spear = if (entity != null && equipment.canSwap()) charge.find() else null
        val boosted = spear != null && (boost.active() || (useFireworkControl && ElytraFly.hasFirework))
        val grounded = player.onGround() || player.isInWater
        if (useFakeFly && equipment.hasSwap) equipment.restoreOriginal()
        val elytraReady = if (useFakeFly) ElytraFly.hasFakeFlyElytra() else equipment.equipElytra()
        if (entity == null || spear == null ||
            (!boosted && (grounded || approach == null) && !boost.hasRocket()) ||
            (!player.isFallFlying && player.abilities.mayfly) || !elytraReady
        ) {
            when {
                approach != null -> disengage()
                guardTicks > 0 -> recover()
                else -> restoreOnLanding()
            }
            return
        }
        guardTicks = 0
        val current = approach ?: SpearApproach(entity).also { approach = it }
        if (player.isInWater) {
            charge.release()
            jump = true
            steer(RotationUtils.calculate(player.position(), entity.position()).apply { pitch = -35f })
            return
        }
        when (val plan = current.plan(spear, boosted, chargeLead, useFakeFly, useFireworkControl)) {
            SpearApproach.Waiting -> return
            SpearApproach.Blocked -> {
                unreachable[entity.id] = player.tickCount + RETRY_TARGET_TICKS
                target = null
                disengage()
            }

            SpearApproach.BreakOff -> disengage(keepCharge = useFireworkControl && !useFakeFly)
            is SpearApproach.Fly -> fly(plan, spear, boosted)
        }
    }

    private fun NonNullContext.fly(plan: SpearApproach.Fly, spear: SpearCharge.Spear, boosted: Boolean) {
        if (!player.isFallFlying) {
            launch(plan.heading, boosted)
            return
        }
        ignite = (plan.canBoost || (useFireworkControl && !boosted && !charge.holding(player))) && boost.hasRocket()
        if (ignite) charge.release()
        // 使用物品会锁住本刻的视角，先完成转向。
        steer(plan.heading)
        if (!ignite && plan.charge) charge.start(spear, useViaPosRot = viaPosRot)
    }

    private fun NonNullContext.launch(cruise: Rotation, boosted: Boolean) {
        charge.release()
        val standing = player.getDimensions(Pose.STANDING).makeBoundingBox(player.position().add(0.0, 0.45, 0.0))
        crouch = !level.noBlockCollision(player, standing)
        crouchTicks = if (crouch && player.pose == Pose.CROUCHING) crouchTicks + 1 else 0
        if (useFakeFly) {
            if (player.onGround()) {
                jump = !crouch || crouchTicks >= 3
            } else {
                ElytraFly.requestFakeFlyDeploy()
            }
        } else {
            jump = if (player.onGround()) !crouch || crouchTicks >= 3 else !player.input.keyPresses.jump()
        }
        ignite = !boosted
        steer(cruise)
    }

    private fun NonNullContext.steer(heading: Rotation) {
        RotationManager.setRotations(heading, 360.0, RotationPriority.Highest)
    }

    private fun NonNullContext.disengage(keepCharge: Boolean = false) {
        val canKeep = keepCharge && charge.holding(player) &&
                (boost.active() || (useFireworkControl && ElytraFly.hasFirework)) &&
                player.ticksUsingItem < 160
        if (!canKeep) charge.release()
        resetApproach()
        exitDirection = null
        recovery = pullUp
        guardTicks = RECOVERY_GUARD_TICKS
        recover()
    }

    private fun NonNullContext.recover() {
        if (player.onGround() || player.isInLiquid || (!useFakeFly && !equipment.wearingElytra())) {
            recovery = 0
            guardTicks = 0
            restoreOnLanding()
            return
        }
        val boosted = boost.active() || (useFireworkControl && ElytraFly.hasFirework)
        val space = SpearAirspace(player, useFakeFly)
        val pilot = space.pilot(boosted, useFireworkControl)
        val direction = exitDirection ?: pilot.exitDirection().also { exitDirection = it }
        if (recovery == 0) {
            // 暂时无法切入时，防止剩余的助推沿玩家视角冲向地面。
            if (!player.isFallFlying || pilot.canHandBack(player.lookAngle)) {
                guardTicks = 0
                return
            }
            guardTicks--
            val levelOut = player.position().add(direction.scale(8.0))
            if (boosted && space.clear(player.position(), levelOut) &&
                space.clear(player.position(), player.position().add(0.0, -4.0, 0.0))
            ) {
                steer(pilot.follow(levelOut))
                return
            }
        } else recovery--
        if (!player.isFallFlying && !player.abilities.mayfly) {
            if (useFakeFly) ElytraFly.requestFakeFlyDeploy()
            else jump = !player.input.keyPresses.jump()
        }
        val aim = pilot.escape(direction)
        steer(aim)
        ignite = !boosted && (player.deltaMovement.y < -0.25 || player.deltaMovement.length() < 0.8 ||
                !pilot.clearAhead(Vec3.directionFromRotation(aim.pitch, aim.yaw), 5))
        if (ignite) charge.release()
    }
}
