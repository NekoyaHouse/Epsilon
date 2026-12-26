package com.github.epsilon.gui.theme

import com.github.epsilon.graphics.render2d.Render2DResources
import com.github.epsilon.kernel.state.getValue
import com.github.epsilon.kernel.state.mutableStateOf
import com.github.epsilon.kernel.state.setValue
import com.github.epsilon.modules.impl.ClientSetting
import com.github.epsilon.modules.impl.ClientSetting.ThemeMode
import com.github.epsilon.modules.impl.ClientSetting.ThemePreset
import java.awt.Color
import kotlin.math.roundToInt

object MD3Theme {

    internal var colors by mutableStateOf(MD3ColorScheme.create(ThemePreset.TonalSpot, ThemeMode.Dark))
        private set

    fun syncFromSettings() {
        val preset = ClientSetting.themePreset
        val mode = ClientSetting.themeMode
        val edits = ClientSetting.themeEdits
        applyTheme(preset, mode, if (edits.isEmpty()) emptyMap() else edits[ThemeKey(preset, mode)].orEmpty())
    }

    @Synchronized
    internal fun applyTheme(preset: ThemePreset, mode: ThemeMode, overrides: RoleColors = emptyMap()) {
        val current = colors
        val base =
            if (current.preset == preset && current.mode == mode) current else MD3ColorScheme.create(preset, mode)
        val next = base.withOverrides(overrides)
        if (next === current) return
        colors = next
        Render2DResources.invalidate()
    }

    fun isLightTheme() = colors.mode == ThemeMode.Light

    val PRIMARY get() = colors[ThemeRole.PRIMARY]
    val ON_PRIMARY get() = colors[ThemeRole.ON_PRIMARY]
    val PRIMARY_CONTAINER get() = colors[ThemeRole.PRIMARY_CONTAINER]
    val ON_PRIMARY_CONTAINER get() = colors[ThemeRole.ON_PRIMARY_CONTAINER]
    val SECONDARY get() = colors[ThemeRole.SECONDARY]
    val ON_SECONDARY get() = colors[ThemeRole.ON_SECONDARY]
    val SECONDARY_CONTAINER get() = colors[ThemeRole.SECONDARY_CONTAINER]
    val ON_SECONDARY_CONTAINER get() = colors[ThemeRole.ON_SECONDARY_CONTAINER]
    val TERTIARY get() = colors[ThemeRole.TERTIARY]
    val ON_TERTIARY get() = colors[ThemeRole.ON_TERTIARY]
    val TERTIARY_CONTAINER get() = colors[ThemeRole.TERTIARY_CONTAINER]
    val ON_TERTIARY_CONTAINER get() = colors[ThemeRole.ON_TERTIARY_CONTAINER]
    val ERROR get() = colors[ThemeRole.ERROR]
    val ON_ERROR get() = colors[ThemeRole.ON_ERROR]
    val ERROR_CONTAINER get() = colors[ThemeRole.ERROR_CONTAINER]
    val ON_ERROR_CONTAINER get() = colors[ThemeRole.ON_ERROR_CONTAINER]
    val SUCCESS get() = colors[ThemeRole.SUCCESS]

