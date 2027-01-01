package com.github.epsilon.modules

import com.github.epsilon.assets.i18n.TranslateComponent
import com.github.epsilon.events.api.ListenerOwner
import com.github.epsilon.kernel.MinecraftWrapper
import com.github.epsilon.kernel.jvm.runSafe
import com.github.epsilon.kernel.state.getValue
import com.github.epsilon.kernel.state.mutableStateOf
import com.github.epsilon.kernel.state.setValue
import com.github.epsilon.managers.NotificationManager
import com.github.epsilon.settings.Setting
import com.github.epsilon.settings.SettingGroup
import com.github.epsilon.settings.SettingHost
import com.google.gson.JsonObject
import net.minecraft.client.Minecraft

open class Module(
    val name: String,
    val category: Category?,
) : ListenerOwner(), SettingHost {

    enum class BindMode {
        Toggle,
        Hold,
    }

    var keyBind: Int by mutableStateOf(-1)
    var bindMode: BindMode by mutableStateOf(BindMode.Toggle)
    var isHidden: Boolean by mutableStateOf(true)
    var isFavorite: Boolean by mutableStateOf(false)

    private val enableCallbacks = ArrayList<() -> Unit>()
    private val disableCallbacks = ArrayList<() -> Unit>()

    private val enabledState = mutableStateOf(false)

    var isEnabled: Boolean
        get() = enabledState.value
        set(value) {
            if (enabledState.value == value) {
                return
            }
            enabledState.value = value
            if (value) subscribe() else unsubscribe()
            runSafe {
                notifyStateChange(value)
            }
            val callbacks = if (value) enableCallbacks else disableCallbacks
            for (callback in callbacks) {
                callback()
            }
        }

    var translateComponent: TranslateComponent? = null

    var descriptionComponent: TranslateComponent? = null
        private set

    val settings: MutableList<Setting<*>> = ArrayList()
    val settingGroups: MutableList<SettingGroup> = ArrayList()

    protected val mc: Minecraft get() = MinecraftWrapper.mc

    private var defaultHidden = true
    private var defaultEnabled = false

    fun initI18n(moduleComponent: TranslateComponent) {
        translateComponent = moduleComponent
        descriptionComponent = moduleComponent.createChild(TranslateComponent.DESCRIPTION_SUFFIX)
        for (group in settingGroups) {
            initGroupI18n(moduleComponent, group)
        }
        for (setting in settings) {
            setting.initTranslateComponent(moduleComponent.createChild(setting.name.lowercase()))
        }
    }

    protected fun onEnable(block: () -> Unit) {
        enableCallbacks.add(block)
    }

    protected fun onDisable(block: () -> Unit) {
        disableCallbacks.add(block)
    }

    fun toggle() {
        isEnabled = !isEnabled
    }

    protected fun setDefaultEnabled(defaultEnabled: Boolean) {
        this.defaultEnabled = defaultEnabled
        isEnabled = defaultEnabled
    }

    protected fun setDefaultHidden(defaultHidden: Boolean) {
        this.defaultHidden = defaultHidden
        this.isHidden = defaultHidden
    }

    /**
     * 发送模块开关状态通知；一次性触发类模块可覆写此方法自定义反馈。
     */
    protected open fun notifyStateChange(enabled: Boolean) {
        NotificationManager.moduleState(this@Module.translatedName, notificationHash, enabled)
    }

    protected val notificationHash: Int
        get() = "epsilon:$name".hashCode()

    open fun reset() {
        isEnabled = false
        keyBind = -1
        bindMode = BindMode.Toggle
        isHidden = defaultHidden
        isFavorite = false
        resetCustomState()
        for (setting in settings) {
            if (!setting.isDontSave) {
                setting.reset(silent = true)
            }
        }
        if (defaultEnabled) {
            isEnabled = true
        }
    }

    val translatedName: String
        get() = translateComponent?.getTranslatedName() ?: name

    /**
     * 仅从 i18n JSON 的 `_description` 节点读取模块说明；未配置或为空白时返回 null。
     */
    val translatedDescription: String?
        get() = descriptionComponent?.getTranslatedOrNull()

    open fun getInfo(): String? = null

    open fun resetCustomState() {
    }

    open fun saveCustomState(): JsonObject? = null

    open fun loadCustomState(state: JsonObject) {
    }

    override fun mutableSettings(): MutableList<Setting<*>> = settings

    override fun mutableSettingGroups(): MutableList<SettingGroup> = settingGroups

    private companion object {

        /**
         * 递归初始化分组翻译组件；子分组 key 逐级拼接在父分组 key 之下。
         */
        fun initGroupI18n(parentComponent: TranslateComponent, group: SettingGroup) {
            val component = parentComponent.createChild(group.name.lowercase())
            group.initTranslateComponent(component)
            for (child in group.children) {
                initGroupI18n(component, child)
            }
        }

    }

}
