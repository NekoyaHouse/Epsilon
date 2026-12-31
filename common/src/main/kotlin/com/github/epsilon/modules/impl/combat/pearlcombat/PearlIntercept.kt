package com.github.epsilon.modules.impl.combat.pearlcombat

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.ClientEntityEvent
import com.github.epsilon.events.impl.ClientTickEvent
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.RespawnEvent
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
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.PearlNetwork
import com.github.epsilon.modules.impl.combat.pearlcombat.helper.observePearl
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl
import net.minecraft.world.item.Items
import net.minecraft.world.phys.Vec3

object PearlIntercept : Module("Pearl Intercept", Category.COMBAT) {
    private val pauseOnScreen by boolSetting("Pause On Screen", false)
    private val pauseOnEat by boolSetting("Pause On Eat", false)
    private val swingHand by boolSetting("Swing Hand", true)
    private val detectRange by doubleSetting("Detect Range", 32.0, 6.0..64.0, 1.0)
    private val interceptRange by doubleSetting("Intercept Range", 22.0, 3.0..42.0, 1.0)
    private val ignoreFriends by boolSetting("Ignore Friends", true)

    private const val MAX_FLIGHT_TICKS = 32

    private val flight = PearlFlight()
    private val fired = mutableSetOf<Int>()
    private var previousSlot = -1

    init {
        onEnable {
            PearlNetwork.acquire()
        }

        onDisable {
            PearlNetwork.release()
            clearState()
        }

        handler<GameLeftEvent> {
            clearState()
        }

        handler<RespawnEvent> {
            clearState()
        }

        handler<ClientEntityEvent.Removed> {
            fired.remove(it.entity.id)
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

            val stack = player.inventory.getItem(slot.slot)
            if (stack.item !== Items.WIND_CHARGE || player.cooldowns.isOnCooldown(stack)) return@safeEventHandler
            if (slot.isMainHand() && player.inventory.selectedSlot != slot.slot) {
                if (previousSlot == -1) previousSlot = player.inventory.selectedSlot
                player.inventory.selectedSlot = slot.slot
            }
            val hand = slot.getHand()
            if (gameMode.useItem(player, hand).consumesAction()) {
                fired.add(plan.pearl.id)
                SwingMode.of(swingHand).interactSwing(hand)
            }
        }

        safeEventHandler<ClientTickEvent.Post> {
            if (previousSlot != -1) {
                val target = previousSlot
                previousSlot = -1
                if (player.inventory.selectedSlot != target) {
                    player.inventory.selectedSlot = target
                }
            }
        }
    }

    private fun NonNullContext.findPlan(eye: Vec3, inherited: Vec3): Plan? {
        val pearls = level.getEntitiesOfClass(ThrownEnderpearl::class.java, player.boundingBox.inflate(detectRange))
        if (pearls.isEmpty()) return null
        val timing = PearlNetwork.timing()
        var best: Plan? = null
        for (pearl in pearls) {
            val owner = pearl.owner as? Player ?: continue
            if (owner.uuid == player.uuid || ignoreFriends && FriendManager.isFriend(owner)) continue
            val distanceSq = pearl.position().distanceToSqr(eye)
            if (!pearl.isAlive || pearl.id in fired || distanceSq > detectRange * detectRange) continue

            val observed = observePearl(pearl, owner, timing) ?: continue
            val shot = flight.findShot(
                pearl, observed, eye, inherited, limit = best?.shot?.ticks ?: MAX_FLIGHT_TICKS, range = interceptRange
            ) ?: continue
            if (best == null || shot.ticks < best.shot.ticks || shot.clearance > best.shot.clearance) {
                best = Plan(pearl, shot)
            }
        }
        return best
    }

    private fun clearState() {
        fired.clear()
        previousSlot = -1
    }

    private data class Plan(val pearl: ThrownEnderpearl, val shot: InterceptSolver.Shot)
}
