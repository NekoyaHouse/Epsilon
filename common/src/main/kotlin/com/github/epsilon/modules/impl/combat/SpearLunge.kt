package com.github.epsilon.modules.impl.combat

import com.github.epsilon.Constants
import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.impl.ClientTickEvent
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.KeyPressEvent
import com.github.epsilon.events.impl.MousePressEvent
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.kernel.gameplay.inventory.EnchantmentUtils
import com.github.epsilon.managers.ModuleManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.impl.KeybindSetting
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.component.DataComponents
import net.minecraft.resources.Identifier
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.ai.attributes.AttributeModifier
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.enchantment.Enchantments
import net.minecraft.world.phys.Vec3
import java.util.*
import java.util.concurrent.ThreadLocalRandom
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

object SpearLunge : Module("Spear Lunge", Category.COMBAT) {

    private const val BUSY_LIMIT = 10
    private const val PROBE_TICKS = 10
    private const val LUNGE_SPEED = 0.4
    private const val DEMOTE_FAILS_REQUIRED = 2

    internal enum class ServerProfile {
        FAST_KEPT,
        SPEAR_KEPT,
        RESET,
    }

    private enum class Mode {
        Legit,
        Blatant,
    }

    enum class SwapRule {
        Detect,
        Kept,
        Reset,
    }

    private enum class Stage {
        IDLE,
        WAITING,
        CHARGING,
        SWAPPED,
    }

    private val learnedProfile = HashMap<String, ServerProfile>()

    private val mode by enumSetting("Mode", Mode.Legit, onChanged = { cancel(true) })
    private val activationKey by keybindSetting("Activation Key", InputConstants.KEY_V)
    private val chargeTolerance by intSetting("Charge Tolerance", 4, 0..5, 1)
    private val swapBack by boolSetting("Swap Back", true, { !blatant() })
    private val swapBackDelay by intSetting("Swap Back Delay", 1, 0..4, 1, { shouldRestore() })
    private val randomizeSwapBackDelay by boolSetting(
        "Randomize Swap Back Delay",
        false,
        { shouldRestore() && swapBackDelay > 0 },
    )
    private val swapBackToSlot by boolSetting("Swap Back To Slot", false, { shouldRestore() })
    private val swapBackSlot by intSetting(
        "Swap Back Slot",
        1,
        1..9,
        1,
        { shouldRestore() && swapBackToSlot },
    )
    private val holdToLunge by boolSetting("Hold To Lunge", false)
    private val chargeAfterSwap by boolSetting("Charge After Swap", true)
    private val swapRule by enumSetting(
        "Swap Rule",
        SwapRule.Detect,
        { chargeAfterSwap },
        onChanged = { cancel(true) },
    )

    private var stage = Stage.IDLE
    private var player: LocalPlayer? = null
    private var level: ClientLevel? = null
    private var chargeRule = LungeSwapPlan.Rule.FAST_KEPT
    private var spearSlot = -1
    private var savedSlot = -1
    private var activeTargetSlot = -1
    private var initialWait = -1
    private var waitingTicks = 0
    private var busyTicks = 0
    private var chargeTicks = 0
    private var requiredCharge = 0
    private var restoreTicksLeft = 0
    private var pendingPress = false
    private var selectedBinding = KeybindUtils.NONE
    private var conflictCheck = 0
    private var conflict = ""
    private var status = "Ready"
    private var lastBlocked = ""
    private var probeTicks = 0
    private var probeServer: String? = null
    private var probeRule: LungeSwapPlan.Rule? = null
    private var probeCollided = false
    private var consecutiveProbeFails = 0
    private var peakSpeed = 0.0
    private var start: Vec3 = Vec3.ZERO

