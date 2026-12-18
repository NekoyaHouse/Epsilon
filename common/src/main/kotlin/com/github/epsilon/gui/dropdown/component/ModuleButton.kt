package com.github.epsilon.gui.dropdown.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.graphics.text.IconChars
import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.gui.dropdown.DropdownScreen
import com.github.epsilon.gui.dropdown.DropdownTheme
import com.github.epsilon.gui.dropdown.ReisaDropdownCompanion
import com.github.epsilon.gui.dropdown.widget.*
import com.github.epsilon.gui.lib.*
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.lib.scene.LayerOffset
import com.github.epsilon.gui.lib.state.LuminAnimatable as Animation
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.kernel.render.animation.Easing
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.Setting
import com.github.epsilon.settings.impl.*
import com.mojang.blaze3d.platform.InputConstants
import java.awt.Color
import java.util.*

class ModuleButton(val module: Module) : Component() {

    private val sectionRenderer: SettingSectionRenderer

    private val expandAnim: Animation = Animation(Easing.EASE_IN_OUT_CUBIC, DropdownTheme.ANIM_EXPAND)
    private val toggleAnim: Animation = Animation(Easing.EASE_OUT_CUBIC, DropdownTheme.ANIM_TOGGLE)
    private val hoverAnim: Animation = Animation(Easing.EASE_OUT_CUBIC, DropdownTheme.ANIM_HOVER)
    private val keybindHoverAnim: Animation = Animation(Easing.EASE_OUT_CUBIC, DropdownTheme.ANIM_HOVER)
    private val favoriteAnim: Animation = Animation(Easing.EASE_OUT_CUBIC, DropdownTheme.ANIM_HOVER)
    private val favoriteRevealAnim: Animation = Animation(Easing.EASE_OUT_CUBIC, DropdownTheme.ANIM_HOVER)
    private val favoriteHoverAnim: Animation = Animation(Easing.EASE_OUT_CUBIC, DropdownTheme.ANIM_HOVER)
    private var expanded by mutableStateOf(false)
    private var listeningKeybind by mutableStateOf(false)
    private var cachedHeightFrameId = Int.MIN_VALUE

    // 帧内缓存也必须可观察，否则列表重放时无法感知测量结果变化。
    private var cachedHeight by mutableStateOf(0.0f)

