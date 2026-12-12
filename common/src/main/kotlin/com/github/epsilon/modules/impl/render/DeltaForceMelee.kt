package com.github.epsilon.modules.impl.render

import com.github.epsilon.assets.i18n.TranslateComponent
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.impl.AttackEntityEvent
import com.github.epsilon.events.impl.ClientTickEvent
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.KeyPressEvent
import com.github.epsilon.managers.ConfigManager
import com.github.epsilon.managers.NotificationManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.render.deltaforce.KnifeAssetStore
import com.github.epsilon.modules.impl.render.deltaforce.KnifeData
import com.github.epsilon.modules.impl.render.deltaforce.KnifeRenderer
import com.github.epsilon.modules.impl.render.deltaforce.KnifeType
import com.github.epsilon.settings.SettingGroup
import com.github.epsilon.settings.group
import com.mojang.blaze3d.platform.InputConstants
import com.mojang.blaze3d.vertex.PoseStack
import net.minecraft.client.player.AbstractClientPlayer
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.state.level.FirstPersonHandsAndItemsRenderState
import net.minecraft.client.renderer.state.level.PlayerRenderState
import net.minecraft.tags.ItemTags
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.HumanoidArm
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import java.net.URI
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ThreadLocalRandom

/**
 * Local cosmetic renderer backed by signed, on-demand Delta Force knife assets.
 *
 * Remote packages contain only bounded model, texture and audio data. Animation playback,
 * skinning, hand posing and resource-integrity checks run in the compiled client.
 */
object DeltaForceMelee : Module("Delta Force Melee", Category.RENDER) {

    enum class ReplaceMode {
        Swords,
        SwordsAndAxes,
        AllMelee,
        CustomItems,
    }

    private val prepareExecutor: ExecutorService = Executors.newSingleThreadExecutor { task ->
        Thread(task, "Epsilon-Knife-Prepare").apply { isDaemon = true }
    }

    private val visualGroup: SettingGroup = settingGroup("Visual")
    private val audioGroup: SettingGroup = settingGroup("Audio")