    init {
        onEnable {
            clear()
            player = mc.player
            level = mc.level
            selectedBinding = activationKey
            pendingPress = false
            conflictCheck = 0
            conflict = ""
            probeTicks = 0
            status = "Ready"
        }

        onDisable {
            cancel(true)
            probeTicks = 0
            pendingPress = false
            player = null
            level = null
        }

        handler<GameLeftEvent> {
            cancel(false)
            player = null
            level = null
            probeTicks = 0
            pendingPress = false
        }

        handler<KeyPressEvent> { event ->
            val binding = activationKey
            if (event.action == InputConstants.PRESS && isBindingSet(binding) && event.getKey() == binding) {
                if (canAct()) pendingPress = true
            }
        }

        handler<MousePressEvent> { event ->
            val binding = activationKey
            if (
                event.action == InputConstants.PRESS &&
                isBindingSet(binding) &&
                KeybindUtils.encodeMouseButton(event.button) == binding
            ) {
                if (canAct()) pendingPress = true
            }
        }

        handler<ClientTickEvent.Pre>(EventPriority.LOW) {
            if (player !== mc.player || level !== mc.level) {
                cancel(false)
                player = mc.player
                level = mc.level
                probeTicks = 0
                consecutiveProbeFails = 0
                pendingPress = false
            }

            val binding = activationKey
            if (selectedBinding != binding) {
                cancel(true)
                selectedBinding = binding
                conflictCheck = 0
                pendingPress = false
            }

            if (--conflictCheck <= 0) {
                conflictCheck = 20
                checkBinding(binding)
            }

            val currentPlayer = player
            if (probeTicks > 0 && currentPlayer != null) {
                observeLunge(currentPlayer)
            }

            val playable = canAct()
            val pressed = pendingPress && playable
            pendingPress = false

            if (!playable) {
                cancel(true)
                status = "Paused"
                return@handler
            }

            if (cancelReleasedHold()) return@handler

            // 先完成延迟切回，保证连按或按住连刺可在同一 tick 发起下一次突刺。
            if (stage == Stage.SWAPPED) {
                if (--restoreTicksLeft <= 0) {
                    cancel(true)
                    status = "Ready"
                } else {
                    return@handler
                }
            }

            if (stage == Stage.IDLE && (pressed || (holdToLunge && isActivationDown()))) {
                startPress(pressed)
            }

            when (stage) {
                Stage.WAITING -> prepareJab()
                Stage.CHARGING -> prepareChargedJab()
                Stage.SWAPPED -> {}
                Stage.IDLE -> {
                    if (!isBindingSet(binding)) status = "Set an Activation Key"
                }
            }
        }
    }

    fun isWorking(): Boolean {
        val currentPlayer = player
        return isEnabled &&
                stage != Stage.IDLE &&
                currentPlayer != null &&
                currentPlayer === mc.player &&
                level === mc.level &&
                (!holdToLunge || isActivationDown())
    }

    override fun getInfo(): String? {
        if (!isEnabled) return null
        return if (stage == Stage.IDLE && conflict.isNotEmpty()) "Bind conflict: $conflict" else status
    }

    override fun resetCustomState() {
        cancel(true)
        probeTicks = 0
        consecutiveProbeFails = 0
        pendingPress = false
        conflict = ""
        status = "Ready"
    }

    private fun blatant(): Boolean = mode == Mode.Blatant

    private fun shouldRestore(): Boolean = blatant() || swapBack

    private fun isBindingSet(binding: Int): Boolean =
        binding != KeybindUtils.NONE && binding != InputConstants.UNKNOWN.value

    private fun isActivationDown(): Boolean {
        val binding = activationKey
        return isBindingSet(binding) && KeybindUtils.isPressed(binding)
    }

