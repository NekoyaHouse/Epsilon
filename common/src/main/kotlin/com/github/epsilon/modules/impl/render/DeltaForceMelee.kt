package com.github.epsilon.modules.impl.render

import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.AttackEntityEvent
import com.github.epsilon.events.impl.ClientTickEvent
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.KeyPressEvent
import com.github.epsilon.events.impl.MousePressEvent
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.kernel.render.bedrock.BedrockAnimation
import com.github.epsilon.kernel.render.bedrock.BedrockModel
import com.github.epsilon.kernel.render.bedrock.DeltaForceMeleePack
import com.github.epsilon.kernel.render.bedrock.DeltaForceMeleePack.KnifeType
import com.github.epsilon.kernel.render.bedrock.DeltaForceMeleePack.LoadedKnife
import com.github.epsilon.kernel.render.bedrock.HdWeaponTexture
import com.github.epsilon.kernel.render.bedrock.HeishangRenderer
import com.github.epsilon.kernel.render.bedrock.StoppableMeleeSound
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.SettingGroup
import com.github.epsilon.settings.group
import com.mojang.blaze3d.platform.InputConstants
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import net.minecraft.client.model.player.PlayerModel
import net.minecraft.client.player.AbstractClientPlayer
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.state.AvatarRenderState
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.state.level.FirstPersonHandsAndItemsRenderState
import net.minecraft.client.renderer.state.level.PlayerRenderState
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.resources.Identifier
import net.minecraft.tags.ItemTags
import net.minecraft.util.Mth
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.HumanoidArm
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import org.joml.Matrix3f
import org.joml.Matrix4f
import java.util.concurrent.ThreadLocalRandom
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Replaces vanilla swords/melee items with embedded DeltaForce Melee Pack (delta_wt) Bedrock 3D models
 * and high-precision Heishang (delta_heishang) skinned meshes, with TACZ-faithful multi-track animations,
 * aligned first-person skin hands, per-knife third-person hand transforms, HD LabPBR textures, and OGG sounds.
 */
object DeltaForceMelee : Module("Delta Force Melee", Category.RENDER) {

    enum class ReplaceMode {
        Swords,
        SwordsAndAxes,
        AllMelee,
        CustomItems,
    }

    /**
     * Frame-rate independent Second-Order Spring Dynamics matching TACZ's `SecondOrderDynamics`.
     */
    private class SpringDynamics(f: Float, z: Float, r: Float, x0: Float) {
        private val k1: Float
        private val k2: Float
        private val k3: Float
        private var xp: Float = 0f
        private var y: Float = 0f
        private var yd: Float = 0f

        init {
            val piF = (PI * f).toFloat()
            k1 = z / piF
            k2 = 1f / ((2f * piF) * (2f * piF))
            k3 = (r * z) / (2f * piF)
            reset(x0)
        }

        fun reset(x0: Float) {
            xp = x0
            y = x0
            yd = 0f
        }

        fun update(dt: Float, x: Float): Float {
            if (dt <= 1e-5f) return y
            val clampedDt = min(dt, 0.05f)
            val xd = (x - xp) / clampedDt
            xp = x
            // Clamp k2 for unconditional numerical stability at any FPS
            val k2Stable = max(k2, max(clampedDt * clampedDt * 0.5f + clampedDt * k1 * 0.5f, clampedDt * k1))
            y += clampedDt * yd
            yd += clampedDt * (x + k3 * xd - y - k1 * yd) / k2Stable
            return y
        }
    }

    private val sgGeneral: SettingGroup = settingGroup("General")
    private val sgVisual: SettingGroup = settingGroup("Visual")
    private val sgAudio: SettingGroup = settingGroup("Audio")

    private val knife by enumSetting("Knife", KnifeType.Mercy, onChanged = { onKnifeChanged() }).group(sgGeneral)
    private val annihilAngel by boolSetting(
        "Annihil Angel Variant",
        false,
        { knife == KnifeType.Annihil },
        { onKnifeChanged() },
    ).group(sgGeneral)
    private val replaceMode by enumSetting("Replace Mode", ReplaceMode.Swords).group(sgGeneral)
    private val customItems by itemListSetting(
        "Custom Items",
        listOf(Items.DIAMOND_SWORD, Items.NETHERITE_SWORD, Items.IRON_SWORD),
        { replaceMode == ReplaceMode.CustomItems },
    ).group(sgGeneral)
    private val inspectKey by keybindSetting("Inspect Key", InputConstants.KEY_H).group(sgGeneral)