    val SURFACE get() = colors[ThemeRole.SURFACE]
    val SURFACE_DIM get() = colors[ThemeRole.SURFACE_DIM]
    val SURFACE_BRIGHT get() = colors[ThemeRole.SURFACE_BRIGHT]
    val SURFACE_CONTAINER_LOWEST get() = colors[ThemeRole.SURFACE_CONTAINER_LOWEST]
    val SURFACE_CONTAINER_LOW get() = colors[ThemeRole.SURFACE_CONTAINER_LOW]
    val SURFACE_CONTAINER get() = colors[ThemeRole.SURFACE_CONTAINER]
    val SURFACE_CONTAINER_HIGH get() = colors[ThemeRole.SURFACE_CONTAINER_HIGH]
    val SURFACE_CONTAINER_HIGHEST get() = colors[ThemeRole.SURFACE_CONTAINER_HIGHEST]
    val ON_SURFACE get() = colors[ThemeRole.ON_SURFACE]
    val ON_SURFACE_VARIANT get() = colors[ThemeRole.ON_SURFACE_VARIANT]
    val INVERSE_SURFACE get() = colors[ThemeRole.INVERSE_SURFACE]
    val INVERSE_ON_SURFACE get() = colors[ThemeRole.INVERSE_ON_SURFACE]
    val OUTLINE get() = colors[ThemeRole.OUTLINE]
    val OUTLINE_VARIANT get() = colors[ThemeRole.OUTLINE_VARIANT]
    val SCRIM get() = colors[ThemeRole.SCRIM]
    val SHADOW get() = colors[ThemeRole.SHADOW]

    val WINDOW_SURFACE get() = colors[ThemeRole.WINDOW_SURFACE]
    val TEXT_PRIMARY get() = ON_SURFACE
    val TEXT_SECONDARY get() = ON_SURFACE_VARIANT
    val TEXT_MUTED get() = colors[ThemeRole.TEXT_MUTED]
    val OUTLINE_SOFT get() = OUTLINE_VARIANT

    const val PANEL_RADIUS = 16
    const val SECTION_RADIUS = 12
    const val CARD_RADIUS = 8
    const val CHIP_RADIUS = 999
    const val PANEL_SHADOW_BLUR = 24.0f
    const val PANEL_SHADOW_ALPHA = 96
    const val POPUP_SHADOW_BLUR = 14.0f
    const val POPUP_SHADOW_ALPHA = 112
    const val FLOATING_LABEL_SHADOW_BLUR = 12.0f
    const val FLOATING_LABEL_SHADOW_ALPHA = 96

    const val OUTER_PADDING = 5.0f
    const val SECTION_GAP = 3.0f
    const val INNER_PADDING = 5.0f
    const val ROW_GAP = 3.0f
    const val PANEL_TITLE_INSET = 6.0f
    const val PANEL_VIEWPORT_INSET = 3.0f
    const val ROW_CONTENT_INSET = 5.0f
    const val ROW_TRAILING_INSET = 5.0f
    const val RAIL_COLLAPSED_WIDTH = 42.0f
    const val RAIL_EXPANDED_WIDTH = 120.0f
    const val CONTROL_HEIGHT = 18.0f
    const val CONTROL_RADIUS = 8.0f
    const val COMPACT_CHIP_HEIGHT = 16.0f

    /** [M3 Switch](https://m3.material.io/components/switch/specs) 在游戏界面中按 1:2 换算。 */
    const val SWITCH_WIDTH = 26.0f
    const val SWITCH_HEIGHT = 16.0f
    const val SWITCH_HANDLE_SIZE_OFF = 8.0f
    const val SWITCH_HANDLE_SIZE_ON = 12.0f
    internal const val SWITCH_HANDLE_SIZE_PRESSED = 14.0f
    const val SWITCH_HANDLE_INSET_OFF = 4.0f
    const val SWITCH_HANDLE_INSET_ON = 2.0f
    const val SWITCH_STATE_LAYER_SIZE = 20.0f

    const val HOVER_OPACITY = 0.08f
    const val PRESSED_OPACITY = 0.10f

    fun withAlpha(color: Color, alpha: Int): Color {
        val a = alpha.coerceIn(0, 255)
        return if (color.alpha == a) color else Color(color.red, color.green, color.blue, a)
    }

    fun lerp(start: Color, end: Color, delta: Float): Color {
        if (delta <= 0f || delta.isNaN() || start === end) return start
        if (delta >= 1f) return end
        fun channel(a: Int, b: Int) = (a + (b - a) * delta).roundToInt()
        return Color(
            channel(start.red, end.red), channel(start.green, end.green),
            channel(start.blue, end.blue), channel(start.alpha, end.alpha),
        )
    }