    private fun executeReadyAction() {
        val blocked = owner()
        if (blocked != null) {
            waitFor(blocked)
            return
        }

        val currentPlayer = player ?: return
        if (stage == Stage.WAITING) {
            val choice = plan()
            if (choice == null || (choice.ticks > 0 && !choice.resets)) return
            spearSlot = choice.spear.slot
            val changedItem = choice.swap && !choice.spear.sameItem
            if (!swapToSpearIfNeeded(currentPlayer, spearSlot)) return

            if (choice.resets) {
                requiredCharge = LungeSwapPlan.waitTicks(
                    choice.spear,
                    swap = false,
                    rule = LungeSwapPlan.Rule.RESET,
                    currentTicker = 0,
                    currentAttackDelay = 0.0f,
                    tolerance = effectiveTolerance(),
                )
                chargeTicks = 0
                stage = Stage.CHARGING
                status = "Charging spear ${LungeSwapPlan.seconds(requiredCharge)}"
            } else {
                jab(currentPlayer, changedItem, chargeRule)
            }
        } else if (stage == Stage.CHARGING && currentPlayer.inventory.selectedSlot == spearSlot) {
            jab(currentPlayer, detectSwap = false, usedRule = LungeSwapPlan.Rule.RESET)
        }
    }

    private fun canAct(): Boolean {
        val currentPlayer = player ?: return false
        val currentLevel = level ?: return false
        return currentPlayer === mc.player &&
                currentLevel === mc.level &&
                mc.gameMode != null &&
                currentPlayer.isAlive &&
                !currentPlayer.isSpectator &&
                currentPlayer.connection.hasClientLoaded() &&
                mc.gui.screen() == null &&
                !mc.isPaused &&
                mc.isWindowActive &&
                mc.cameraEntity === currentPlayer
    }

    private fun cancelReleasedHold(): Boolean {
        if (!holdToLunge || isActivationDown()) return false
        cancel(true)
        status = "Ready"
        return true
    }

    private fun blockReason(): String? {
        val currentPlayer = player ?: return "the game"
        return LungeSwapPlan.blockReason(
            foodLevel = currentPlayer.foodData.foodLevel,
            instabuild = currentPlayer.abilities.instabuild,
            inWater = currentPlayer.isInWater,
            passenger = currentPlayer.isPassenger,
            fallFlying = currentPlayer.isFallFlying,
        )
    }

    private fun effectiveTolerance(): Int {
        val configured = max(0, min(5, chargeTolerance))
        return if (blatant()) max(configured, 4) else configured
    }

    private fun effectiveRestoreDelayTicks(): Int {
        val base = swapBackDelay
        if (blatant() && base <= 1) return 0
        if (base <= 0) return 0
        if (randomizeSwapBackDelay) {
            return base + ThreadLocalRandom.current().nextInt(2)
        }
        return base
    }

    private fun startPress(pressed: Boolean) {
        val blocked = blockReason()
        if (blocked != null) {
            status = blocked
        } else {
            chargeRule = LungeSwapPlan.rule(
                chargeAfterSwap = chargeAfterSwap,
                setting = swapRule,
                learnedProfile = learnedProfile[serverKey()],
            )
            if (plan() != null) {
                stage = Stage.WAITING
                return
            }
            status = "No Lunge spear in hotbar"
        }
        if (pressed) Constants.LOGGER.debug("SpearLunge: {}", status)
    }

    private fun plan(): LungeSwapPlan.Choice? {
        val currentPlayer = player ?: return null
        val currentLevel = level ?: return null
        val candidates = ArrayList<LungeSwapPlan.Spear>()
        val inventory = currentPlayer.inventory
        val held = currentPlayer.mainHandItem
        val selectionSize = Inventory.getSelectionSize()

        for (slot in 0 until selectionSize) {
            val item = inventory.getItem(slot)
            val lunge = lungeLevel(item)
            if (lunge > 0 && item.isItemEnabled(currentLevel.enabledFeatures())) {
                val durability = if (item.isDamageableItem) {
                    item.maxDamage - item.damageValue
                } else {
                    Int.MAX_VALUE
                }
                candidates.add(
                    LungeSwapPlan.Spear(
                        slot = slot,
                        attackDelay = getProjectedSpearAttackDelay(currentPlayer, item),
                        minAttackCharge = item.getOrDefault(DataComponents.MINIMUM_ATTACK_CHARGE, 0.0f),
                        lungeLevel = lunge,
                        durability = durability,
                        nextDamageWillBreak = item.nextDamageWillBreak(),
                        sameItem = ItemStack.isSameItem(item, held),
                    ),
                )
            }
        }

        return LungeSwapPlan.choose(
            candidates = candidates,
            selectedSlot = inventory.selectedSlot,
            rule = chargeRule,
            attackStrengthTicker = currentPlayer.attackStrengthTicker,
            currentAttackDelay = currentPlayer.currentItemAttackStrengthDelay,
            tolerance = effectiveTolerance(),
        )
    }

