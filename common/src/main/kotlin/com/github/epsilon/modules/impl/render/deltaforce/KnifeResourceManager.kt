package com.github.epsilon.modules.impl.render.deltaforce

import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.gui.screen.DeltaForceMeleeDownloadScreen
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.managers.ConfigManager
import com.github.epsilon.managers.NotificationManager
import java.nio.file.Path
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

enum class KnifeResourceState {
    Missing,
    Checking,
    Downloading,
    Preparing,
    Ready,
    Failed,
}

internal class KnifeResourceManager(
    private val moduleTitle: () -> String,
    private val isModuleEnabled: () -> Boolean,
    private val disableModule: () -> Unit,
    private val currentKnife: () -> KnifeType,
    private val currentAngelVariant: () -> Boolean,
    private val onRendererInstalled: () -> Unit,
) {
    private val prepareExecutor: ExecutorService = Executors.newSingleThreadExecutor { task ->
        Thread(task, "Epsilon-Knife-Prepare").apply { isDaemon = true }
    }

    private val generation = AtomicInteger(0)
    private val stateLock = Any()

    private var store: KnifeAssetStore? = null
    private var loading: CompletableFuture<KnifeRenderer?>? = null
    private var activeRenderer: KnifeRenderer? = null
    private var reportedFailure = false
    private var promptPending = false

    @Volatile
    var state: KnifeResourceState = KnifeResourceState.Missing
        private set

    @Volatile
    var error: String = ""
        private set

    val renderer: KnifeRenderer?
        get() = activeRenderer

    fun inspectCached() {
        if (!isModuleEnabled()) return
        val currentVersion = reset()
        setStateIfCurrent(currentVersion, KnifeResourceState.Checking)
        val type = currentKnife()
        val angel = currentAngelVariant()

        try {
            val assetStore = getOrCreateStore()
            loading = CompletableFuture.supplyAsync({
                if (generation.get() != currentVersion) return@supplyAsync null
                val directory = assetStore.cached(type) ?: return@supplyAsync null
                prepareRenderer(currentVersion, type, angel, directory)
            }, prepareExecutor)
        } catch (throwable: Exception) {
            error = rootCauseMessage(throwable)
            setStateIfCurrent(currentVersion, KnifeResourceState.Missing)
            promptPending = true
        }
    }

    fun startDownload() {
        if (!isModuleEnabled() || state == KnifeResourceState.Ready) return
        val currentVersion = reset()
        setStateIfCurrent(currentVersion, KnifeResourceState.Downloading)
        val type = currentKnife()
        val angel = currentAngelVariant()

        try {
            val assetStore = getOrCreateStore()
            assetStore.retry(type)
            loading = assetStore.request(type).thenApplyAsync({ directory ->
                prepareRenderer(currentVersion, type, angel, directory)
                    ?: throw CancellationException()
            }, prepareExecutor)
        } catch (throwable: Exception) {
            fail(throwable)
        }
    }

    fun cancelDownload() {
        promptPending = false
        reset()
    }

    fun declinePrompt() {
        promptPending = false
        if (state != KnifeResourceState.Ready) {
            reset()
            if (isModuleEnabled()) {
                disableModule()
            }
        }
    }

    fun progress(): Float = when (state) {
        KnifeResourceState.Checking -> 0f
        KnifeResourceState.Downloading -> (store?.progress(currentKnife()) ?: 0) / 100f
        KnifeResourceState.Preparing -> activeRenderer?.preparationProgress() ?: 0f
        KnifeResourceState.Ready -> 1f
        KnifeResourceState.Missing,
        KnifeResourceState.Failed,
            -> 0f
    }

    fun openPromptIfNeeded() {
        if (!promptPending || !isModuleEnabled() || state == KnifeResourceState.Ready) return
        promptPending = false
        if (mc.gui.screen() !== DeltaForceMeleeDownloadScreen) {
            DeltaForceMeleeDownloadScreen.show(mc.gui.screen())
        }
    }

    fun pump(): Boolean {
        if (state == KnifeResourceState.Ready && activeRenderer != null) return true
        return try {
            val existing = activeRenderer
            if (existing != null) {
                return finishPreparationStep(existing)
            }
            val currentJob = loading
            if (currentJob == null || !currentJob.isDone) return false
            val prepared = currentJob.join()
            loading = null
            if (prepared == null) {
                state = KnifeResourceState.Missing
                promptPending = isModuleEnabled()
                return false
            }
            activeRenderer = prepared
            state = KnifeResourceState.Preparing
            onRendererInstalled()
            finishPreparationStep(prepared)
        } catch (throwable: Exception) {
            activeRenderer?.close()
            activeRenderer = null
            fail(throwable)
            false
        }
    }

    fun reset(): Int {
        val nextVersion = generation.incrementAndGet()
        val previousLoading = loading
        loading = null
        if (previousLoading != null) {
            previousLoading.cancel(true)
            previousLoading.whenComplete { value, _ ->
                if (value != null) {
                    mc.execute { value.close() }
                }
            }
        }
        store?.cancelActiveDownloads()
        activeRenderer?.close()
        activeRenderer = null
        reportedFailure = false
        synchronized(stateLock) {
            state = KnifeResourceState.Missing
            error = ""
        }
        return nextVersion
    }

    fun clearPrompt() {
        promptPending = false
    }

    private fun prepareRenderer(
        expectedVersion: Int,
        type: KnifeType,
        angelVariant: Boolean,
        directory: Path,
    ): KnifeRenderer? {
        if (generation.get() != expectedVersion) return null
        setStateIfCurrent(expectedVersion, KnifeResourceState.Preparing)
        val data = KnifeData.load(directory, type, angelVariant)
        if (generation.get() != expectedVersion) return null
        val created = KnifeRenderer(data)
        if (generation.get() != expectedVersion) {
            mc.execute { created.close() }
            return null
        }
        return created
    }

    private fun finishPreparationStep(renderer: KnifeRenderer): Boolean {
        return if (renderer.prepareFrame()) {
            state = KnifeResourceState.Ready
            true
        } else {
            state = KnifeResourceState.Preparing
            false
        }
    }

    private fun getOrCreateStore(): KnifeAssetStore {
        val existing = store
        if (existing != null) return existing
        val created = KnifeAssetStore(
            ConfigManager.configDir.resolve("assets").resolve("knife-cache"),
            KnifeAssetStore.defaultEndpointUri(),
        )
        store = created
        return created
    }

    private fun setStateIfCurrent(expectedVersion: Int, nextState: KnifeResourceState) {
        synchronized(stateLock) {
            if (generation.get() == expectedVersion) {
                state = nextState
            }
        }
    }

    private fun fail(throwable: Throwable) {
        error = rootCauseMessage(throwable)
        state = KnifeResourceState.Failed
        promptPending = isModuleEnabled()
        if (!reportedFailure) {
            val template = EpsilonTranslations.DeltaForceMelee.RESOURCE_FAILURE.getTranslatedName()
            NotificationManager.warning(moduleTitle(), String.format(template, error))
            reportedFailure = true
        }
        loading = null
    }

    private fun rootCauseMessage(throwable: Throwable): String {
        var root = throwable
        while (root.cause != null) {
            root = root.cause!!
        }
        return root.message ?: root.javaClass.simpleName
    }
}
