package com.github.epsilon.gui.troll

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.github.epsilon.Constants
import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.graphics.text.IconChars
import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.gui.dropdown.widget.DropdownTextField
import com.github.epsilon.gui.lib.*
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.lib.state.LuminAnimatable as Animation
import com.github.epsilon.gui.lib.state.luminBlink
import com.github.epsilon.gui.panel.utils.IMEFocusHelper
import com.github.epsilon.gui.screen.PlatformNoticeScreen
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.kernel.render.animation.Easing
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.GuiSetting
import com.github.epsilon.settings.Setting
import com.github.epsilon.settings.impl.*
import com.mojang.blaze3d.platform.InputConstants
import java.awt.Color
import java.math.BigDecimal
import kotlin.math.abs
import kotlin.math.roundToInt
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent

class TrollSettingRow {

    enum class ModuleAction {
        TOGGLE,
        BIND,
        HIDDEN,
        FAVORITE,
    }

    private val setting: Setting<*>?
    private val module: Module?
    private val action: ModuleAction?
    private val progress: Animation = Animation(Easing.EASE_OUT_QUART, 300L)
    private val hover: Animation = Animation(Easing.EASE_OUT_EXPO, 300L)
    private val click: Animation = Animation(Easing.EASE_OUT_CUBIC, 300L)
    private var bounds: UiRect by mutableStateOf(UiRect(0.0f, 0.0f, 0.0f, 0.0f))
    private var input: DropdownTextField? by mutableStateOf(null)
    private var inputOriginX = 0f
    private var inputOriginY = 0f
    private var originalText: String? = null
    private var listening: Boolean by mutableStateOf(false)
    private var dragging: Boolean by mutableStateOf(false)
    private var pressed: Boolean by mutableStateOf(false)
    private var enumDragged: Boolean by mutableStateOf(false)
    private var dragStartX: Double = 0.0
    private var pendingNumber: Double? by mutableStateOf(null)
    private var pendingEnumIndex: Int by mutableStateOf(-1)

    constructor(setting: Setting<*>) {
        this.setting = setting
        this.module = null
        this.action = null
        progress.startValue = target()
    }

    constructor(module: Module, action: ModuleAction) {
        this.setting = null
        this.module = module
        this.action = action
        progress.startValue = target()
    }

    fun layout(bounds: UiRect) {
        this.bounds = bounds
    }

    fun startOpenAnimation() {
        progress.value = 0.0f
        progress.reset()
        progress.run(target())
    }

    fun label(): String {
        if (setting != null) return setting.displayName
        return when (action) {
            ModuleAction.TOGGLE -> module!!.translatedName
            ModuleAction.BIND -> EpsilonTranslations.TrollGui.KEYBIND.getTranslatedName()
            ModuleAction.HIDDEN -> EpsilonTranslations.Module.HIDDEN.getTranslatedName()
            ModuleAction.FAVORITE -> EpsilonTranslations.Module.FAVORITE.getTranslatedName()
            null -> ""
        }
    }

    private fun valueText(): String {
        return valueText(false)
    }

    private fun displayValueText(): String {
        if (setting?.isSupported() == false) return setting.unsupportedLabel
        return valueText(true)
    }

    private fun valueText(previewEnum: Boolean): String {
        if (listening) return EpsilonTranslations.TrollGui.LISTENING.getTranslatedName()
        val module = this.module
        if (action == ModuleAction.BIND && module != null) {
            val modeKey =
                if (module.bindMode == Module.BindMode.Hold) EpsilonTranslations.Keybind.HOLD else EpsilonTranslations.Keybind.TOGGLE
            return KeybindUtils.format(module.keyBind) + " (" + modeKey.getTranslatedName() + ")"
        }
        return when (val s = setting) {
            is KeybindSetting -> KeybindUtils.format(s.value)
            is IntSetting -> (numberValue()).roundToInt().toString()
            is DoubleSetting -> formatNumber(numberValue())
            is EnumSetting<*> ->
                if (previewEnum && pendingEnumIndex >= 0 && pendingEnumIndex < modesOf(s).size) {
                    s.getTranslatedValueByIndex(pendingEnumIndex)
                } else {
                    s.translatedValue
                }

            is StringSetting -> s.value
            is StringListSetting -> s.value.size.toString() + " " + EpsilonTranslations.Gui.LIST_ENTRIES.getTranslatedName()
            is RegistryListSetting<*> -> s.value.size.toString() + " " + EpsilonTranslations.Gui.LIST_ENTRIES.getTranslatedName()
            else -> ""
        }
    }