    private val renderHands by boolSetting("Render Hands", true).group(sgVisual)
    private val smoothMovement by boolSetting("Smooth Movement", true).group(sgVisual)
    private val hdTextures by boolSetting("HD Textures", true).group(sgVisual)
    private val pbrMetallic by boolSetting("PBR Metallic", true).group(sgVisual)
    private val metallicStrength by doubleSetting(
        "Metallic Strength",
        0.85,
        0.0..1.5,
        0.05,
        { pbrMetallic },
    ).group(sgVisual)
    private val hideOffhand by boolSetting("Hide Offhand", false).group(sgVisual)
    private val thirdPerson by boolSetting("Third Person", true).group(sgVisual)
    private val otherPlayers by boolSetting("Other Players", false, { thirdPerson }).group(sgVisual)
    private val sprintAnimation by boolSetting("Sprint Animation", true).group(sgVisual)
    private val viewSway by boolSetting("View Sway", true).group(sgVisual)
    private val scale by doubleSetting("Scale", 1.0, 0.4..2.0, 0.05).group(sgVisual)
    private val offsetX by doubleSetting("Offset X", 0.0, -1.0..1.0, 0.05).group(sgVisual)
    private val offsetY by doubleSetting("Offset Y", 0.0, -1.0..1.0, 0.05).group(sgVisual)
    private val offsetZ by doubleSetting("Offset Z", 0.0, -1.0..1.0, 0.05).group(sgVisual)
    private val thirdPersonScale by doubleSetting(
        "Third Person Scale",
        1.0,
        0.4..2.0,
        0.05,
        { thirdPerson },
    ).group(sgVisual)

    private val playSounds by boolSetting("Sounds", true).group(sgAudio)
    private val soundVolume by doubleSetting(
        "Sound Volume",
        0.75,
        0.0..2.0,
        0.05,
        { playSounds },
    ).group(sgAudio)

    private val animator = BedrockAnimation.Animator()
    private val heishangRenderer = HeishangRenderer()
    private val jumpingDynamics = SpringDynamics(2.2f, 0.82f, 0.65f, 0f)
    private val swayPitchDynamics = SpringDynamics(3.5f, 0.92f, 0.25f, 0f)
    private val swayYawDynamics = SpringDynamics(3.5f, 0.92f, 0.25f, 0f)

    private var activeKnifeType: KnifeType? = null
    private var activeAngelVariant: Boolean = false
    private var lastSelectedSlot: Int = -1
    private var wasHoldingReplaced: Boolean = false
    private var wasSwinging: Boolean = false
    private var comboIndex: Int = 0
    private var lastSwingNanos: Long = 0L
    private var currentMainIsAttack: Boolean = false
    private val activeBedrockSounds = ArrayList<StoppableMeleeSound>()

    private var smoothWalkDist: Float = 0f
    private var lastPosX: Double = Double.NaN
    private var lastPosZ: Double = Double.NaN
    private var lastOnGround: Boolean = true
    private var jumpingSwayTarget: Float = 0f
    private var lastHeishangDt: Float = 0.016f