    private fun lungeLevel(item: ItemStack): Int {
        if (item.isEmpty || !item.has(DataComponents.PIERCING_WEAPON)) return 0
        return EnchantmentUtils.getEnchantmentLevel(item, Enchantments.LUNGE)
    }

    private fun prepareJab() {
        val choice = plan()
        if (choice == null) {
            cancel(false)
            status = "No Lunge spear in hotbar"
            return
        }
        if (initialWait < 0) initialWait = choice.ticks
        spearSlot = choice.spear.slot
        if (choice.ticks > 0 && !choice.resets) {
            status = "Lunge in ${LungeSwapPlan.seconds(choice.ticks)}"
            if (++waitingTicks > initialWait + BUSY_LIMIT + 2) {
                lapse("the charge never passed")
            }
        } else {
            prepareAction()
        }
    }

    private fun prepareChargedJab() {
        val currentPlayer = player
        if (
            currentPlayer == null ||
            currentPlayer.inventory.selectedSlot != spearSlot ||
            activeTargetSlot != spearSlot ||
            lungeLevel(currentPlayer.mainHandItem) <= 0
        ) {
            cancel(false)
            status = "Swap interrupted"
            return
        }
        val left = requiredCharge - ++chargeTicks
        if (left > 0) {
            status = "Charging spear ${LungeSwapPlan.seconds(left)}"
        } else {
            prepareAction()
        }
    }

    private fun prepareAction() {
        val blocked = owner()
        if (blocked == null) {
            status = "Lunging"
            executeReadyAction()
        } else {
            waitFor(blocked)
        }
    }

    private fun owner(): String? {
        if (!canAct()) return "the game"
        val currentPlayer = player ?: return "the game"
        if (currentPlayer.isUsingItem || currentPlayer.isHandsBusy || currentPlayer.isPassenger) {
            return "free hands"
        }
        if (!blatant() && mc.missTime > 0) return "the miss delay"
        if (blockReason() != null) return "the Lunge conditions"
        return if (spearSlot >= 0 && lungeLevel(currentPlayer.inventory.getItem(spearSlot)) > 0) {
            null
        } else {
            "the spear"
        }
    }

    private fun waitFor(blocked: String) {
        status = "Waiting for $blocked"
        if (lastBlocked != blocked) {
            lastBlocked = blocked
            Constants.LOGGER.debug("SpearLunge jab held by {}", blocked)
        }
        if (++busyTicks > BUSY_LIMIT) lapse(blocked)
    }

    private fun lapse(blocked: String) {
        cancel(true)
        status = "Lunge blocked by $blocked"
    }

    private fun swapToSpearIfNeeded(currentPlayer: LocalPlayer, targetSlot: Int): Boolean {
        val current = currentPlayer.inventory.selectedSlot
        if (current == targetSlot) {
            activeTargetSlot = targetSlot
            return true
        }
        if (savedSlot < 0 && shouldRestore()) {
            savedSlot = current
        }
        if (!swapSlotSync(currentPlayer, targetSlot)) return false
        activeTargetSlot = targetSlot
        return true
    }

