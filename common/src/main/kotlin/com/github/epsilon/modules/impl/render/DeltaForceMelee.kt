package com.github.epsilon.modules.impl.render

import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.AttackEntityEvent
import com.github.epsilon.events.impl.ClientTickEvent
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.KeyPressEvent
import com.github.epsilon.gui.screen.DeltaForceMeleeDownloadScreen
import com.github.epsilon.kernel.jvm.NonNullContext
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
import net.minecraft.client.renderer.state.level.PlayerRenderState
import net.minecraft.tags.ItemTags
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.HumanoidArm
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import java.net.URI
import java.util.concurrent.*

object DeltaForceMelee : Module("Delta Force Melee", Category.RENDER) {

    enum class ResourceState {
        Missing,
        Checking,
        Downloading,
        Preparing,
        Ready,
        Failed,
    }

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

    private var store: KnifeAssetStore? = null
    private var loading: CompletableFuture<KnifeRenderer?>? = null
    private var renderer: KnifeRenderer? = null
    private var reportedFailure = false

    @Volatile
    private var resourceState = ResourceState.Missing

    @Volatile
    private var resourceError = ""
    private var holding = false
    private var swinging = false
    private var slot = -1
    private var lastAttack = 0L
    private var selectionVersion = 0
    private var promptPending = false