    init {
        onEnable {
            resetRuntimeState()
        }

        onDisable {
            resetRuntimeState()
        }

        handler<GameLeftEvent> {
            resetRuntimeState()
        }

        safeEventHandler<ClientTickEvent.Pre> {
            val main = player.mainHandItem
            val holding = shouldReplace(main)
            val slot = player.inventory.selectedSlot

            if (!holding) {
                if (wasHoldingReplaced) {
                    stopBedrockSounds(false)
                    heishangRenderer.stopAllSounds()
                }
                wasHoldingReplaced = false
                wasSwinging = false
                lastSelectedSlot = slot
                lastPosX = Double.NaN
                lastPosZ = Double.NaN
                return@safeEventHandler
            }

            if (isHeishang()) {
                if (!wasHoldingReplaced || slot != lastSelectedSlot) {
                    wasHoldingReplaced = true
                    lastSelectedSlot = slot
                    heishangRenderer.triggerDraw()
                }
                val currentSwing = player.currentSwing
                val swinging = currentSwing != null && currentSwing.hand() == InteractionHand.MAIN_HAND
                if (swinging && !wasSwinging) {
                    triggerHeishangSwing(false)
                }
                wasSwinging = swinging
                return@safeEventHandler
            }

            val loaded = ensureLoaded() ?: return@safeEventHandler

            if (!wasHoldingReplaced || slot != lastSelectedSlot) {
                wasHoldingReplaced = true
                lastSelectedSlot = slot
                comboIndex = 0
                playDraw(loaded)
            }

            // Detect main-hand swing rising edge (covers manual left-click, KillAura, and block hits)
            val currentSwing = player.currentSwing
            val swinging = currentSwing != null && currentSwing.hand() == InteractionHand.MAIN_HAND
            if (swinging && !wasSwinging) {
                triggerSwing(loaded, false)
            }
            wasSwinging = swinging
        }

        safeEventHandler<AttackEntityEvent> {
            if (!shouldReplace(player.mainHandItem)) return@safeEventHandler
            if (isHeishang()) {
                triggerHeishangSwing(false)
                return@safeEventHandler
            }
            val loaded = ensureLoaded()
            if (loaded != null) {
                triggerSwing(loaded, false)
            }
        }

        handler<KeyPressEvent> { event ->
            if (mc.level == null || mc.gui.screen() != null) return@handler
            if (inspectKey == KeybindUtils.NONE) return@handler
            if (event.action == InputConstants.PRESS && event.getKey() == inspectKey) {
                triggerInspect()
            }
        }

        handler<MousePressEvent> { event ->
            if (mc.level == null || mc.gui.screen() != null) return@handler
            if (inspectKey == KeybindUtils.NONE) return@handler
            if (event.action == InputConstants.PRESS && KeybindUtils.encodeMouseButton(event.button) == inspectKey) {
                triggerInspect()
            }
        }
    }

    private fun isHeishang(): Boolean = knife == KnifeType.Heishang

    private fun resetRuntimeState() {
        stopBedrockSounds(false)
        animator.reset()
        heishangRenderer.reset()
        jumpingDynamics.reset(0f)
        swayPitchDynamics.reset(0f)
        swayYawDynamics.reset(0f)
        activeKnifeType = null
        activeAngelVariant = false
        lastSelectedSlot = -1
        wasHoldingReplaced = false
        wasSwinging = false
        comboIndex = 0
        lastSwingNanos = 0L
        currentMainIsAttack = false
        smoothWalkDist = 0f
        lastPosX = Double.NaN
        lastPosZ = Double.NaN
        lastOnGround = true
        jumpingSwayTarget = 0f
        lastHeishangDt = 0.016f
    }

    private fun onKnifeChanged() {
        if (!isEnabled) return
        activeKnifeType = null
        stopBedrockSounds(false)
        heishangRenderer.stopAllSounds()
        val player = mc.player ?: return
        if (shouldReplace(player.mainHandItem)) {
            if (isHeishang()) {
                heishangRenderer.triggerDraw()
            } else {
                val loaded = ensureLoaded()
                if (loaded != null) {
                    playDraw(loaded)
                }
            }
        }
    }

    fun shouldReplace(stack: ItemStack?): Boolean {
        if (stack == null || stack.isEmpty) return false
        return when (replaceMode) {
            ReplaceMode.Swords -> stack.`is`(ItemTags.SWORDS)
            ReplaceMode.SwordsAndAxes -> stack.`is`(ItemTags.SWORDS) || stack.`is`(ItemTags.AXES)
            ReplaceMode.AllMelee -> stack.`is`(ItemTags.SWORDS) || stack.`is`(ItemTags.AXES) ||
                    stack.`is`(Items.MACE) || stack.`is`(Items.TRIDENT)
            ReplaceMode.CustomItems -> customItems.contains(stack.item)
        }
    }

    /**
     * Returns true when vanilla MC's exaggerated `GameRenderer.bobView` on first-person hands
     * should be suppressed in favor of TACZ's walkDist-synchronized weapon movement & spring physics.
     */
    fun shouldCancelHandBobbing(): Boolean {
        if (!isEnabled || !smoothMovement) return false
        val player = mc.player ?: return false
        return shouldReplace(player.mainHandItem)
    }

    fun shouldHideOffhand(mainHandItem: ItemStack?): Boolean =
        isEnabled && hideOffhand && shouldReplace(mainHandItem)