    private val knifeSetting = enumSetting(
        "Knife",
        KnifeType.Mercy,
        onChanged = { selectionChanged() },
    )
    private val knife by knifeSetting
    private val annihilAngel by boolSetting(
        "Annihil Angel Variant",
        false,
        { knife == KnifeType.Annihil },
        { selectionChanged() },
    )
    private val sheathed by boolSetting(
        "Heishang Sheathed",
        true,
        { knife == KnifeType.Heishang },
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
    private val offsetX by offset("Offset X")
    private val offsetY by offset("Offset Y")
    private val offsetZ by offset("Offset Z")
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

    private lateinit var resourceFailureText: TranslateComponent
    private lateinit var retryingText: TranslateComponent
    private lateinit var downloadingText: TranslateComponent

    private var store: KnifeAssetStore? = null
    private var loading: CompletableFuture<KnifeRenderer>? = null
    private var renderer: KnifeRenderer? = null
    private var reportedFailure = false
    private var holding = false
    private var swinging = false
    private var slot = -1
    private var lastAttack = 0L
    private var retryAt = 0L
    private var selectionVersion = 0

    init {
        onEnable {
            resetRuntime()
            begin()
        }
        onDisable {
            resetRuntime()
        }

        handler<ClientTickEvent.Pre> {
            updateTick()
        }
        handler<AttackEntityEvent> {
            if (mc.player != null && matches(mc.player!!.mainHandItem) && ready()) attack()
        }
        handler<GameLeftEvent> {
            renderer?.stopSounds()
            holding = false
            swinging = false
        }
        handler<KeyPressEvent> { event ->
            if (event.action == InputConstants.PRESS &&
                event.getKey() == inspectKey &&
                mc.gui.screen() == null
            ) {
                inspect()
            }
        }
    }

    override fun onI18nInitialized() {
        resourceFailureText = registerI18nComponent("runtime.resource-failure")
        retryingText = registerI18nComponent("runtime.retrying")
        downloadingText = registerI18nComponent("runtime.downloading")
    }

    private fun offset(name: String): com.github.epsilon.settings.impl.DoubleSetting =
        doubleSetting(name, 0.0, -1.0..1.0, 0.01).group(visualGroup)

    private fun begin() {
        if (!isEnabled || loading != null || System.nanoTime() < retryAt) return
        try {
            if (store == null) {
                store = KnifeAssetStore(
                    ConfigManager.configDir.resolve("assets").resolve("knife-cache"),
                    URI.create("${KnifeAssetStore.DEFAULT_BASE_URL.trimEnd('/')}/api/v1/knife-assets/"),
                )
            }

            val type = knife
            val angel = annihilAngel
            val version = selectionVersion
            val currentStore = requireNotNull(store)
            currentStore.retry(type)
            loading = currentStore.request(type).thenApplyAsync({ directory ->
                if (selectionVersion != version) throw CancellationException()
                val data = KnifeData(directory, type.id, angel)
                if (selectionVersion != version) throw CancellationException()
                KnifeRenderer(data)
            }, prepareExecutor)
            reportedFailure = false
        } catch (error: Exception) {
            fail(error)
        }
    }

    private fun fail(error: Throwable) {
        if (!reportedFailure) {
            var reason = error
            while (reason.cause != null) reason = reason.cause!!
            val detail = reason.message ?: reason.javaClass.simpleName
            val message = resourceFailureText.getTranslatedName()
            NotificationManager.warning(translatedName, String.format(message, detail))
            reportedFailure = true
        }
        retryAt = System.nanoTime() + 30_000_000_000L
        loading = null
    }

    private fun ready(): Boolean {
        return try {
            renderer?.let { return it.prepareFrame() }
            begin()
            val current = loading
            if (current == null || !current.isDone) return false
            val prepared = current.join()
            renderer = prepared
            holding = false
            prepared.prepareFrame()
        } catch (error: Exception) {
            renderer?.close()
            renderer = null
            fail(error)
            false
        }
    }

    private fun selectionChanged() {
        resetRuntime()
        if (isEnabled) begin()
    }

    private fun resetRuntime() {
        selectionVersion++
        loading?.thenAccept { value ->
            mc.execute { value.close() }
        }
        renderer?.close()
        loading = null
        renderer = null
        holding = false
        swinging = false
        slot = -1
        lastAttack = 0L
        retryAt = 0L
        reportedFailure = false
    }

    private fun matches(stack: ItemStack?): Boolean {
        if (stack == null || stack.isEmpty) return false
        return when (replaceMode) {
            ReplaceMode.Swords -> stack.`is`(ItemTags.SWORDS)
            ReplaceMode.SwordsAndAxes ->
                stack.`is`(ItemTags.SWORDS) || stack.`is`(ItemTags.AXES)
            ReplaceMode.AllMelee ->
                stack.`is`(ItemTags.SWORDS) ||
                    stack.`is`(ItemTags.AXES) ||
                    stack.`is`(Items.MACE) ||
                    stack.`is`(Items.TRIDENT)
            ReplaceMode.CustomItems -> customItems.contains(stack.item)
        }
    }

    fun shouldReplace(stack: ItemStack?): Boolean =
        isEnabled && matches(stack) && ready()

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

    private fun updateTick() {
        val player = mc.player ?: return
        if (mc.level == null) return

        val nowHolding = matches(player.mainHandItem)
        val selected = player.inventory.selectedSlot
        if (!nowHolding) {
            if (holding) renderer?.stopSounds()
            holding = false
            swinging = false
            slot = selected
            return
        }

        if (!ready()) return
        val currentRenderer = renderer ?: return
        if (!holding || slot != selected) {
            currentRenderer.equip(sheathed, special())
        }
        holding = true
        slot = selected

        val nowSwinging = player.currentSwing?.hand() == InteractionHand.MAIN_HAND
        if (nowSwinging && !swinging) attack()
        swinging = nowSwinging
    }

    private fun special(): Boolean =
        ThreadLocalRandom.current().nextDouble() < specialProbability

    private fun attack() {
        val currentRenderer = renderer ?: return
        if (System.nanoTime() - lastAttack < 80_000_000L) return
        lastAttack = System.nanoTime()
        currentRenderer.attack(sheathed)
    }

    private fun inspect() {
        val player = mc.player ?: return
        if (isEnabled && matches(player.mainHandItem) && ready()) {
            renderer?.inspect(sheathed, special())
        }
    }

    fun renderFirstPerson(
        playerState: PlayerRenderState,
        state: FirstPersonHandsAndItemsRenderState,
        tickProgress: Float,
        matrices: PoseStack,
        queue: SubmitNodeCollector,
        light: Int,
    ) {
        val currentRenderer = renderer ?: return
        matrices.pushPose()
        matrices.translate(offsetX.toFloat(), offsetY.toFloat(), offsetZ.toFloat())
        currentRenderer.firstPerson(
            playerState.avatarRenderState,
            matrices,
            queue,
            light,
            renderHands,
            smoothMovement,
            sprintAnimation,
            sheathed,
            playSounds,
            soundVolume.toFloat(),
            materialEffects,
            scale.toFloat(),
            handScale.toFloat(),
        )
        matrices.popPose()
    }

    fun renderThirdPerson(
        arm: HumanoidArm,
        matrices: PoseStack,
        queue: SubmitNodeCollector,
        light: Int,
    ) {
        renderer?.thirdPerson(
            arm,
            matrices,
            queue,
            light,
            thirdPersonScale.toFloat(),
            materialEffects,
        )
    }

    override fun getInfo(): String {
        if (renderer != null) return knifeSetting.translatedValue
        if (reportedFailure) {
            return retryingText.getTranslatedName()
        }
        val progress = store?.progress(knife) ?: 0
        return String.format(
            downloadingText.getTranslatedName(),
            progress,
        )
    }

    override fun resetCustomState() {
        resetRuntime()
    }
}