    fun minimumWidth(metrics: UiTextMetrics): Float {
        if (setting is ColorSetting) {
            return maxOf(
                120.0f,
                metrics.textWidth(label(), TrollTheme.TEXT_SCALE) + metrics.textHeight(TrollTheme.TEXT_SCALE) + 39.0f
            )
        }
        if (action == ModuleAction.TOGGLE && module != null && module.isFavorite) {
            return maxOf(
                120.0f,
                metrics.textWidth(label(), TrollTheme.TEXT_SCALE) +
                        metrics.textWidth(IconChars.STAR, TrollTheme.TEXT_SCALE, StaticFontLoader.ICONS) + 28.0f
            )
        }
        return maxOf(
            120.0f,
            metrics.textWidth(label(), TrollTheme.TEXT_SCALE) + metrics.textWidth(
                valueText(),
                TrollTheme.VALUE_SCALE
            ) + 24.0f
        )
    }

    /** 将列表布局提供的局部矩形转换为独立的行作用域。 */
    @Composable
    fun drawInScope(scope: ComposeScope, mouseX: Int, mouseY: Int) {
        scope.Positioned(bounds.x, bounds.y, bounds.width, bounds.height) {
            draw(mouseX, mouseY)
        }
    }

    @Composable
    private fun ComposeScope.draw(mouseX: Int, mouseY: Int) {
        inputOriginX = origin.x
        inputOriginY = origin.y
        fun eventInModel(event: MouseButtonEvent) =
            MouseButtonEvent(
                event.x() - inputOriginX + bounds.x,
                event.y() - inputOriginY + bounds.y,
                event.buttonInfo()
            )
        InputRegion(
            key = this@TrollSettingRow, screenCoordinates = false,
            onPreviewPress = { event, _ -> captureMouseBind(eventInModel(event)) },
            onPress = { event, _ -> captureMouseBind(eventInModel(event)) || mouseClicked(eventInModel(event)) },
            onDrag = { event, _, _ -> mouseDragged(eventInModel(event)) },
            onRelease = { event -> mouseReleased(eventInModel(event)); true },
            onCancel = ::cancelInput, onKey = ::keyPressed, onText = ::charTyped,
            onBlur = { finishEditing(true); listening = false }, autoFocus = listening
        )

        val h = animate(hover, isHovered(mouseX, mouseY))
        val clicked = animate(click, pressed)
        val p = animate(progress, target())
        Layer(TrollZ.Base) {
            Rect(0f, 0f, width, height, Color(0, 0, 0, 40))
            if (p > 0.001f) {
                Rect(0f, 0f, width * p, height, TrollTheme.primary())
            }
        }
        val hoverAlpha = GuiSetting.hoverAlpha
        Layer(TrollZ.Highlight) {
            Rect(0f, 0f, width, height, Color(255, 255, 255, (hoverAlpha * h).toInt()))
        }
        if (isEditing()) {
            if (setting is IntSetting || setting is DoubleSetting) {
                drawNumericEditing()
            } else {
                val activeInput = input ?: return
                Layer(TrollZ.Text) {
                    activeInput.draw(
                        this, 0f, 0f, width, height,
                        mouseX, mouseY, "", TrollTheme.TEXT_SCALE, true
                    )
                }
            }
            return
        }
        val value = displayValueText()
        val showFavoriteIcon = action == ModuleAction.TOGGLE && module != null && module.isFavorite
        val favoriteIconScale = TrollTheme.TEXT_SCALE
        val valueWidth = when {
            setting is ColorSetting -> metrics.textHeight(TrollTheme.TEXT_SCALE) + 9.0f
            showFavoriteIcon -> metrics.textWidth(IconChars.STAR, favoriteIconScale, StaticFontLoader.ICONS) + 4.0f
            else -> minOf(metrics.textWidth(value, TrollTheme.VALUE_SCALE), width * 0.48f)
        }
        val scale = TrollTheme.TEXT_SCALE * (1.0f + h * 0.05f - clicked * 0.1f)
        val text = if (setting != null && !setting.isSupported()) TrollTheme.alpha(
            TrollTheme.text(),
            110
        ) else TrollTheme.text()
        Layer(TrollZ.Text) {
            TextWithShadow(
                TrollTheme.trim(label(), metrics, scale, width - valueWidth - 10.5f),
                3.0f + h * 3.0f, 2.25f, scale, text
            )
        }
        if (setting is ColorSetting) {
            drawColorSwatch(setting.value)
            return
        }
        if (showFavoriteIcon) {
            val iconW = metrics.textWidth(IconChars.STAR, favoriteIconScale, StaticFontLoader.ICONS)
            val iconH = metrics.textHeight(favoriteIconScale, StaticFontLoader.ICONS)
            Layer(TrollZ.Text) {
                TextWithShadow(
                    IconChars.STAR,
                    width - iconW - 4.0f,
                    (height - iconH) * 0.5f,
                    favoriteIconScale,
                    text,
                    StaticFontLoader.ICONS
                )
            }
            return
        }
        Layer(TrollZ.Text) {
            TextWithShadow(
                TrollTheme.trim(value, metrics, TrollTheme.VALUE_SCALE, valueWidth),
                width - valueWidth - 3.0f, height - metrics.textHeight(TrollTheme.VALUE_SCALE) - 3.0f,
                TrollTheme.VALUE_SCALE, text
            )
        }
    }