    fun shouldReplaceThirdPerson(player: AbstractClientPlayer?, stack: ItemStack?): Boolean {
        if (!isEnabled || !thirdPerson || player == null) return false
        if (!otherPlayers && player !== mc.player) return false
        return shouldReplace(stack)
    }

    private fun triggerHeishangSwing(heavy: Boolean) {
        val now = System.nanoTime()
        if (now - lastSwingNanos < 80_000_000L) return
        lastSwingNanos = now
        heishangRenderer.triggerAttack(heavy)
    }

    private fun triggerInspect() {
        if (!isEnabled) return
        val player = mc.player ?: return
        if (!shouldReplace(player.mainHandItem)) return
        if (isHeishang()) {
            heishangRenderer.triggerInspect()
            return
        }
        val loaded = ensureLoaded() ?: return

        val anim = pickAnim(loaded.animations(), "inspect", loaded.type().hasInspect1)
        if (anim != null) {
            stopBedrockSounds(false)
            currentMainIsAttack = false
            animator.playMain(anim, 0.14f)
        }
    }

    private fun playDraw(loaded: LoadedKnife) {
        stopBedrockSounds(false)
        currentMainIsAttack = false
        val base = pickSingle(loaded.animations(), "static_idle")
        if (base != null) animator.playBase(base)
        val draw = pickAnim(loaded.animations(), "draw", loaded.type().hasDraw1)
        if (draw != null) animator.playMain(draw, 0f)
    }

    private fun triggerSwing(loaded: LoadedKnife, heavy: Boolean) {
        val now = System.nanoTime()
        if (now - lastSwingNanos < 80_000_000L) return
        lastSwingNanos = now

        val anims = loaded.animations()
        val baseKey = if (heavy) {
            "melee_3"
        } else {
            val idx = comboIndex
            comboIndex = (comboIndex + 1) % 3
            "melee_${idx + 1}"
        }

        val chosen = pickVariant(anims, baseKey) ?: pickSingle(anims, "melee_1")
        if (chosen != null) {
            // Interrupt ongoing long inspect/draw sounds immediately while allowing rapid combo swings to blend cleanly
            stopBedrockSounds(true)
            currentMainIsAttack = true
            animator.playMain(chosen, 0.08f)
        }
    }

    private fun ensureLoaded(): LoadedKnife? {
        val target = knife
        val angel = target == KnifeType.Annihil && annihilAngel
        val loaded = DeltaForceMeleePack.get(target) ?: return null

        if (activeKnifeType != target || activeAngelVariant != angel) {
            activeKnifeType = target
            activeAngelVariant = angel
            animator.reset()
            val base = pickSingle(loaded.animations(), "static_idle")
            if (base != null) animator.playBase(base)
        }
        return loaded
    }

    private fun suffix(): String =
        if (knife == KnifeType.Annihil && annihilAngel) "_angel" else ""

    private fun pickSingle(anims: Map<String, BedrockAnimation>, key: String): BedrockAnimation? {
        val suf = suffix()
        if (suf.isNotEmpty()) {
            val variant = anims[key + suf]
            if (variant != null) return variant
        }
        return anims[key]
    }

    private fun pickAnim(anims: Map<String, BedrockAnimation>, key: String, hasAlt1: Boolean): BedrockAnimation? {
        if (hasAlt1 && ThreadLocalRandom.current().nextBoolean()) {
            val alt = pickSingle(anims, "${key}_1")
            if (alt != null) return alt
        }
        return pickSingle(anims, key)
    }

    private fun pickVariant(anims: Map<String, BedrockAnimation>, key: String): BedrockAnimation? {
        val alt = pickSingle(anims, "${key}_1")
        if (alt != null && ThreadLocalRandom.current().nextBoolean()) {
            return alt
        }
        return pickSingle(anims, key)
    }

    private fun stopBedrockSounds(onlyNonAttack: Boolean) {
        if (activeBedrockSounds.isEmpty()) return
        val it = activeBedrockSounds.iterator()
        while (it.hasNext()) {
            val si = it.next()
            if (onlyNonAttack && si.isAttackSound) continue
            si.cancel()
            try {
                mc.soundManager.stop(si)
            } catch (_: Throwable) {
            }
            it.remove()
        }
    }

