package com.github.epsilon.gui.panel.component

import androidx.compose.runtime.Composable
import com.github.epsilon.graphics.text.IconChars
import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.gui.lib.*
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.lib.scene.LayerOffset
import com.github.epsilon.gui.lib.state.luminFrameTime
import com.github.epsilon.gui.panel.adapter.ModuleViewModel
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.modules.Module

/**
 * 模块列表中的单行展示组件。
 *
 * 一行通常包含模块名称、副标题、快捷键提示以及启用开关。
 * 该类只保存命中区域与视图模型，绘制入口是 [ModuleRow] 扩展函数。
 */
class ModuleRow(private val module: Module, private val rowBounds: UiRect) {

    private val moduleView: ModuleViewModel get() = ModuleViewModel.from(module)

    private val toggleArea: UiRect = PanelElements.switchBounds(rowBounds)

    private val favoriteArea: UiRect = UiRect(
        rowBounds.x + FAVORITE_INSET_X,
        rowBounds.y + (rowBounds.height - FAVORITE_BUTTON_SIZE) * 0.5f,
        FAVORITE_BUTTON_SIZE,
        FAVORITE_BUTTON_SIZE
    )

    /**
     * 返回该行对应的模块视图模型。
     */
    fun getModule(): ModuleViewModel = moduleView

    /**
     * 返回整行的命中区域。
     */
    fun getBounds(): UiRect = rowBounds

    /**
     * 返回行内开关控件的命中区域。
     */
    fun getToggleBounds(): UiRect = toggleArea

    /**
     * 返回行内收藏按钮的命中区域。
     */
    fun getFavoriteBounds(): UiRect = favoriteArea

    /**
     * 把开关区域转换成相对当前作用域原点的局部坐标。
     */
    internal fun localToggleBounds(origin: UiRect): UiRect = toggleArea.relativeTo(origin)

    /**
     * 把收藏按钮区域转换成相对当前作用域原点的局部坐标。
     */
    internal fun localFavoriteBounds(origin: UiRect): UiRect = favoriteArea.relativeTo(origin)

    /**
     * 判断快捷键文本是否溢出，需要跑马灯。
     */
    fun hasOverflowingKeybind(metrics: UiTextMetrics): Boolean {
        val keyFontSize = 6.4f
        val keyWidth = metrics.textWidth(formatKeybind(moduleView.module.keyBind), keyFontSize)
        return keyWidth > KEYBIND_CLIP_WIDTH + 0.5f
    }

    internal fun keybindText(): String = formatKeybind(moduleView.module.keyBind)

    internal fun viewModel(): ModuleViewModel = moduleView

    private fun formatKeybind(keyCode: Int): String = KeybindUtils.format(keyCode).uppercase()

    companion object {

        const val HEIGHT: Float = 34.0f

        const val KEYBIND_CLIP_WIDTH: Float = 40.0f

        const val KEYBIND_TOGGLE_GAP: Float = 8.0f

        const val FAVORITE_INSET_X: Float = 5.0f

        const val FAVORITE_BUTTON_SIZE: Float = 16.0f

        const val FAVORITE_NAME_SHIFT: Float = 14.0f

        internal fun marqueePhase(): Float {
            val period = 5000L
            val pause = 800L
            val t = (luminFrameTime("marquee") / 1_000_000L) % period
            val travel = (period - pause * 2L) / 2L
            if (t < pause) {
                return 0.0f
            }
            if (t < pause + travel) {
                return (t - pause) / travel.toFloat()
            }
            if (t < pause + travel + pause) {
                return 1.0f
            }
            return 1.0f - (t - pause - travel - pause) / travel.toFloat()
        }

    }
}

/**
 * 绘制一行模块。
 *
 * 坐标是相对当前作用域局部的（调用方用 [com.github.epsilon.gui.lib.Positioned] 把行矩形推入），
 * 因此这里只依赖 [ComposeScope.width] / [ComposeScope.height] 与 [ComposeScope.metrics]。
 */