    @Composable
    private fun ComposeScope.drawNumericEditing() {
        val activeInput = input ?: return
        val text = activeInput.text
        val labelScale = TrollTheme.TEXT_SCALE
        val valueScale = TrollTheme.VALUE_SCALE
        val textY = 2.25f
        val valueWidth = minOf(metrics.textWidth(text, valueScale), width * 0.48f)
        val valueX = width - valueWidth - 3.0f

        Layer(TrollZ.Text) {
            TextWithShadow(
                TrollTheme.trim(label(), metrics, labelScale, maxOf(1.0f, width - valueWidth - 10.5f)),
                3.0f, textY, labelScale, TrollTheme.text()
            )
            TextWithShadow(
                TrollTheme.trim(text, metrics, valueScale, valueWidth),
                valueX, height - metrics.textHeight(valueScale) - 3.0f,
                valueScale, TrollTheme.text()
            )
        }

        val cursor = activeInput.getCursorIndex()
        var caretX = valueX + metrics.textWidth(text.substring(0, cursor), valueScale)
        caretX = minOf(caretX, width - 3.0f)
        val caretY = height - metrics.textHeight(valueScale) - 3.0f
        if (luminBlink(this@TrollSettingRow to "caret")) {
            Layer(TrollZ.Content) {
                Rect(caretX, caretY, 0.8f, metrics.textHeight(valueScale), TrollTheme.text())
            }
        }
        IMEFocusHelper.updateCursorPos(origin.x + caretX, origin.y + caretY)
    }

    @Composable
    private fun ComposeScope.drawColorSwatch(color: Color) {
        val size = metrics.textHeight(TrollTheme.TEXT_SCALE)
        val x = width - size - 6.0f
        val y = (height - size) / 2.0f
        Layer(TrollZ.Text) {
            Rect(x - 1.5f, y - 1.5f, size + 3.0f, size + 3.0f, Color(0, 0, 0, 80))
        }
        Layer(TrollZ.Content) {
            Rect(x, y, size, size, color)
        }
    }