    private fun playSoundEffect(effect: String?) {
        if (!playSounds || effect.isNullOrBlank()) return
        val vol = soundVolume.toFloat()
        if (vol <= 0.001f) return
        try {
            val id = Identifier.tryParse(effect) ?: return
            activeBedrockSounds.removeIf { si -> si.isStopped || !mc.soundManager.isActive(si) }
            val inst = StoppableMeleeSound(id, vol, currentMainIsAttack)
            activeBedrockSounds.add(inst)
            mc.soundManager.play(inst)
        } catch (_: Throwable) {
        }
    }

    private fun updateJumpingSway(dt: Float, tickProgress: Float): Float {
        val player = mc.player ?: return 0f
        val curY = Mth.lerp(tickProgress.toDouble(), player.yOld, player.y)
        val vy = ((curY - player.yOld) / max(0.05f, tickProgress)).toFloat()
        val onGround = player.onGround()

        if (onGround) {
            if (!lastOnGround) {
                jumpingSwayTarget = Mth.clamp(-vy / 0.14f, 0.25f, 1.0f)
                lastOnGround = true
            } else {
                jumpingSwayTarget = max(0f, jumpingSwayTarget - dt / 0.16f)
            }
        } else {
            if (lastOnGround) {
                jumpingSwayTarget = Mth.clamp(vy / 0.42f, -0.5f, 1.0f) * -0.65f
                lastOnGround = false
            } else {
                jumpingSwayTarget *= max(0f, 1f - dt * 5f)
            }
        }
        return jumpingDynamics.update(dt, jumpingSwayTarget)
    }

    private fun updateSmoothWalkDist(tickProgress: Float): Float {
        val player = mc.player ?: return smoothWalkDist
        val x = Mth.lerp(tickProgress.toDouble(), player.xo, player.x)
        val z = Mth.lerp(tickProgress.toDouble(), player.zo, player.z)
        if (!lastPosX.isNaN()) {
            val dx = x - lastPosX
            val dz = z - lastPosZ
            val step = sqrt(dx * dx + dz * dz)
            if (step < 2.0) {
                smoothWalkDist += (step * 0.6).toFloat()
            }
        }
        lastPosX = x
        lastPosZ = z
        return smoothWalkDist
    }

