package com.github.epsilon.modules.impl.render.deltaforce

import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.AttackEntityEvent
import com.github.epsilon.events.impl.ClientTickEvent
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.KeyPressEvent
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.render.Shaders
import com.github.epsilon.settings.SettingGroup
import com.github.epsilon.settings.group
import com.github.epsilon.settings.impl.DoubleSetting
import com.mojang.blaze3d.platform.InputConstants
import com.mojang.blaze3d.vertex.PoseStack
import net.minecraft.client.player.AbstractClientPlayer
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.state.level.PlayerRenderState
import net.minecraft.tags.ItemTags
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.HumanoidArm
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import java.util.concurrent.ThreadLocalRandom

object DeltaForceMelee : Module("Delta Force Melee", Category.RENDER) {

    enum class ReplaceMode {
        Swords,
        SwordsAndAxes,
        AllMelee,
        CustomItems,
    }

    private val visualGroup: SettingGroup = settingGroup("Visual")
    private val audioGroup: SettingGroup = settingGroup("Audio")

    private val knifeSetting = enumSetting(
        "Knife",
        KnifeType.Mercy,
        onChanged = { onSelectionChanged() },
    )
    private val knife by knifeSetting
    private val annihilAngel by boolSetting(
        "Annihil Angel Variant",
        false,
        { knife.hasAngelVariant },
        { onSelectionChanged() },
    )
    private val sheathed by boolSetting(
        "Heishang Sheathed",
        true,
        { knife.supportsSheathed },
    )
    private val replaceMode by enumSetting("Replace Mode", ReplaceMode.Swords)
    private val customItems by itemListSetting(
        "Custom Items",
        listOf(Items.DIAMOND_SWORD, Items.NETHERITE_SWORD, Items.IRON_SWORD),
        { replaceMode == ReplaceMode.CustomItems },
    )
    private val inspectKey by keybindSetting("Inspect Key", InputConstants.KEY_H)
    private val specialProbability by doubleSetting(
        "Special Animation Probability",
        0.5,
        0.0..1.0,
        0.01,
    )

    private val renderHands by boolSetting("Render Hands", true).group(visualGroup)
    private val smoothMovement by boolSetting("Smooth Movement", true).group(visualGroup)
    private val hideOffhand by boolSetting("Hide Offhand", false).group(visualGroup)
    private val thirdPerson by boolSetting("Third Person", true).group(visualGroup)
    private val otherPlayers by boolSetting(
        "Other Players",
        false,
        { thirdPerson },
    ).group(visualGroup)
    private val sprintAnimation by boolSetting("Sprint Animation", true).group(visualGroup)
    private val materialEffects by boolSetting("Material Effects", true).group(visualGroup)
    private val scale by doubleSetting("Scale", 1.15, 0.25..2.0, 0.01).group(visualGroup)
    private val handScale by doubleSetting("Hand Scale", 0.85, 0.65..1.1, 0.01).group(visualGroup)
    private val offsetX by offsetSetting("Offset X")
    private val offsetY by offsetSetting("Offset Y")
    private val offsetZ by offsetSetting("Offset Z")
    private val thirdPersonScale by doubleSetting(
        "Third Person Scale",
        1.0,
        0.1..3.0,
        0.01,
    ).group(visualGroup)

    private val playSounds by boolSetting("Play Sounds", true).group(audioGroup)
    private val soundVolume by doubleSetting(
        "Sound Volume",
        0.7,
        0.0..2.0,
        0.01,
        { playSounds },
    ).group(audioGroup)

    private val resources = KnifeResourceManager(
        moduleTitle = { translatedName },
        isModuleEnabled = { isEnabled },
        disableModule = { isEnabled = false },
        currentKnife = { knife },
        currentAngelVariant = { annihilAngel },
        onRendererInstalled = { holding = false },
    )

    private var holding = false
    private var swinging = false
    private var selectedSlot = -1
    private var lastAttackNanos = 0L

    init {
        onEnable {
            resetInteractionState()
            resources.inspectCached()
        }

        onDisable {
            resources.clearPrompt()
            resetAllState()
        }

        safeEventHandler<ClientTickEvent.Pre> {
            resources.pump()
            resources.openPromptIfNeeded()
            updateTick()
        }

        safeEventHandler<AttackEntityEvent> {
            if (matches(player.mainHandItem) && resources.pump()) {
                triggerAttack()
            }
        }

        handler<GameLeftEvent> {
            resources.renderer?.stopSounds()
            holding = false
            swinging = false
        }

        handler<KeyPressEvent> { event ->
            if (event.action == InputConstants.PRESS &&
                event.getKey() == inspectKey &&
                mc.gui.screen() == null
            ) {
                triggerInspect()
            }
        }
    }

    fun startResourceDownload() {
        resetInteractionState()
        resources.startDownload()
    }

    fun cancelResourceDownload() {
        resources.cancelDownload()
        resetInteractionState()
    }

    fun declineResourcePrompt() {
        resources.declinePrompt()
        resetInteractionState()
    }

    fun resourceState(): KnifeResourceState = resources.state

    fun resourceError(): String = resources.error

    fun resourceName(): String = knifeSetting.translatedValue

    fun resourceProgress(): Float = resources.progress()

    fun shouldReplace(stack: ItemStack?): Boolean =
        isEnabled && matches(stack) && resources.pump()

    fun shouldHideOffhand(mainHand: ItemStack?): Boolean =
        hideOffhand && shouldReplace(mainHand)