@Composable
fun ComposeScope.ModuleRow(
    row: ModuleRow,
    hover: Float,
    selected: Float,
    toggle: Float,
    toggleHover: Float,
    favorite: Float,
    favoriteReveal: Float,
    favoriteHover: Float,
) {
    val moduleView = row.viewModel()
    val titleFontSize = 7.4f
    val subFontSize = 6.4f
    val keyFontSize = 6.4f
    val titleHeight = metrics.textHeight(titleFontSize)
    val subHeight = metrics.textHeight(subFontSize)
    val keyHeight = metrics.textHeight(keyFontSize)
    val lineGap = 2.0f
    val totalTextHeight = titleHeight + lineGap + subHeight
    val titleY = (height - totalTextHeight) / 2.0f
    val subY = titleY + titleHeight + lineGap
    val keyY = (height - keyHeight) / 2.0f
    val titleColor = MD3Theme.lerp(MD3Theme.TEXT_PRIMARY, MD3Theme.ON_PRIMARY_CONTAINER, selected)
    val subColor = MD3Theme.lerp(
        MD3Theme.TEXT_SECONDARY,
        MD3Theme.withAlpha(MD3Theme.ON_PRIMARY_CONTAINER, 180),
        selected
    )
    val keyColor = if (MD3Theme.isLightTheme()) MD3Theme.TEXT_SECONDARY else MD3Theme.TEXT_MUTED
    val keybindText = row.keybindText()
    val keyWidth = metrics.textWidth(keybindText, keyFontSize)
    val localToggleBounds = row.localToggleBounds(origin)
    val clipRight = localToggleBounds.x - ModuleRow.KEYBIND_TOGGLE_GAP
    val clipWidth = minOf(keyWidth, ModuleRow.KEYBIND_CLIP_WIDTH)
    val clipX = clipRight - clipWidth
    val keybindClip = UiRect(clipX, keyY, clipWidth, keyHeight)

    RoundRect(0.0f, 0.0f, width, height, MD3Theme.CARD_RADIUS.toFloat(), MD3Theme.rowSurface(hover))
    if (selected > 0.01f) {
        RoundRect(
            0.0f,
            0.0f,
            width,
            height,
            MD3Theme.CARD_RADIUS.toFloat(),
            MD3Theme.stateLayer(MD3Theme.PRIMARY, selected, 42)
        )
    }

    val labelX = PanelElements.ROW_LABEL_INSET + favoriteReveal * ModuleRow.FAVORITE_NAME_SHIFT
    if (favoriteReveal > 0.01f) {
        val localFavBounds = row.localFavoriteBounds(origin)
        val slideOffset = (1.0f - favoriteReveal) * 4.0f
        val favX = localFavBounds.x - slideOffset
        val favY = localFavBounds.y
        val surfaceAlpha = maxOf(favorite * 0.65f, favoriteHover * 0.9f) * favoriteReveal
        if (surfaceAlpha > 0.01f) {
            val favSurface = MD3Theme.lerp(
                MD3Theme.SURFACE_CONTAINER_HIGHEST,
                MD3Theme.TERTIARY_CONTAINER,
                favorite
            )
            RoundRect(
                favX, favY, localFavBounds.width, localFavBounds.height, 5.0f,
                MD3Theme.withAlpha(favSurface, (favSurface.alpha * surfaceAlpha).toInt())
            )
        }
        val icon = IconChars.STAR
        val iconScale = 8.0f + favoriteHover * 0.6f
        val iconW = metrics.textWidth(icon, iconScale, StaticFontLoader.ICONS)
        val iconH = metrics.textHeight(iconScale, StaticFontLoader.ICONS)
        val unfavoritedColor = MD3Theme.lerp(MD3Theme.TEXT_MUTED, MD3Theme.TERTIARY, favoriteHover * 0.7f)
        val favoritedColor = MD3Theme.lerp(MD3Theme.TERTIARY, MD3Theme.ON_TERTIARY_CONTAINER, favorite * 0.35f)
        val baseIconColor = MD3Theme.lerp(unfavoritedColor, favoritedColor, favorite)
        val alphaFactor = favoriteReveal * (0.58f + 0.42f * maxOf(favorite, favoriteHover))
        val iconColor = MD3Theme.withAlpha(baseIconColor, (baseIconColor.alpha * alphaFactor).toInt())
        Text(
            icon,
            favX + (localFavBounds.width - iconW) * 0.5f,
            favY + (localFavBounds.height - iconH) * 0.5f,
            iconScale,
            iconColor,
            StaticFontLoader.ICONS
        )
    }

    Text(moduleView.displayName, labelX, titleY, titleFontSize, titleColor)
    Text(moduleView.module.category!!.getName(), labelX, subY, subFontSize, subColor)

    // 开关必须压在行表面之上：layer 由作用域携带，图元本身不再接收 layer 参数
    Layer(LayerOffset.Edge) {
        Toggle(localToggleBounds, toggle, toggleHover)
    }

    if (keyWidth <= ModuleRow.KEYBIND_CLIP_WIDTH + 0.5f) {
        Text(keybindText, clipRight - keyWidth, keyY, keyFontSize, keyColor)
    } else {
        val overflow = keyWidth - clipWidth
        val scrollOffset = -overflow * ModuleRow.marqueePhase()
        MarqueeText(keybindText, clipX + scrollOffset, keyY, keyFontSize, keyColor, keybindClip)
    }
}
