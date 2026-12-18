package com.github.epsilon.gui.dropdown.component

import androidx.compose.runtime.Composable
import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.gui.dropdown.DropdownTheme
import com.github.epsilon.gui.dropdown.widget.*
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.settings.Setting
import com.github.epsilon.settings.impl.*

class SettingsContent(ownerKey: String, settings: List<Setting<*>>) {

    private val renderer: SettingSectionRenderer =
        SettingSectionRenderer.create(ownerKey, settings) { setting -> createWidget(setting) }

    private var cachedContentHeightFrameId: Int = Int.MAX_VALUE
    private var cachedContentHeight: Float = 0.0f

    fun computeContentHeight(): Float {
        if (renderer.isEmpty()) {
            return DropdownTheme.MODULE_HEIGHT
        }
        return DropdownTheme.SETTING_GAP + renderer.height()
    }

    fun computeContentHeight(frameId: Int): Float {
        if (frameId == Int.MIN_VALUE) {
            return computeContentHeight()
        }
        if (cachedContentHeightFrameId != frameId) {
            cachedContentHeight = computeContentHeight()
            cachedContentHeightFrameId = frameId
        }
        return cachedContentHeight
    }

    @Composable
    fun draw(
        scope: ComposeScope, mouseX: Int, mouseY: Int,
        contentY: Float, panelWidth: Float,
    ) {
        draw(scope, mouseX, mouseY, contentY, panelWidth, Int.MIN_VALUE)
    }

    @Composable
    fun draw(
        scope: ComposeScope, mouseX: Int, mouseY: Int,
        contentY: Float, panelWidth: Float, frameId: Int,
    ) {
        if (renderer.isEmpty()) {
            with(scope) {
                val label = EpsilonTranslations.Gui.NO_SETTINGS.getTranslatedName()
                val labelScale = 6.2f
                val textW = metrics.textWidth(label, labelScale)
                Text(label, (panelWidth - textW) * 0.5f, contentY + 8.0f, labelScale, MD3Theme.TEXT_MUTED)
            }
            return
        }

        if (frameId != Int.MIN_VALUE) {
            computeContentHeight(frameId)
        }
        renderer.draw(
            scope, mouseX, mouseY, 0.0f, contentY + DropdownTheme.SETTING_GAP,
            panelWidth
        )
    }


    companion object {

        fun createWidget(setting: Setting<*>): SettingWidget<*>? {
            if (setting is BoolSetting) return BoolWidget(setting)
            if (setting is IntSetting) return IntSliderWidget(setting)
            if (setting is DoubleSetting) return DoubleSliderWidget(setting)
            if (setting is EnumSetting<*>) return EnumWidget(setting)
            if (setting is ColorSetting) return ColorWidget(setting)
            if (setting is RegistryListSetting<*>) return RegistryListSettingWidget(setting)
            if (setting is KeybindSetting) return KeybindWidget(setting)
            if (setting is StringSetting) return StringWidget(setting)
            if (setting is ButtonSetting) return ButtonWidget(setting)
            if (setting is StringListSetting) return StringListSettingWidget(setting)
            return null
        }
    }

}