    fun shouldCancelHandBobbing(): Boolean {
        val player = mc.player ?: return false
        return smoothMovement && shouldReplace(player.mainHandItem)
    }

    fun shouldReplaceThirdPerson(player: AbstractClientPlayer?, stack: ItemStack?): Boolean =
        thirdPerson &&
                player != null &&
                (otherPlayers || player === mc.player) &&
                shouldReplace(stack)

    fun renderFirstPerson(
        playerState: PlayerRenderState,
        matrices: PoseStack,
        queue: SubmitNodeCollector,
        light: Int,
    ) {
        val activeRenderer = resources.renderer ?: return
        val config = FirstPersonRenderConfig(
            renderHands = renderHands,
            smoothMovement = smoothMovement,
            sprintAnimation = sprintAnimation,
            sheathed = sheathed,
            playSounds = playSounds,
            soundVolume = soundVolume.toFloat(),
            materialEffects = materialEffects,
            weaponScale = scale.toFloat(),
            handScale = handScale.toFloat(),
            outlineColor = firstPersonOutlineColor(),
        )
        matrices.pushPose()
        matrices.translate(offsetX.toFloat(), offsetY.toFloat(), offsetZ.toFloat())
        activeRenderer.renderFirstPerson(playerState.avatarRenderState, matrices, queue, light, config)
        matrices.popPose()
    }

    fun renderThirdPerson(
        arm: HumanoidArm,
        matrices: PoseStack,
        queue: SubmitNodeCollector,
        light: Int,
        outlineColor: Int,
    ) {
        val activeRenderer = resources.renderer ?: return
        val config = ThirdPersonRenderConfig(
            scale = thirdPersonScale.toFloat(),
            materialEffects = materialEffects,
            outlineColor = outlineColor,
        )
        activeRenderer.renderThirdPerson(arm, matrices, queue, light, config)
    }

    override fun getInfo(): String = when (resources.state) {
        KnifeResourceState.Ready -> knifeSetting.translatedValue
        KnifeResourceState.Checking,
        KnifeResourceState.Preparing,
            -> EpsilonTranslations.Resources.JOB_PREPARING.getTranslatedName()

        KnifeResourceState.Failed -> EpsilonTranslations.Resources.DOWNLOAD_FAILED_TITLE.getTranslatedName()
        KnifeResourceState.Downloading -> String.format(
            EpsilonTranslations.DeltaForceMelee.DOWNLOADING.getTranslatedName(),
            (resourceProgress() * 100f).toInt(),
        )

        KnifeResourceState.Missing -> EpsilonTranslations.Resources.STATUS_MISSING.getTranslatedName()
    }

    override fun resetCustomState() {
        resetAllState()
    }

    private fun offsetSetting(name: String): DoubleSetting =
        doubleSetting(name, 0.0, -1.0..1.0, 0.01).group(visualGroup)

    private fun onSelectionChanged() {
        if (isEnabled) {
            resetInteractionState()
            resources.inspectCached()
        }
    }

    private fun resetAllState() {
        resources.reset()
        resetInteractionState()
    }

    private fun resetInteractionState() {
        holding = false
        swinging = false
        selectedSlot = -1
        lastAttackNanos = 0L
    }

    private fun matches(stack: ItemStack?): Boolean {
        if (stack == null || stack.isEmpty) return false
        return when (replaceMode) {
            ReplaceMode.Swords -> stack.`is`(ItemTags.SWORDS)
            ReplaceMode.SwordsAndAxes -> stack.`is`(ItemTags.SWORDS) || stack.`is`(ItemTags.AXES)
            ReplaceMode.AllMelee ->
                stack.`is`(ItemTags.SWORDS) ||
                        stack.`is`(ItemTags.AXES) ||
                        stack.`is`(Items.MACE) ||
                        stack.`is`(Items.TRIDENT)

            ReplaceMode.CustomItems -> stack.item in customItems
        }
    }

    private fun NonNullContext.updateTick() {
        val nowHolding = matches(player.mainHandItem)
        val currentSlot = player.inventory.selectedSlot
        if (!nowHolding) {
            if (holding) resources.renderer?.stopSounds()
            holding = false
            swinging = false
            selectedSlot = currentSlot
            return
        }

        if (!resources.pump()) return
        val activeRenderer = resources.renderer ?: return
        if (!holding || selectedSlot != currentSlot) {
            activeRenderer.equip(sheathed, rollSpecialAnimation())
        }
        holding = true
        selectedSlot = currentSlot

        val nowSwinging = player.currentSwing?.hand() == InteractionHand.MAIN_HAND
        if (nowSwinging && !swinging) {
            triggerAttack()
        }
        swinging = nowSwinging
    }

    private fun rollSpecialAnimation(): Boolean =
        ThreadLocalRandom.current().nextDouble() < specialProbability

    private fun firstPersonOutlineColor(): Int {
        val shaders = Shaders
        return if (shaders.isEnabled && shaders.hands) {
            shaders.getOutlineColor(shaders.handsShader)
        } else {
            0
        }
    }

    private fun triggerAttack() {
        val activeRenderer = resources.renderer ?: return
        val now = System.nanoTime()
        if (now - lastAttackNanos < 80_000_000L) return
        lastAttackNanos = now
        activeRenderer.attack(sheathed)
    }

    private fun triggerInspect() {
        val player = mc.player ?: return
        if (isEnabled && matches(player.mainHandItem) && resources.pump()) {
            resources.renderer?.inspect(sheathed, rollSpecialAnimation())
        }
    }
}
