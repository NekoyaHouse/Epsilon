package com.github.epsilon.modules.impl.movement.elytrafly

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.*
import com.github.epsilon.kernel.gameplay.entity.movement.FlightPhysics
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.jvm.runSafeOrFalse
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.combat.elytracombat.helper.ElytraEquipment
import com.github.epsilon.modules.impl.combat.elytracombat.helper.hasAttachedRocket
import net.minecraft.core.component.DataComponents
import net.minecraft.network.protocol.common.ServerboundPongPacket
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket
import net.minecraft.network.protocol.game.ServerboundUseItemPacket
import net.minecraft.util.Util
import net.minecraft.world.InteractionHand
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.item.Items
import net.minecraft.world.phys.Vec3
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

object ElytraFly : Module("Elytra Fly", Category.MOVEMENT) {
    internal enum class FlyMode {
        General,
        GrimControl
    }

    private enum class RocketBoost {
        Standard,
        Grim
    }

    private val modeSetting = enumSetting("Fly Mode", FlyMode.General) { resetFlight(true) }
    internal val mode by modeSetting
    private val boost by doubleSetting("Boost", 0.0, 0.0..0.5, 0.005)
    private val rocketMode by enumSetting("Rocket Boost Mode", RocketBoost.Standard)
    internal val rocketSpeed by doubleSetting("Rocket Speed", 1.0, 0.0..2.0, 0.01)
    private val maxGrimBoost by doubleSetting("Max Grim Boost", 3.0, 0.0..3.0, 0.01, { rocketMode == RocketBoost.Grim })
    private val safetyMargin by doubleSetting("Safety Margin", 0.2, 0.0..2.0, 0.01)
    private val mute by boolSetting("Mute Elytra", false)
    private val fakeFly by boolSetting("Fake Fly", false) { resetFlight(true) }
    internal val fakeFlyInterval by intSetting("Fake Fly Interval", 8, 4..20, 1, { fakeFly })

    private val equipment = ElytraEquipment()
    private val fake = FakeFly(this, equipment)
    private val control = GrimControlElytraFly(this)
    private val controlling get() = mode == FlyMode.GrimControl

    private var previous = Vec3.ZERO
    private var lastLook: Vec3? = null
    private var includedPosition = true
    private var fireworkUntil = 0L
    internal var hasFirework = false
        private set

    init {
        onEnable {
            resetFlight(true)
        }

        onDisable {
            resetFlight(true)
        }

        handler<GameLeftEvent>(alwaysListening = true) {
            resetFlight(false)
        }

        handler<LevelUpdateEvent>(alwaysListening = true) {
            resetFlight(false)
        }

        handler<RespawnEvent>(alwaysListening = true) {
            resetFlight(false)
        }

        safeEventHandler<PlayerTickEvent.Pre>(alwaysListening = true) { event ->
            // 停用或中断时若鼠标正持有物品，等背包可操作后再恢复胸甲。
            if (equipment.hasSwap && !fake.equipping) equipment.restoreOriginal()
            if (!isEnabled || event.isCancelled) return@safeEventHandler
            if (!player.isAlive || player.isSpectator || player.abilities.flying || player.isPassenger ||
                player.isInLiquid || player.onClimbable() || player.hasEffect(MobEffects.LEVITATION)
            ) {
                resetFlight(true)
                return@safeEventHandler
            }
            if (fakeFly) {
                val request = !player.isFallFlying && mc.options.keyJump.isDown && !player.input.keyPresses.jump()
                fake.tick(request)
                if (!isEnabled) return@safeEventHandler
            }
            if (!player.isFallFlying) {
                hasFirework = false
                control.reset()
                return@safeEventHandler
            }

            // 烟花实体偶尔会缺失一刻。只有见过实体后才沿用计时窗口内的助推。
            hasFirework = (hasFirework && withinFireworkTimeframe()) || hasAttachedRocket()
            if (controlling) control.tick()
        }

        safeEventHandler<TravelEvent> { event ->
            if (controlling && control.paused && player.isFallFlying) event.cancel()
        }

        safeEventHandler<FallFlyingEvent.Movement> { event ->
            if (!usesGrimBoost() || !hasFirework || controlling && control.still) return@safeEventHandler
            val look = RotationManager.getRotation().let { Vec3.directionFromRotation(it.pitch, it.yaw) }
            event.movement = GrimFireworkBox.velocity(
                previous, look, lastLook ?: look, includedPosition,
                FlightPhysics.gravity(player, player.deltaMovement.y), 1.7 * rocketSpeed + maxGrimBoost,
            )
        }

        safeEventHandler<MoveEvent> { event ->
            if (event.isCancelled || boost == 0.0 || !player.isFallFlying || player.isUsingItem) return@safeEventHandler
            val input = player.input.moveVector
            val angle =
                Math.toRadians(RotationManager.getYaw().toDouble()) + atan2(-input.x.toDouble(), input.y.toDouble())
            player.addDeltaMovement(-sin(angle) * boost, 0.0, cos(angle) * boost)
        }

        safeEventHandler<SendPositionEvent>(EventPriority.LOWEST - 1) {
            if (controlling && player.isFallFlying) control.beginPosition(it)
        }
        handler<AfterSendPositionEvent> { control.endPosition() }

        handler<PacketEvent.Receive> { event ->
            if (fakeFly && !event.isCancelled) fake.receive(event)
        }

        safeEventHandler<PacketEvent.Send>(EventPriority.LOWEST - 1) { event ->
            if (event.isCancelled || !mc.isSameThread) return@safeEventHandler
            when (val packet = event.packet) {
                is ServerboundPongPacket -> if (fakeFly && fake.pong(packet)) event.cancel()
                is ServerboundPlayerInputPacket -> if (fakeFly) fake.keepJump(event, packet)
                is ServerboundAcceptTeleportationPacket -> {
                    fake.onCorrection()
                    control.reset()
                    previous = Vec3.ZERO
                    lastLook = Vec3.directionFromRotation(packet.xRot, packet.yRot)
                    includedPosition = true
                }

                is ServerboundUseItemPacket -> {
                    val stack = player.getItemInHand(packet.hand)
                    if (stack.`is`(Items.FIREWORK_ROCKET) && player.isFallFlying) {
                        val duration = stack.get(DataComponents.FIREWORKS)?.flightDuration ?: 1
                        fireworkUntil = Util.getMillis() + (duration + 1) * 500L
                    }
                }

                is ServerboundMovePlayerPacket -> {
                    if (controlling) control.movement(event, packet)
                    if (!event.isCancelled) recordMovement(event.packet as ServerboundMovePlayerPacket)
                }
            }
        }
    }