    private fun swapSlotSync(currentPlayer: LocalPlayer, targetSlot: Int): Boolean {
        val gameMode = mc.gameMode ?: return false
        if (targetSlot < 0 || targetSlot >= Inventory.getSelectionSize()) return false
        currentPlayer.inventory.selectedSlot = targetSlot
        gameMode.ensureHasSentCarriedItem()
        return true
    }

    private fun jab(currentPlayer: LocalPlayer, detectSwap: Boolean, usedRule: LungeSwapPlan.Rule) {
        val currentLevel = level
        val gameMode = mc.gameMode
        val spear = currentPlayer.mainHandItem
        val piercing = spear.get(DataComponents.PIERCING_WEAPON)
        if (
            currentLevel != null &&
            gameMode != null &&
            piercing != null &&
            spear.isItemEnabled(currentLevel.enabledFeatures())
        ) {
            // MultiPlayerGameMode.piercingAttack 已包含 ensureHasSentCarriedItem、STAB 发包、onAttack、swing 与音效。
            gameMode.piercingAttack(spear.attackAnimation, piercing)
            probeTicks = PROBE_TICKS
            peakSpeed = 0.0
            probeCollided = false
            start = currentPlayer.position()
            probeServer = if (detectSwap) serverKey() else null
            probeRule = if (detectSwap) usedRule else null
            status = "Lunged"
        } else {
            status = "Spear not enabled here"
        }

        if (!shouldRestore() || savedSlot < 0) {
            clear()
            return
        }

        val delayTicks = effectiveRestoreDelayTicks()
        if (delayTicks <= 0) {
            // 同 tick 立即切回，避免下一 tick 主手变动再次重置 attackStrengthTicker
            cancel(true)
            status = "Ready"
        } else {
            stage = Stage.SWAPPED
            restoreTicksLeft = delayTicks
        }
    }

    private fun observeLunge(currentPlayer: LocalPlayer) {
        peakSpeed = max(peakSpeed, currentPlayer.deltaMovement.horizontalDistance())
        if (currentPlayer.horizontalCollision) probeCollided = true
        if (--probeTicks > 0) return

        val lunged = peakSpeed >= LUNGE_SPEED
        Constants.LOGGER.debug(
            "SpearLunge: {} blocks/tick peak, {} blocks moved (collided={}, {})",
            peakSpeed,
            currentPlayer.position().subtract(start).horizontalDistance(),
            probeCollided,
            if (lunged) "push observed" else "no push observed",
        )

        val server = probeServer ?: return
        val usedRule = probeRule ?: return
        if (!chargeAfterSwap || swapRule != SwapRule.Detect) return

        if (lunged) {
            consecutiveProbeFails = 0
            if (usedRule == LungeSwapPlan.Rule.FAST_KEPT) {
                learnedProfile[server] = ServerProfile.FAST_KEPT
            } else if (usedRule == LungeSwapPlan.Rule.SPEAR_KEPT) {
                learnedProfile[server] = ServerProfile.SPEAR_KEPT
            }
            return
        }

        // 撞墙导致水平速度未达标时不误判为 RESET
        if (probeCollided) return

        if (++consecutiveProbeFails < DEMOTE_FAILS_REQUIRED) return
        consecutiveProbeFails = 0

        val next = when (usedRule) {
            LungeSwapPlan.Rule.FAST_KEPT -> ServerProfile.SPEAR_KEPT
            LungeSwapPlan.Rule.SPEAR_KEPT, LungeSwapPlan.Rule.RESET -> ServerProfile.RESET
        }
        val old = learnedProfile.put(server, next)
        if (old != next) {
            Constants.LOGGER.info("SpearLunge: {} swap profile updated to {}", server, next)
        }
    }

    private fun serverKey(): String {
        val server = mc.currentServer
        return server?.ip ?: if (mc.hasSingleplayerServer()) "singleplayer" else "this server"
    }