    /**
     * First-person rendering entrypoint hooked from `MixinItemInHandRenderer.submitArmWithItem`.
     * Matches TACZ `AnimateGeoItemRenderer.renderFirstPerson` coordinate, movement, and arm alignment.
     */
    fun renderFirstPerson(
        playerState: PlayerRenderState?,
        handState: FirstPersonHandsAndItemsRenderState,
        tickProgress: Float,
        poseStack: PoseStack,
        queue: SubmitNodeCollector,
        light: Int,
    ) {
        val player = mc.player ?: return

        val walkDist = updateSmoothWalkDist(tickProgress)
        val moveVec = player.input.moveVector
        val forward = moveVec.y > 0.05f
        val backward = moveVec.y < -0.05f
        val strafe = abs(moveVec.x) > 0.05f
        val horizSpeedSq = player.deltaMovement.horizontalDistanceSqr()
        val moving = (forward || backward || strafe) && horizSpeedSq > 1e-4
        val onGround = player.onGround() && !player.isInWater
        val sprinting = player.isSprinting && !player.isInWater

        if (isHeishang()) {
            poseStack.pushPose()
            val deltaPitch = handState.viewXRot - handState.xBob
            val deltaYaw = handState.viewYRot - handState.yBob
            poseStack.rotateDegrees(Axis.YP, -0.1f * deltaYaw)
            poseStack.rotateDegrees(Axis.XP, -0.1f * deltaPitch)

            val approxDt = lastHeishangDt
            if (viewSway) {
                val rawX = (tanh(deltaPitch / 25.0) * 25.0).toFloat()
                val rawY = (tanh(deltaYaw / 25.0) * 25.0).toFloat()
                val swayX = swayPitchDynamics.update(approxDt, rawX)
                val swayY = swayYawDynamics.update(approxDt, rawY)
                poseStack.translate(-swayY * 0.1f / 16f / 3f, swayX * 0.1f / 16f / 3f, 0f)
                poseStack.rotateDegrees(Axis.XP, -swayX * 0.05f)
                poseStack.rotateDegrees(Axis.YP, -swayY * 0.05f)
            }
            if (smoothMovement) {
                val jumpSway = updateJumpingSway(approxDt, tickProgress)
                if (abs(jumpSway) > 1e-4f) {
                    poseStack.translate(0f, -jumpSway * 0.045f, 0f)
                    poseStack.rotateDegrees(Axis.XP, -jumpSway * 2.0f)
                }
            }
            val ox = offsetX.toFloat()
            val oy = offsetY.toFloat()
            val oz = offsetZ.toFloat()
            if (ox != 0f || oy != 0f || oz != 0f) poseStack.translate(ox, oy, oz)
            val sc = scale.toFloat()
            if (sc != 1f) poseStack.scale(sc, sc, sc)

            val avatarState = playerState?.avatarRenderState
            lastHeishangDt = heishangRenderer.renderFirstPerson(
                avatarState,
                poseStack,
                queue,
                light,
                renderHands,
                hdTextures,
                pbrMetallic,
                smoothMovement,
                sprintAnimation,
                moving,
                sprinting,
                onGround,
                forward,
                backward,
                strafe,
                walkDist,
                playSounds,
                soundVolume.toFloat(),
            )
            poseStack.popPose()
            return
        }

        val loaded = ensureLoaded() ?: return
        val model = loaded.model()

        animator.updateMovement(
            smoothMovement,
            sprintAnimation,
            moving,
            sprinting,
            onGround,
            forward,
            backward,
            strafe,
            walkDist,
            loaded.animations(),
        )

        if (!playSounds || soundVolume <= 0.001) {
            stopBedrockSounds(false)
        }

        val dt = animator.stepAndApply(model, ::playSoundEffect)

        poseStack.pushPose()

        // Undo vanilla hand sway rotation applied in FirstPersonHandsAndItemsRenderer.submitHandsWithItems
        val deltaPitch = handState.viewXRot - handState.xBob
        val deltaYaw = handState.viewYRot - handState.yBob
        poseStack.rotateDegrees(Axis.YP, -0.1f * deltaYaw)
        poseStack.rotateDegrees(Axis.XP, -0.1f * deltaPitch)

        // Smooth TACZ-style inertia sway + SecondOrderDynamics jumping/landing weight on root bone
        val root = model.rootNode
        if (root != null) {
            if (viewSway) {
                val rawX = (tanh(deltaPitch / 25.0) * 25.0).toFloat()
                val rawY = (tanh(deltaYaw / 25.0) * 25.0).toFloat()
                val swayX = swayPitchDynamics.update(dt, rawX)
                val swayY = swayYawDynamics.update(dt, rawY)
                root.offsetX += swayY * 0.1f / 16f / 3f
                root.offsetY += -swayX * 0.1f / 16f / 3f
                root.additionalQuaternion.mul(Axis.XP.rotationDegrees(swayX * 0.05f))
                root.additionalQuaternion.mul(Axis.YP.rotationDegrees(swayY * 0.05f))
            }
            if (smoothMovement) {
                val jumpSway = updateJumpingSway(dt, tickProgress)
                if (abs(jumpSway) > 1e-4f) {
                    root.offsetY += jumpSway * 0.055f
                    root.additionalQuaternion.mul(Axis.XP.rotationDegrees(jumpSway * 2.2f))
                }
            }
        }

        // User-configurable first-person viewmodel offset & scale
        val ox = offsetX.toFloat()
        val oy = offsetY.toFloat()
        val oz = offsetZ.toFloat()
        if (ox != 0f || oy != 0f || oz != 0f) {
            poseStack.translate(ox, oy, oz)
        }
        val sc = scale.toFloat()
        if (sc != 1f) {
            poseStack.scale(sc, sc, sc)
        }

        // Exact TACZ camera-space -> Bedrock-model-space transform
        poseStack.translate(0f, 1.5f, 0f)
        poseStack.rotateDegrees(Axis.ZP, 180f)

        // Align idle_view bone to camera origin
        BedrockModel.applyPositioningNode(model.idleViewPath, poseStack, 1f, 1f, 1f)

        val avatarState = playerState?.avatarRenderState
        val handCb: BedrockModel.HandRenderCallback? =
            if (renderHands && avatarState != null && !avatarState.isInvisible) {
                BedrockModel.HandRenderCallback { isLeft, poseMat, normalMat ->
                    submitPlayerArm(avatarState, isLeft, poseMat, normalMat, queue, light)
                }
            } else {
                null
            }

        submitWithQuality(model, loaded, poseStack, queue, light, true, handCb)
        model.resetAnimationTransforms()
        poseStack.popPose()
    }