    init {
        val ownerKey = "module:" + module.name.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "_")
        sectionRenderer = SettingSectionRenderer.create(ownerKey, module.settings) { setting -> createWidget(setting) }
        val initialFavorite = if (module.isFavorite) 1.0f else 0.0f
        favoriteAnim.startValue = initialFavorite
        favoriteRevealAnim.startValue = initialFavorite
        favoriteHoverAnim.startValue = 0.0f
    }

    override fun inputHeight(): Float = DropdownTheme.MODULE_HEIGHT
    private fun blurInput() {
        listeningKeybind = false
    }

    override fun getHeight(): Float {
        return computeHeight()
    }

    fun getHeightForFrame(frameId: Int): Float {
        if (frameId == Int.MIN_VALUE) {
            return computeHeight()
        }
        if (cachedHeightFrameId != frameId) {
            cachedHeight = computeHeight()
            cachedHeightFrameId = frameId
        }
        return cachedHeight
    }

    private fun computeHeight(): Float {
        expandAnim.run(if (expanded) 1.0f else 0.0f)
        val progress = expandAnim.value
        // 完全折叠时设置不影响高度；仍观察展开状态与进度，动画开始后恢复测量。
        if (progress == 0.0f) return DropdownTheme.MODULE_HEIGHT
        val settingsHeight = computeSettingsHeight()
        return DropdownTheme.MODULE_HEIGHT + settingsHeight * progress
    }

    private fun computeSettingsHeight(): Float {
        if (sectionRenderer.isEmpty()) {
            return 0.0f
        }
        return DropdownTheme.SETTING_GAP + sectionRenderer.height()
    }

    @Composable
    override fun ComposeScope.draw(mouseX: Int, mouseY: Int) {
        InputRegion(
            key = this@ModuleButton, bounds = UiRect(0f, 0f, width, inputHeight()), screenCoordinates = false,
            onPress = { event, _ -> press(event.x(), event.y(), event.button()) },
            onPreviewPress = { event, _ -> previewMouseClicked(event.button()) },
            onRelease = { mouseReleased(it.x(), it.y(), it.button()) },
            onKey = { keyPressed(it.key(), it.keycode(), it.modifiers()) },
            onText = { charTyped(it.codepointAsString()) },
            onBlur = ::blurInput,
        )
        expandAnim.run(if (expanded) 1.0f else 0.0f)
        toggleAnim.run(if (module.isEnabled) 1.0f else 0.0f)
        val headerHovered = isHovered(mouseX.toDouble(), mouseY.toDouble(), x, y, width, DropdownTheme.MODULE_HEIGHT)
        hoverAnim.run(if (headerHovered) 1.0f else 0.0f)
        favoriteAnim.run(if (module.isFavorite) 1.0f else 0.0f)
        favoriteRevealAnim.run(if (module.isFavorite || headerHovered) 1.0f else 0.0f)

        Layer(ROW_BACKGROUND) {
            Paint({
                MD3Theme.lerp(
                    DropdownTheme.moduleDisabled(hoverAnim.value),
                    DropdownTheme.moduleEnabled(hoverAnim.value),
                    toggleAnim.value
                )
            }) {
                Rect(2.0f, 0.0f, width - 4.0f, DropdownTheme.MODULE_HEIGHT, Color.WHITE)
            }
            Rect(3.0f, DropdownTheme.MODULE_HEIGHT - 0.5f, width - 6.0f, 0.5f, DropdownTheme.moduleDivider())
        }

        val textY = (DropdownTheme.MODULE_HEIGHT - metrics.textHeight(DropdownTheme.MODULE_TEXT_SCALE)) * 0.5f
        val leftX = DropdownTheme.MODULE_PADDING_X + favoriteRevealAnim.value * FAVORITE_NAME_SHIFT
        Layer(ROW_NAME) {
            Paint({
                MD3Theme.lerp(
                    DropdownTheme.moduleTextDisabled(hoverAnim.value),
                    DropdownTheme.moduleTextEnabled(),
                    toggleAnim.value
                )
            }) {
                Text(module.translatedName, leftX, textY, DropdownTheme.MODULE_TEXT_SCALE, Color.WHITE)
            }
        }

        key("favorite") { drawFavoriteButton(mouseX, mouseY) }
        key("keybind") { drawKeybindButton(mouseX, mouseY, toggleAnim.value) }
        key("hidden") { drawHiddenButton(mouseX, mouseY) }

        val expand = expandAnim.value

        if (expand > 0.5f) {
            sectionRenderer.draw(
                this, mouseX, mouseY,
                0.0f, DropdownTheme.MODULE_HEIGHT + DropdownTheme.SETTING_GAP, width
            )
        }
    }

    @Composable
    private fun ComposeScope.drawKeybindButton(
        mouseX: Int,
        mouseY: Int,
        toggle: Float
    ) {
        val btnW = DropdownTheme.KEYBIND_WIDTH
        val btnH = DropdownTheme.KEYBIND_HEIGHT
        val btnX = width - DropdownTheme.MODULE_PADDING_X - btnW
        val btnY = (DropdownTheme.MODULE_HEIGHT - btnH) * 0.5f
        val radius = DropdownTheme.KEYBIND_RADIUS
        val btnHovered = isHovered(mouseX.toDouble(), mouseY.toDouble(), absoluteX(btnX), absoluteY(btnY), btnW, btnH)
        keybindHoverAnim.run(if (btnHovered) 1.0f else 0.0f)
        val kbHover = keybindHoverAnim.value

        val keyText = if (listeningKeybind) "..." else formatCompactKeybind(module.keyBind)
        val textScale = if (keyText.length >= 3) 4.9f else 5.5f
        val textW = metrics.textWidth(keyText, textScale)
        val textH = metrics.textHeight(textScale)

        val surface: Color
        val outline: Color
        val text = DropdownTheme.keybindText(true)
        if (listeningKeybind) {
            surface = DropdownTheme.keybindSurface(true)
            outline = MD3Theme.withAlpha(MD3Theme.PRIMARY, 200)
        } else {
            val idleSurface = MD3Theme.SECONDARY_CONTAINER
            val activeSurface = MD3Theme.PRIMARY
            surface =
                MD3Theme.lerp(MD3Theme.lerp(idleSurface, activeSurface, toggle), MD3Theme.TEXT_PRIMARY, kbHover * 0.08f)
            var outline2 = MD3Theme.lerp(
                MD3Theme.withAlpha(MD3Theme.SECONDARY, 220),
                MD3Theme.withAlpha(MD3Theme.ON_PRIMARY_CONTAINER, 235),
                toggle
            )
            outline2 = MD3Theme.lerp(outline2, MD3Theme.withAlpha(MD3Theme.TEXT_PRIMARY, 245), kbHover * 0.5f)
            outline = outline2
        }

        Layer(ROW_BUTTON_SURFACE) {
            RoundRect(btnX, btnY, btnW, btnH, radius, surface)
            Outline(btnX, btnY, btnW, btnH, radius, 0.8f, outline)
        }

        val textX = btnX + (btnW - textW) * 0.5f
        val textY = btnY + (btnH - textH) * 0.5f - 0.5f
        Layer(KEYBIND_LABEL) {
            Text(keyText, textX, textY, textScale, text)
        }
        if (module.bindMode == Module.BindMode.Hold && !listeningKeybind) {
            Layer(ROW_BACKGROUND) {
                Rect(textX, textY + textH + 0.5f, textW, 0.75f, text)
            }
        }
    }

    private fun formatCompactKeybind(keyCode: Int): String {
        if (keyCode == KeybindUtils.NONE) return "NONE"
        if (KeybindUtils.isMouseButton(keyCode)) return "M" + (KeybindUtils.decodeMouseButton(keyCode) + 1)
        val label = KeybindUtils.format(keyCode).trim()
        if (label.isEmpty()) return "?"

        val parts = label.split(Regex("[^A-Za-z0-9]+"))
        val initials = StringBuilder()
        for (part in parts) {
            if (part.isNotEmpty() && Character.isLetterOrDigit(part[0])) {
                initials.append(Character.toUpperCase(part[0]))
            }
            if (initials.length == 3) break
        }
        if (initials.length >= 2) return initials.toString()

        val compact = label.replace(Regex("[^A-Za-z0-9]"), "").uppercase(Locale.ROOT)
        if (compact.isNotEmpty()) return if (compact.length > 3) compact.substring(0, 3) else compact
        return if (label.length > 3) label.substring(0, 3) else label
    }

    private fun isKeybindButtonHovered(mouseX: Double, mouseY: Double): Boolean {
        val btnX = width - DropdownTheme.MODULE_PADDING_X - DropdownTheme.KEYBIND_WIDTH
        val btnY = (DropdownTheme.MODULE_HEIGHT - DropdownTheme.KEYBIND_HEIGHT) * 0.5f
        return isHovered(
            mouseX, mouseY, absoluteX(btnX), absoluteY(btnY),
            DropdownTheme.KEYBIND_WIDTH, DropdownTheme.KEYBIND_HEIGHT
        )
    }

    @Composable
    private fun ComposeScope.drawHiddenButton(mouseX: Int, mouseY: Int) {
        val btnW = 18.0f
        val btnH = DropdownTheme.KEYBIND_HEIGHT
        val btnX = width - DropdownTheme.MODULE_PADDING_X - DropdownTheme.KEYBIND_WIDTH - 4.0f - btnW
        val btnY = (DropdownTheme.MODULE_HEIGHT - btnH) / 2.0f
        val hovered = isHovered(mouseX.toDouble(), mouseY.toDouble(), absoluteX(btnX), absoluteY(btnY), btnW, btnH)
        if (!module.isHidden) {
            Layer(ROW_BUTTON_SURFACE) {
                RoundRect(
                    btnX, btnY, btnW, btnH, DropdownTheme.KEYBIND_RADIUS,
                    MD3Theme.lerp(MD3Theme.SECONDARY_CONTAINER, MD3Theme.SECONDARY, if (hovered) 0.12f else 0.0f)
                )
            }
            val icon = IconChars.VISIBILITY
            val scale = 6.8f
            val iconW = metrics.textWidth(icon, scale, StaticFontLoader.ICONS)
            val iconH = metrics.textHeight(scale, StaticFontLoader.ICONS)
            Layer(ROW_ICON) {
                Text(
                    icon, btnX + (btnW - iconW) / 2.0f, btnY + (btnH - iconH) / 2.0f, scale,
                    MD3Theme.ON_SECONDARY_CONTAINER, StaticFontLoader.ICONS
                )
            }
        }
        if (hovered) {
            val hint = if (module.isHidden) {
                EpsilonTranslations.Module.HIDDEN.getTranslatedName()
            } else {
                EpsilonTranslations.Module.VISIBLE.getTranslatedName()
            }
            val hintScale = 4.5f
            val hintW = metrics.textWidth(hint, hintScale)
            val hintX = (btnX + (btnW - hintW) * 0.5f).coerceIn(2.0f, width - hintW - 2.0f)
            Text(hint, hintX, DropdownTheme.MODULE_HEIGHT + 1.0f, hintScale, MD3Theme.TEXT_MUTED)
        }
    }

    @Composable
    private fun ComposeScope.drawFavoriteButton(mouseX: Int, mouseY: Int) {
        val btnX = FAVORITE_BUTTON_X
        val btnSize = FAVORITE_BUTTON_SIZE
        val btnY = (DropdownTheme.MODULE_HEIGHT - btnSize) * 0.5f
        val hovered = isFavoriteButtonHovered(mouseX.toDouble(), mouseY.toDouble())
        favoriteHoverAnim.run(if (hovered) 1.0f else 0.0f)
        val reveal = favoriteRevealAnim.value
        if (reveal <= 0.01f) return

        val fav = favoriteAnim.value
        val favHover = favoriteHoverAnim.value
        val slideOffset = (1.0f - reveal) * 4.0f
        val drawX = btnX - slideOffset

        if (favHover > 0.01f) {
            Layer(ROW_ICON) {
                RoundRect(
                    drawX, btnY, btnSize, btnSize, 4.0f,
                    MD3Theme.stateLayer(MD3Theme.TERTIARY, favHover * reveal, 42)
                )
            }
        }

        val icon = IconChars.STAR
        val scale = 7.1f + favHover * 0.5f
        val iconW = metrics.textWidth(icon, scale, StaticFontLoader.ICONS)
        val iconH = metrics.textHeight(scale, StaticFontLoader.ICONS)
        val unfavoritedColor = MD3Theme.lerp(
            MD3Theme.lerp(MD3Theme.TEXT_MUTED, MD3Theme.ON_PRIMARY_CONTAINER, toggleAnim.value * 0.45f),
            MD3Theme.TERTIARY,
            favHover * 0.65f
        )
        val baseColor = MD3Theme.lerp(unfavoritedColor, MD3Theme.TERTIARY, fav)
        val alphaFactor = reveal * (0.55f + 0.45f * maxOf(fav, favHover))
        val iconColor = MD3Theme.withAlpha(baseColor, (baseColor.alpha * alphaFactor).toInt())

        Layer(ROW_ICON) {
            Text(
                icon,
                drawX + (btnSize - iconW) * 0.5f,
                btnY + (btnSize - iconH) * 0.5f,
                scale,
                iconColor,
                StaticFontLoader.ICONS
            )
        }

        if (hovered) {
            val hint = if (module.isFavorite) {
                EpsilonTranslations.Module.FAVORITED.getTranslatedName()
            } else {
                EpsilonTranslations.Module.FAVORITE.getTranslatedName()
            }
            val hintScale = 4.5f
            val hintW = metrics.textWidth(hint, hintScale)
            val hintX = (btnX + (btnSize - hintW) * 0.5f).coerceIn(2.0f, width - hintW - 2.0f)
            Text(hint, hintX, DropdownTheme.MODULE_HEIGHT + 1.0f, hintScale, MD3Theme.TEXT_MUTED)
        }
    }

    private fun isFavoriteButtonHovered(mouseX: Double, mouseY: Double): Boolean {
        return isHovered(
            mouseX, mouseY,
            absoluteX(FAVORITE_BUTTON_X - 1.0f),
            absoluteY(1.0f),
            FAVORITE_BUTTON_SIZE + 2.0f,
            DropdownTheme.MODULE_HEIGHT - 2.0f
        )
    }

    private fun isHiddenButtonHovered(mouseX: Double, mouseY: Double): Boolean {
        val btnW = 18.0f
        val btnH = DropdownTheme.KEYBIND_HEIGHT
        val btnX = width - DropdownTheme.MODULE_PADDING_X - DropdownTheme.KEYBIND_WIDTH - 4.0f - btnW
        val btnY = (DropdownTheme.MODULE_HEIGHT - btnH) * 0.5f
        return isHovered(mouseX, mouseY, absoluteX(btnX), absoluteY(btnY), btnW, btnH)
    }

    private fun press(mouseX: Double, mouseY: Double, button: Int): Boolean {
        if (listeningKeybind) {
            module.keyBind = KeybindUtils.encodeMouseButton(button)
            listeningKeybind = false
            DropdownScreen.react(ReisaDropdownCompanion.Action.CONFIRM)
            return true
        }

        if (isHovered(mouseX, mouseY, x, y, width, DropdownTheme.MODULE_HEIGHT)) {
            if (button == InputConstants.MOUSE_BUTTON_LEFT && isFavoriteButtonHovered(mouseX, mouseY)) {
                module.isFavorite = !module.isFavorite
                DropdownScreen.react(
                    if (module.isFavorite) ReisaDropdownCompanion.Action.CONFIRM else ReisaDropdownCompanion.Action.BUTTON_ACTION
                )
                return true
            }
            if (isHiddenButtonHovered(mouseX, mouseY)) {
                module.isHidden = !module.isHidden
                DropdownScreen.react(ReisaDropdownCompanion.Action.MODULE_HIDDEN)
                return true
            }
            if (isKeybindButtonHovered(mouseX, mouseY)) {
                if (button == InputConstants.MOUSE_BUTTON_LEFT) {
                    listeningKeybind = true
                    DropdownScreen.react(ReisaDropdownCompanion.Action.KEY_BIND)
                    return true
                }
                if (button == InputConstants.MOUSE_BUTTON_MIDDLE) {
                    module.bindMode = if (module.bindMode == Module.BindMode.Toggle) {
                        Module.BindMode.Hold
                    } else {
                        Module.BindMode.Toggle
                    }
                    DropdownScreen.react(ReisaDropdownCompanion.Action.KEY_BIND)
                    return true
                }
            }
            if (button == InputConstants.MOUSE_BUTTON_LEFT) {
                module.toggle()
                DropdownScreen.react(
                    if (module.isEnabled) ReisaDropdownCompanion.Action.TOGGLE_ON else ReisaDropdownCompanion.Action.TOGGLE_OFF
                )
                return true
            }
            if (button == InputConstants.MOUSE_BUTTON_RIGHT) {
                if (sectionRenderer.isEmpty()) {
                    return true
                }
                expanded = !expanded
                DropdownScreen.react(
                    if (expanded) ReisaDropdownCompanion.Action.PANEL_OPEN else ReisaDropdownCompanion.Action.PANEL_CLOSE
                )
                return true
            }
        }

        return false
    }

    private fun previewMouseClicked(button: Int): Boolean {
        if (!listeningKeybind) return false
        module.keyBind = KeybindUtils.encodeMouseButton(button)
        listeningKeybind = false
        DropdownScreen.react(ReisaDropdownCompanion.Action.CONFIRM)
        return true
    }

    private fun mouseReleased(mouseX: Double, mouseY: Double, button: Int): Boolean {
        return false
    }

    private fun keyPressed(keyCode: Int, scanCode: Int, modifiers: Int): Boolean {
        if (listeningKeybind) {
            module.keyBind = if (keyCode == InputConstants.KEY_ESCAPE || keyCode == InputConstants.KEY_BACKSPACE) {
                KeybindUtils.NONE
            } else {
                keyCode
            }
            listeningKeybind = false
            DropdownScreen.react(
                if (keyCode == InputConstants.KEY_ESCAPE) ReisaDropdownCompanion.Action.CANCEL else ReisaDropdownCompanion.Action.CONFIRM
            )
            return true
        }

        return false
    }

    private fun charTyped(typedText: String): Boolean {
        return false
    }

    val isExpanded: Boolean
        get() = expanded


    private companion object {

        // 旧调度器先圆角/描边、后矩形、最后文字；行背景压暗按钮的效果须显式保留。
        // 偏移保持在 Dropdown 每次提交预留的 10 层内，不能跨过相邻面板。
        val ROW_BUTTON_SURFACE = LayerOffset(-3)
        val ROW_BACKGROUND = LayerOffset(-2)
        val ROW_NAME = LayerOffset(-1)
        val KEYBIND_LABEL = LayerOffset(-1)
        val ROW_ICON = LayerOffset(-1)

        private const val FAVORITE_BUTTON_X = 4.0f
        private const val FAVORITE_BUTTON_SIZE = 13.0f
        private const val FAVORITE_NAME_SHIFT = 11.0f

        private fun createWidget(setting: Setting<*>): SettingWidget<*>? {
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
