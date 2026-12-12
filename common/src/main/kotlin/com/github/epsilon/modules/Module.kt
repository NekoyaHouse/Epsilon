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
                NotificationManager.moduleState(this@Module.translatedName, notificationHash, value)
            }
            val callbacks = if (value) enableCallbacks else disableCallbacks
            for (callback in callbacks) {
                callback()
            }
        }

    var translateComponent: TranslateComponent? = null

    val settings: MutableList<Setting<*>> = ArrayList()
    val settingGroups: MutableList<SettingGroup> = ArrayList()

    protected val mc: Minecraft get() = MinecraftWrapper.mc

    private val additionalI18nComponents: MutableList<TranslateComponent> = ArrayList()
    private var defaultHidden = true
    private var defaultEnabled = false

    fun initI18n(moduleComponent: TranslateComponent) {
        translateComponent = moduleComponent
        for (group in settingGroups) {
            initGroupI18n(moduleComponent, group)
        }
        for (setting in settings) {
            setting.initTranslateComponent(moduleComponent.createChild(setting.name.lowercase()))
        }
        onI18nInitialized()
    }

    /**
     * 子类在模块、分组和设置翻译组件就绪后注册运行时文案。
     *
     * 模板生成器只遍历已注册的 [TranslateComponent]；需要进入 i18n 的状态、
     * 通知和提示必须在此阶段创建，而不是等到首次显示时再惰性注册。
     */
    protected open fun onI18nInitialized() {
    }

    /**
     * 注册模块专属的静态或运行时文案组件。
     *
     * [suffix] 相对于模块自身的翻译 key，可包含多级路径；注册后的组件会进入
     * i18n 空模板，语言重载时也会由翻译管理器统一刷新。
     */
    protected fun registerI18nComponent(suffix: String): TranslateComponent {
        require(suffix.isNotBlank()) { "I18n component suffix cannot be blank" }
        val component = requireNotNull(translateComponent).createChild(suffix)
        additionalI18nComponents.add(component)
        return component
    }

    internal fun additionalI18nComponents(): List<TranslateComponent> =
        additionalI18nComponents.toList()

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

    private val notificationHash: Int
        get() = "epsilon:$name".hashCode()

    open fun reset() {
        isEnabled = false
        keyBind = -1
        bindMode = BindMode.Toggle
        isHidden = defaultHidden
        resetCustomState()
        for (setting in settings) {
            setting.reset()
        }
        if (defaultEnabled) {
            isEnabled = true
        }
    }

    val translatedName: String
        get() = translateComponent?.getTranslatedName() ?: name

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