    override fun getInfo() = modeSetting.translatedValue

    fun mutesElytra() = isEnabled && mute
    fun keepsGliding() = isEnabled && fakeFly && fake.gliding
    fun hidesFallFlying() = keepsGliding()
    fun usesGrimBoost() = isEnabled && rocketMode == RocketBoost.Grim
    fun rocketScale() = if (isEnabled && rocketMode == RocketBoost.Standard) rocketSpeed else 1.0
    fun deferRocket(hand: InteractionHand) = isEnabled && fakeFly && runSafeOrFalse { fake.defer(hand) }

    internal fun withinFireworkTimeframe() = Util.getMillis() < fireworkUntil - (safetyMargin * 1000).toLong()

    private fun resetFlight(flush: Boolean) {
        fake.reset(flush)
        control.reset()
        previous = Vec3.ZERO
        lastLook = null
        includedPosition = true
        hasFirework = false
        fireworkUntil = 0L
    }

    private fun NonNullContext.recordMovement(packet: ServerboundMovePlayerPacket) {
        includedPosition = packet.hasPosition()
        if (includedPosition) {
            val old = player.oldPosition()
            previous = Vec3(packet.getX(old.x), packet.getY(old.y), packet.getZ(old.z)).subtract(old)
        }
        if (packet.hasRotation()) lastLook = Vec3.directionFromRotation(packet.getXRot(0f), packet.getYRot(0f))
    }

    context(nn: NonNullContext)
    internal fun tryRocket(inventory: Boolean) {
        if (nn.player.isUsingItem || ElytraEquipment.handActionThisTick || nn.player.onGround()) return
        val slot = equipment.findItem { stack ->
            stack.`is`(Items.FIREWORK_ROCKET) && !nn.player.cooldowns.isOnCooldown(stack) &&
                    stack.get(DataComponents.FIREWORKS)?.explosions.isNullOrEmpty()
        } ?: return
        if (!inventory && !Inventory.isHotbarSlot(slot) && slot != Inventory.SLOT_OFFHAND) return
        if (fakeFly && fake.gliding && !fake.readyForRocket()) return
        useRocket(slot)
    }

    context(nn: NonNullContext)
    internal fun useRocket(slot: Int) {
        try {
            equipment.useRocket(slot)
        } finally {
            if (equipment.restoreHotbarSlot()) nn.gameMode.ensureHasSentCarriedItem()
        }
    }
}