    fun stateLayer(color: Color, progress: Float, maxAlpha: Int): Color =
        withAlpha(color, (progress.coerceIn(0f, 1f) * maxAlpha.coerceIn(0, 255)).toInt())

    fun hoverLayer(color: Color, progress: Float): Color =
        stateLayer(color, progress, (255 * HOVER_OPACITY).roundToInt())

    /** 手动指定阴影后使用自定义透明度，再叠加入场进度。其余情况保留组件原有的阴影强度。 */
    internal fun shadow(defaultAlpha: Int, progress: Float = 1f): Color =
        stateLayer(SHADOW, progress, colors.overrides[ThemeRole.SHADOW]?.alpha ?: defaultAlpha)

    /** 遮罩角色本身默认为不透明色，组件决定遮盖背景的比例。 */
    internal fun scrim(alpha: Int, progress: Float = 1f): Color =
        stateLayer(SCRIM, progress, (SCRIM.alpha * alpha / 255f).roundToInt())

    fun hoverSurface(base: Color, content: Color, progress: Float): Color =
        lerp(base, content, progress.coerceIn(0f, 1f) * HOVER_OPACITY)

    fun rowSurface(hoverProgress: Float) = hoverSurface(SURFACE_CONTAINER, ON_SURFACE, hoverProgress)

    fun controlOutline(hoverProgress: Float) = lerp(OUTLINE_VARIANT, OUTLINE, hoverProgress)

    fun filledFieldSurface(focused: Boolean, hoverProgress: Float): Color =
        if (focused) SURFACE_CONTAINER_HIGHEST else hoverSurface(SURFACE_CONTAINER_HIGHEST, ON_SURFACE, hoverProgress)

    @Suppress("UNUSED_PARAMETER")
    fun filledFieldContent(focused: Boolean) = ON_SURFACE

    fun filledFieldCaret(focused: Boolean) = if (focused) PRIMARY else ON_SURFACE

    fun filledFieldIndicator(focused: Boolean, hoverProgress: Float): Color =
        if (focused) PRIMARY else lerp(ON_SURFACE_VARIANT, ON_SURFACE, hoverProgress)

    fun segmentedControlSurface() = SURFACE_CONTAINER_HIGH
    fun segmentedControlIndicator() = SECONDARY_CONTAINER
    fun segmentedControlActiveLabel() = ON_SECONDARY_CONTAINER
    fun segmentedControlInactiveLabel() = ON_SURFACE

    fun switchTrack(toggleProgress: Float) = lerp(SURFACE_CONTAINER_HIGHEST, PRIMARY, toggleProgress)

    fun switchHoverLayer(toggleProgress: Float, hoverProgress: Float) =
        switchStateLayer(toggleProgress, hoverProgress, 0f)

    internal fun switchStateLayer(toggleProgress: Float, hoverProgress: Float, pressProgress: Float): Color {
        val opacity = maxOf(hoverProgress * HOVER_OPACITY, pressProgress * PRESSED_OPACITY)
        return stateLayer(lerp(ON_SURFACE, PRIMARY, toggleProgress), opacity, 255)
    }

    fun switchKnob(toggleProgress: Float) = switchKnob(toggleProgress, 0f)

    fun switchKnob(toggleProgress: Float, hoverProgress: Float): Color = lerp(
        lerp(OUTLINE, ON_SURFACE_VARIANT, hoverProgress),
        lerp(ON_PRIMARY, PRIMARY_CONTAINER, hoverProgress),
        toggleProgress,
    )

    fun switchTrackOutline(toggleProgress: Float, hoverProgress: Float): Color {
        val outline = hoverSurface(OUTLINE, ON_SURFACE, hoverProgress)
        return stateLayer(outline, 1f - toggleProgress, 255)
    }

    fun switchTrackOutlineWidth(toggleProgress: Float) = if (toggleProgress >= 1f) 0f else 1f

}