    private fun checkBinding(binding: Int) {
        var other = ""
        if (isBindingSet(binding)) {
            if (this.keyBind == binding) {
                other = "Spear Lunge toggle"
            } else {
                for (module in ModuleManager.getModules()) {
                    if (module === this) continue
                    if (module.keyBind == binding) {
                        other = module.name
                        break
                    }
                    val settingMatch = module.settings.any { setting ->
                        setting is KeybindSetting && setting.value == binding
                    }
                    if (settingMatch) {
                        other = module.name
                        break
                    }
                }
            }
        }
        if (other.isNotEmpty() && other != conflict) {
            Constants.LOGGER.warn("SpearLunge activation key is also bound to {}", other)
        }
        conflict = other
    }

    private fun cancel(restore: Boolean) {
        val currentPlayer = player
        val canRestore = restore &&
                shouldRestore() &&
                currentPlayer != null &&
                currentPlayer === mc.player &&
                level === mc.level &&
                (activeTargetSlot < 0 || currentPlayer.inventory.selectedSlot == spearSlot)

        if (canRestore) {
            val dest = if (swapBackToSlot) swapBackSlot - 1 else savedSlot
            if (
                dest in 0 until Inventory.getSelectionSize() &&
                currentPlayer.inventory.selectedSlot != dest
            ) {
                swapSlotSync(currentPlayer, dest)
            }
        }
        clear()
    }

    private fun clear() {
        stage = Stage.IDLE
        spearSlot = -1
        savedSlot = -1
        activeTargetSlot = -1
        initialWait = -1
        waitingTicks = 0
        busyTicks = 0
        chargeTicks = 0
        requiredCharge = 0
        restoreTicksLeft = 0
        lastBlocked = ""
    }

    private fun getProjectedSpearAttackDelay(currentPlayer: LocalPlayer, candidate: ItemStack): Float {
        val held = currentPlayer.mainHandItem
        if (ItemStack.isSameItem(candidate, held)) {
            return currentPlayer.currentItemAttackStrengthDelay
        }

        val attr = currentPlayer.getAttribute(Attributes.ATTACK_SPEED)
            ?: return currentPlayer.currentItemAttackStrengthDelay

        var addBase = attr.baseValue
        val multBase = 1.0
        var multTotal = 1.0

        val modifiers = HashMap<Identifier, AttributeModifier>()
        for (mod in attr.modifiers) {
            modifiers[mod.id()] = mod
        }

        held.forEachModifier(EquipmentSlot.MAINHAND) { holder, mod ->
            if (holder == Attributes.ATTACK_SPEED) {
                modifiers.remove(mod.id())
            }
        }

        candidate.forEachModifier(EquipmentSlot.MAINHAND) { holder, mod ->
            if (holder == Attributes.ATTACK_SPEED) {
                modifiers[mod.id()] = mod
            }
        }

        for (mod in modifiers.values) {
            if (mod.operation() == AttributeModifier.Operation.ADD_VALUE) {
                addBase += mod.amount()
            }
        }
        var value = addBase
        for (mod in modifiers.values) {
            if (mod.operation() == AttributeModifier.Operation.ADD_MULTIPLIED_BASE) {
                value += addBase * mod.amount()
            }
        }
        for (mod in modifiers.values) {
            if (mod.operation() == AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL) {
                multTotal *= 1.0 + mod.amount()
            }
        }
        val attackSpeed = max(0.05, value * multBase * multTotal)
        return (1.0 / attackSpeed * 20.0).toFloat()
    }

    internal object LungeSwapPlan {
        enum class Rule {
            FAST_KEPT,
            SPEAR_KEPT,
            RESET,
        }

        data class Spear(
            val slot: Int,
            val attackDelay: Float,
            val minAttackCharge: Float,
            val lungeLevel: Int,
            val durability: Int,
            val nextDamageWillBreak: Boolean,
            val sameItem: Boolean,
        )

        data class Choice(
            val spear: Spear,
            val ticks: Int,
            val swap: Boolean,
            val resets: Boolean,
        )