    init {
        onEnable {
            inspectCachedResource()
        }

        onDisable {
            promptPending = false
            resetRuntime()
        }

        safeEventHandler<ClientTickEvent.Pre> {
            pumpResource()
            openDownloadPromptIfNeeded()
            updateTick()
        }

        safeEventHandler<AttackEntityEvent> {
            if (matches(player.mainHandItem) && pumpResource()) attack()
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

    private fun offset(name: String): com.github.epsilon.settings.impl.DoubleSetting =
        doubleSetting(name, 0.0, -1.0..1.0, 0.01).group(visualGroup)

    private fun inspectCachedResource() {
        if (!isEnabled) return
        resetRuntime()
        resourceState = ResourceState.Checking
        try {
            val currentStore = KnifeAssetStore(
                ConfigManager.configDir.resolve("assets").resolve("knife-cache"),
                URI.create("${KnifeAssetStore.DEFAULT_BASE_URL.trimEnd('/')}/api/v1/knife-assets/"),
            )
            store = currentStore
            val type = knife
            val angel = annihilAngel
            val version = selectionVersion
            loading = CompletableFuture.supplyAsync({
                if (selectionVersion != version) return@supplyAsync null
                val directory = currentStore.cached(type) ?: return@supplyAsync null
                if (selectionVersion != version) return@supplyAsync null
                resourceState = ResourceState.Preparing
                val data = KnifeData(directory, type.id, angel)
                if (selectionVersion != version) return@supplyAsync null
                KnifeRenderer(data)
            }, prepareExecutor)
        } catch (error: Exception) {
            resourceError = error.message ?: error.javaClass.simpleName
            resourceState = ResourceState.Missing
            promptPending = true
        }
    }

    fun startResourceDownload() {
        if (!isEnabled || resourceState == ResourceState.Ready) return
        resetRuntime()
        resourceState = ResourceState.Downloading
        reportedFailure = false
        try {
            val currentStore = KnifeAssetStore(
                ConfigManager.configDir.resolve("assets").resolve("knife-cache"),
                URI.create("${KnifeAssetStore.DEFAULT_BASE_URL.trimEnd('/')}/api/v1/knife-assets/"),
            )
            store = currentStore
            val type = knife
            val angel = annihilAngel
            val version = selectionVersion
            currentStore.retry(type)
            loading = currentStore.request(type).thenApplyAsync({ directory ->
                if (selectionVersion != version) throw CancellationException()
                resourceState = ResourceState.Preparing
                val data = KnifeData(directory, type.id, angel)
                if (selectionVersion != version) throw CancellationException()
                KnifeRenderer(data)
            }, prepareExecutor)
        } catch (error: Exception) {
            fail(error)
        }
    }

    fun cancelResourceDownload() {
        promptPending = false
        resetRuntime()
    }

    fun declineResourcePrompt() {
        promptPending = false
        if (resourceState != ResourceState.Ready) {
            resetRuntime()
            if (isEnabled) isEnabled = false
        }
    }

    fun resourceState(): ResourceState = resourceState

    fun resourceError(): String = resourceError

    fun resourceName(): String = knifeSetting.translatedValue

    fun resourceProgress(): Float {
        return when (resourceState) {
            ResourceState.Checking -> 0.0f
            ResourceState.Downloading -> (store?.progress(knife) ?: 0) / 100.0f
            ResourceState.Preparing -> renderer?.preparationProgress() ?: 0.0f
            ResourceState.Ready -> 1.0f
            else -> 0.0f
        }
    }

    private fun openDownloadPromptIfNeeded() {
        if (!promptPending || !isEnabled || resourceState == ResourceState.Ready) return
        if (mc.gui.screen() === DeltaForceMeleeDownloadScreen) {
            promptPending = false
            return
        }
        DeltaForceMeleeDownloadScreen.show(mc.gui.screen())
    }

    private fun fail(error: Throwable) {
        var reason = error
        while (reason.cause != null) reason = reason.cause!!
        resourceError = reason.message ?: reason.javaClass.simpleName
        resourceState = ResourceState.Failed
        promptPending = isEnabled
        if (!reportedFailure) {
            val message = EpsilonTranslations.DeltaForceMelee.RESOURCE_FAILURE.getTranslatedName()
            NotificationManager.warning(translatedName, String.format(message, resourceError))
            reportedFailure = true
        }
        loading = null
    }

    private fun pumpResource(): Boolean {
        if (resourceState == ResourceState.Ready && renderer != null) return true
        return try {
            val existing = renderer
            if (existing != null) {
                if (existing.prepareFrame()) {
                    resourceState = ResourceState.Ready
                    return true
                }
                resourceState = ResourceState.Preparing
                return false
            }
            val current = loading
            if (current == null || !current.isDone) return false
            val prepared = current.join()
            if (prepared == null) {
                loading = null
                resourceState = ResourceState.Missing
                promptPending = isEnabled
                return false
            }
            prepared.also {
                renderer = it
                loading = null
                resourceState = ResourceState.Preparing
                holding = false
            }
            if (prepared.prepareFrame()) {
                resourceState = ResourceState.Ready
                true
            } else {
                resourceState = ResourceState.Preparing
                false
            }
        } catch (error: Exception) {
            renderer?.close()
            renderer = null
            fail(error)
            false
        }
    }

    private fun selectionChanged() {
        if (isEnabled) inspectCachedResource()
    }

    private fun resetRuntime() {
        selectionVersion++
        loading?.cancel(true)
        loading?.thenAccept { value ->
            value?.let { mc.execute { it.close() } }
        }
        store?.close()
        store = null
        renderer?.close()
        loading = null
        renderer = null
        holding = false
        swinging = false
        slot = -1
        lastAttack = 0L
        reportedFailure = false
        resourceState = ResourceState.Missing
        resourceError = ""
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
        isEnabled && matches(stack) && pumpResource()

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

    private fun NonNullContext.updateTick() {
        val nowHolding = matches(player.mainHandItem)
        val selected = player.inventory.selectedSlot
        if (!nowHolding) {
            if (holding) renderer?.stopSounds()
            holding = false
            swinging = false
            slot = selected
            return
        }

        if (!pumpResource()) return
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
        if (isEnabled && matches(player.mainHandItem) && pumpResource()) {
            renderer?.inspect(sheathed, special())
        }
    }

    fun renderFirstPerson(
        playerState: PlayerRenderState,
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
        return when (resourceState) {
            ResourceState.Ready -> knifeSetting.translatedValue
            ResourceState.Checking ->
                EpsilonTranslations.Resources.JOB_PREPARING.getTranslatedName()

            ResourceState.Failed ->
                EpsilonTranslations.Resources.DOWNLOAD_FAILED_TITLE.getTranslatedName()

            ResourceState.Preparing ->
                EpsilonTranslations.Resources.JOB_PREPARING.getTranslatedName()

            ResourceState.Downloading -> String.format(
                EpsilonTranslations.DeltaForceMelee.DOWNLOADING.getTranslatedName(),
                (resourceProgress() * 100).toInt(),
            )

            ResourceState.Missing ->
                EpsilonTranslations.Resources.STATUS_MISSING.getTranslatedName()
        }
    }

    override fun resetCustomState() {
        resetRuntime()
    }
}