    fun mouseClicked(event: MouseButtonEvent): Boolean {
        if (!bounds.contains(event.x(), event.y())) return false
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) pressed = true
        val setting = this.setting
        if (setting != null && !setting.isSupported()) {
            PlatformNoticeScreen.show(setting)
            return true
        }
        val module = this.module
        val button = event.button()
        if (action == ModuleAction.BIND || setting is KeybindSetting) {
            if (button == InputConstants.MOUSE_BUTTON_RIGHT && module != null) {
                module.bindMode =
                    if (module.bindMode == Module.BindMode.Toggle) Module.BindMode.Hold else Module.BindMode.Toggle
            } else if (button == InputConstants.MOUSE_BUTTON_LEFT) {
                listening = true
            }
        } else if (action == ModuleAction.HIDDEN && button == InputConstants.MOUSE_BUTTON_LEFT && module != null) {
            module.isHidden = !module.isHidden
        } else if (action == ModuleAction.FAVORITE && button == InputConstants.MOUSE_BUTTON_LEFT && module != null) {
            module.isFavorite = !module.isFavorite
        } else if (action == ModuleAction.TOGGLE && module != null) {
            if (button == InputConstants.MOUSE_BUTTON_RIGHT || module.category == null) {
                TrollGuiScreen.openSettings(
                    module,
                    event.x() - bounds.x + inputOriginX,
                    event.y() - bounds.y + inputOriginY
                )
            } else if (button == InputConstants.MOUSE_BUTTON_LEFT) {
                module.toggle()
            } else if (button == InputConstants.MOUSE_BUTTON_MIDDLE) {
                TrollGuiScreen.openSettings(
                    module,
                    event.x() - bounds.x + inputOriginX,
                    event.y() - bounds.y + inputOriginY
                ).listenForBind()
            }
        } else if (setting is BoolSetting && button == InputConstants.MOUSE_BUTTON_LEFT) {
            setting.value = !setting.value
        } else if (setting is IntSetting || setting is DoubleSetting) {
            if (button == InputConstants.MOUSE_BUTTON_RIGHT) startEditing()
            else if (button == InputConstants.MOUSE_BUTTON_LEFT) {
                dragging = true
                dragStartX = event.x()
                updateNumber(event.x(), event.modifiers())
            }
        } else if (setting is EnumSetting<*> && button == InputConstants.MOUSE_BUTTON_LEFT) {
            dragging = true
            enumDragged = false
            dragStartX = event.x()
        } else if (setting is StringSetting && button == InputConstants.MOUSE_BUTTON_LEFT) {
            startEditing()
        } else if (setting is ColorSetting && button == InputConstants.MOUSE_BUTTON_RIGHT) {
            TrollGuiScreen.openColorPicker(
                setting,
                event.x() - bounds.x + inputOriginX,
                event.y() - bounds.y + inputOriginY
            )
        } else if (setting is ButtonSetting && button == InputConstants.MOUSE_BUTTON_LEFT) {
            setting.value.run()
        } else if (setting is StringListSetting && button == InputConstants.MOUSE_BUTTON_LEFT) {
            TrollGuiScreen.openStringListSettingPopup(setting)
        } else if (setting is RegistryListSetting<*> && button == InputConstants.MOUSE_BUTTON_LEFT) {
            TrollGuiScreen.openRegistryListSettingPopup(setting)
        }
        return true
    }

    fun mouseDragged(event: MouseButtonEvent): Boolean {
        if (!dragging || event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        val setting = this.setting
        if (setting is EnumSetting<*>) {
            enumDragged = enumDragged || abs(event.x() - dragStartX) > 2.0
            if (enumDragged) {
                val modeCount = modesOf(setting).size
                pendingEnumIndex = ((event.x() - bounds.x) / bounds.width * modeCount)
                    .toInt().coerceIn(0, modeCount - 1)
            }
        } else {
            updateNumber(event.x(), event.modifiers())
        }
        return true
    }

    fun mouseReleased(event: MouseButtonEvent) {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return
        pressed = false
        if (!dragging) return
        dragging = false
        val pending = pendingNumber
        if (pending != null) {
            pendingNumber = null
            applyNumber(pending)
        }
        val setting = this.setting
        if (setting is EnumSetting<*>) {
            val pendingIndex = pendingEnumIndex
            pendingEnumIndex = -1
            if (enumDragged) {
                if (pendingIndex >= 0) setMode(setting, pendingIndex)
            } else if (bounds.contains(event.x(), event.y())) {
                setMode(setting, (setting.modeIndex + 1) % modesOf(setting).size)
            }
        }
    }

    fun keyPressed(event: KeyEvent): Boolean {
        if (listening) {
            listening = false
            if (!event.isEscape) {
                setBind(
                    if (event.key() == InputConstants.KEY_BACKSPACE || event.key() == InputConstants.KEY_DELETE) KeybindUtils.NONE else event.key()
                )
            }
            return true
        }
        if (!isEditing()) return false
        val activeInput = input ?: return false
        if (event.isEscape || event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER) {
            finishEditing(!event.isEscape)
        } else {
            activeInput.keyPressed(event)
            previewStringInput()
        }
        return true
    }

    fun charTyped(event: CharacterEvent): Boolean {
        if (!isEditing()) return false
        val activeInput = input ?: return false
        activeInput.charTyped(event)
        previewStringInput()
        return true
    }

    fun captureMouseBind(event: MouseButtonEvent): Boolean {
        if (!listening) return false
        listening = false
        setBind(KeybindUtils.encodeMouseButton(event.button()))
        return true
    }

    fun listenForBind() {
        listening = true
    }

    fun cancelInput() {
        dragging = false
        pressed = false
        pendingEnumIndex = -1
        pendingNumber = null
    }

    fun resetInput() {
        listening = false
        dragging = false
        pressed = false
        pendingEnumIndex = -1
        pendingNumber = null
        finishEditing(true)
    }

    private fun isEditing(): Boolean {
        return input?.isFocused == true
    }

    private fun startEditing() {
        if (isEditing()) return
        val original = if (setting is StringSetting) setting.value else valueText()
        originalText = original
        val created = DropdownTextField(maxOf(256, original.length))
        created.text = original
        created.focus()
        input = created
    }

    private fun finishEditing(commit: Boolean) {
        if (!isEditing()) return
        val activeInput = input ?: return
        val text = activeInput.text
        activeInput.blur()
        val setting = this.setting
        if (setting?.isViaSupported() == false) return
        if (setting is StringSetting) {
            val next = if (commit) text else (originalText ?: text)
            if (setting.value != next) setting.value = next
        } else if (commit) {
            try {
                val value = text.toDouble()
                if (value.isFinite()) applyNumber((value).coerceIn(minimum(), maximum()))
            } catch (exception: NumberFormatException) {
                Constants.LOGGER.debug("Troll GUI 数值输入无效: {} = {}", setting?.name, text, exception)
            }
        }
    }

    private fun previewStringInput() {
        val setting = this.setting
        val activeInput = input ?: return
        if (setting is StringSetting && !setting.isApplyWhenRelease && setting.value != activeInput.text) {
            setting.value = activeInput.text
        }
    }

    private fun setBind(bind: Int) {
        if (setting?.isViaSupported() == false) return
        val module = this.module
        if (module != null) {
            module.keyBind = bind
        } else {
            val setting = this.setting
            if (setting is KeybindSetting) setting.value = bind
        }
    }

    private fun setMode(mode: EnumSetting<*>, index: Int) {
        if (!mode.isViaSupported()) return
        val next = modesOf(mode)[index]
        if (!mode.isModeSupportedUnchecked(next)) {
            PlatformNoticeScreen.showOption(mode, next)
        } else if (mode.value !== next) {
            mode.setMode(next.name)
        }
    }

    private fun numberValue(): Double {
        val pending = pendingNumber
        if (pending != null) return pending
        return (setting!!.value as Number).toDouble()
    }

    private fun formatNumber(value: Double): String {
        return if (value.isFinite()) BigDecimal.valueOf(value).stripTrailingZeros()
            .toPlainString() else value.toString()
    }

    private fun minimum(): Double {
        return when (val s = setting) {
            is IntSetting -> s.range.first.toDouble()
            is DoubleSetting -> s.range.start
            else -> 0.0
        }
    }

    private fun maximum(): Double {
        return when (val s = setting) {
            is IntSetting -> s.range.last.toDouble()
            is DoubleSetting -> s.range.endInclusive
            else -> 0.0
        }
    }

    private fun updateNumber(mouseX: Double, modifiers: Int) {
        val setting = this.setting
        var step = if (setting is IntSetting) setting.step.toDouble() else (setting as DoubleSetting).step
        var fraction = ((mouseX - bounds.x) / maxOf(1.0f, bounds.width).toDouble()).coerceIn(0.0, 1.0)
        if ((modifiers and InputConstants.MOD_ALT) != 0) {
            fraction =
                ((numberValue() - minimum() + (mouseX - dragStartX) * (maximum() - minimum()) / bounds.width * 0.1) / maxOf(
                    0.000001,
                    maximum() - minimum()
                )).coerceIn(0.0, 1.0)
            if (setting is DoubleSetting) step *= 0.1
        }
        dragStartX = mouseX
        var value = minimum() + (fraction * (maximum() - minimum()) / maxOf(0.000001, step)).roundToInt() * step
        value = (value).coerceIn(minimum(), maximum())
        if (setting.isApplyWhenRelease) pendingNumber = value else applyNumber(value)
    }

    private fun applyNumber(value: Double) {
        if (setting?.isViaSupported() == false) return
        val setting = this.setting
        if (setting is IntSetting && setting.value != (value).roundToInt()) {
            setting.value = (value).roundToInt()
        } else if (setting is DoubleSetting && setting.value.compareTo(value) != 0) {
            setting.value = value
        }
    }

    private fun target(): Float {
        if (action != null) {
            val module = this.module
            return when (action) {
                ModuleAction.TOGGLE -> if (module != null && module.isEnabled) 1.0f else 0.0f
                ModuleAction.BIND -> if (listening) 1.0f else 0.0f
                ModuleAction.HIDDEN -> if (module != null && module.isHidden) 1.0f else 0.0f
                ModuleAction.FAVORITE -> if (module != null && module.isFavorite) 1.0f else 0.0f
            }
        }
        return when (val s = setting) {
            is BoolSetting -> if (s.value) 1.0f else 0.0f
            is IntSetting -> ((numberValue() - minimum()) / maxOf(1.0, maximum() - minimum())).coerceIn(0.0, 1.0)
                .toFloat()

            is DoubleSetting -> ((numberValue() - minimum()) / maxOf(0.000001, maximum() - minimum())).coerceIn(
                0.0,
                1.0
            ).toFloat()

            is EnumSetting<*> ->
                (if (pendingEnumIndex >= 0) pendingEnumIndex else s.modeIndex) / maxOf(1, modesOf(s).size - 1).toFloat()

            is StringSetting -> if (isEditing()) 0.0f else 1.0f
            is ColorSetting -> 0.0f
            else -> 0.0f
        }
    }

    companion object {

        @Suppress("UNCHECKED_CAST")
        private fun modesOf(setting: EnumSetting<*>): Array<Enum<*>> {
            return setting.modes as Array<Enum<*>>
        }
    }

}