        fun blockReason(
            foodLevel: Int,
            instabuild: Boolean,
            inWater: Boolean,
            passenger: Boolean,
            fallFlying: Boolean,
        ): String? {
            if (foodLevel <= 6 && !instabuild) return "Hungry (food <= 6)"
            if (inWater) return "In water"
            if (passenger) return "Riding"
            if (fallFlying) return "Elytra flying"
            return null
        }

        fun rule(
            chargeAfterSwap: Boolean,
            setting: SwapRule,
            learnedProfile: ServerProfile?,
        ): Rule {
            if (!chargeAfterSwap) return Rule.FAST_KEPT
            return when (setting) {
                SwapRule.Kept -> Rule.FAST_KEPT
                SwapRule.Reset -> Rule.RESET
                SwapRule.Detect -> when (learnedProfile) {
                    null, ServerProfile.FAST_KEPT -> Rule.FAST_KEPT
                    ServerProfile.SPEAR_KEPT -> Rule.SPEAR_KEPT
                    ServerProfile.RESET -> Rule.RESET
                }
            }
        }

        fun choose(
            candidates: List<Spear>,
            selectedSlot: Int,
            rule: Rule,
            attackStrengthTicker: Int,
            currentAttackDelay: Float,
            tolerance: Int,
        ): Choice? {
            var best: Choice? = null
            for (spear in candidates) {
                val swap = spear.slot != selectedSlot
                val resets = swap && !spear.sameItem && rule == Rule.RESET
                val ticks = waitTicks(
                    spear = spear,
                    swap = swap,
                    rule = rule,
                    currentTicker = attackStrengthTicker,
                    currentAttackDelay = currentAttackDelay,
                    tolerance = tolerance,
                )
                val candidate = Choice(spear, ticks, swap, resets)
                if (best == null || isBetter(candidate, best)) {
                    best = candidate
                }
            }
            return best
        }

        private fun isBetter(a: Choice, b: Choice): Boolean {
            // 除非没有其他长矛，否则避开下一次突刺就会损坏的长矛。
            if (a.spear.nextDamageWillBreak != b.spear.nextDamageWillBreak) {
                return !a.spear.nextDamageWillBreak
            }
            // 优先更高的 Lunge 附魔等级。
            if (a.spear.lungeLevel != b.spear.lungeLevel) {
                return a.spear.lungeLevel > b.spear.lungeLevel
            }
            // 优先更短的等待时间。
            if (a.ticks != b.ticks) {
                return a.ticks < b.ticks
            }
            // 其余相同时优先当前已在主手的长矛。
            if (a.swap != b.swap) {
                return !a.swap
            }
            return a.spear.durability > b.spear.durability
        }

        fun waitTicks(
            spear: Spear,
            swap: Boolean,
            rule: Rule,
            currentTicker: Int,
            currentAttackDelay: Float,
            tolerance: Int,
        ): Int {
            val requiredScale = max(0.0f, spear.minAttackCharge)
            if (requiredScale <= 0.0f) return 0

            val resets = swap && !spear.sameItem && rule == Rule.RESET
            val delay = if (swap && !resets && rule == Rule.FAST_KEPT && currentAttackDelay > 0.0f) {
                currentAttackDelay
            } else if (swap && !resets && currentAttackDelay > 0.0f) {
                max(currentAttackDelay, spear.attackDelay)
            } else {
                spear.attackDelay
            }
            if (delay <= 0.0f) return 0

            val effectiveTicker = if (resets) 0 else max(0, currentTicker)
            val requiredTicks = max(0, ceil(requiredScale * delay - 1.0e-5f).toInt() - max(0, tolerance))
            return max(0, requiredTicks - effectiveTicker)
        }

        fun seconds(ticks: Int): String = String.format(Locale.ROOT, "%.2fs", max(0, ticks) / 20.0)
    }

}