    private fun submitWithQuality(
        model: BedrockModel,
        loaded: LoadedKnife,
        poseStack: PoseStack,
        queue: SubmitNodeCollector,
        light: Int,
        firstPerson: Boolean,
        handCb: BedrockModel.HandRenderCallback?,
    ) {
        val useHd = hdTextures
        val usePbr = pbrMetallic
        val texSet = if (useHd || usePbr) HdWeaponTexture.getOrBuild(loaded.type()) else null

        val diffTex = if (useHd && texSet != null) texSet.diffuseHd() else loaded.texture()
        val specTex = if (usePbr && texSet != null) texSet.specularHd() else null
        val emisTex = if (usePbr && texSet != null) texSet.emissiveHd() else null
        val specStrength = if (usePbr) metallicStrength.toFloat() else 0f

        model.submit(poseStack, queue, diffTex, specTex, emisTex, specStrength, usePbr, light, firstPerson, handCb)
    }

    /**
     * Submits the player's first-person skin arm cleanly aligned to TACZ's `lefthand_pos`/`righthand_pos`
     * anchor with `zRot = 0` (removing MC 26.3 `AvatarRenderer.renderHand`'s forced `±0.1 rad` outward tilt
     * that otherwise detaches the wrist from the knife grip).
     */
    private fun submitPlayerArm(
        avatarState: AvatarRenderState,
        isLeft: Boolean,
        poseMat: Matrix4f,
        normalMat: Matrix3f,
        queue: SubmitNodeCollector,
        light: Int,
    ) {
        val renderer = mc.entityRenderDispatcher.getRenderer(avatarState)
        val skinTex = avatarState.skin.body().texturePath()
        val armStack = PoseStack()
        armStack.last().pose().set(poseMat)
        armStack.last().normal().set(normalMat)

        val playerModel: PlayerModel = renderer.model
        val armPart = if (isLeft) playerModel.leftArm else playerModel.rightArm
        val sleevePart = if (isLeft) playerModel.leftSleeve else playerModel.rightSleeve
        armPart.resetPose()
        armPart.visible = true
        armPart.xRot = 0f
        armPart.yRot = 0f
        armPart.zRot = 0f
        sleevePart.resetPose()
        sleevePart.visible = if (isLeft) avatarState.showLeftSleeve else avatarState.showRightSleeve
        queue.submitModelPart(
            armPart,
            armStack,
            RenderTypes.entityTranslucent(skinTex),
            light,
            OverlayTexture.NO_OVERLAY,
            null,
        )
    }

    /**
     * Third-person rendering entrypoint hooked from `MixinItemInHandLayer`.
     * Uses each knife's exact `display/melee/<id>.json` `thirdperson_righthand`/`thirdperson_lefthand`
     * `DisplayTransform` followed by the standard BEWLR Bedrock root transform so the grip sits cleanly in the fist.
     */
    fun renderThirdPerson(
        arm: HumanoidArm,
        poseStack: PoseStack,
        queue: SubmitNodeCollector,
        light: Int,
    ) {
        if (isHeishang()) {
            heishangRenderer.renderThirdPerson(
                arm,
                poseStack,
                queue,
                light,
                thirdPersonScale.toFloat(),
                hdTextures,
                pbrMetallic,
            )
            return
        }

        val loaded = DeltaForceMeleePack.get(knife) ?: return
        val model = loaded.model()
        // Third-person renders clean bind pose (never first-person static_idle camera pose)
        model.resetAnimationTransforms()

        val isLeft = arm == HumanoidArm.LEFT
        val tf = if (isLeft) loaded.thirdPersonLeft() else loaded.thirdPersonRight()
        val sc = thirdPersonScale.toFloat()

        poseStack.pushPose()
        // 1. Exact MC ItemTransform.apply (translation/16, rotationXYZ, scale, translate(-0.5,-0.5,-0.5))
        tf.apply(isLeft, poseStack, sc)
        // 2. Standard LR Tactical / SimpleBedrockModel BEWLR root transform
        poseStack.translate(0.5f, 1.5f, 0.5f)
        poseStack.rotateDegrees(Axis.ZP, 180f)

        submitWithQuality(model, loaded, poseStack, queue, light, false, null)
        poseStack.popPose()
    }

}
