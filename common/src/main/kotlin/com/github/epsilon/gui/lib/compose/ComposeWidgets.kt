package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.github.epsilon.graphics.LuminTexture
import com.github.epsilon.graphics.schedulers.Render2DTexture
import com.github.epsilon.graphics.text.ttf.TtfFontLoader
import com.github.epsilon.gui.lib.*
import java.awt.Color
import net.minecraft.client.input.*
import net.minecraft.resources.Identifier
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.item.ItemStack

@Composable
fun ComposeScope.Shadow(
    x: Float, y: Float, width: Float, height: Float,
    radius: Float, blurRadius: Float, color: Color,
) {
    Canvas { Shadow(x, y, width, height, radius, blurRadius, color) }
}

@Composable
fun ComposeScope.Shadow(
    x: Float, y: Float, width: Float, height: Float,
    radiusTopLeft: Float, radiusTopRight: Float, radiusBottomRight: Float, radiusBottomLeft: Float,
    blurRadius: Float, color: Color,
) {
    Canvas { Shadow(x, y, width, height, radiusTopLeft, radiusTopRight, radiusBottomRight, radiusBottomLeft, blurRadius, color) }
}

@Composable
fun ComposeScope.RoundRect(x: Float, y: Float, width: Float, height: Float, radius: Float, color: Color) {
    Canvas { RoundRect(x, y, width, height, radius, color) }
}

@Composable
fun ComposeScope.RoundRect(
    x: Float, y: Float, width: Float, height: Float,
    radiusTopLeft: Float, radiusTopRight: Float, radiusBottomRight: Float, radiusBottomLeft: Float,
    color: Color,
) {
    Canvas { RoundRect(x, y, width, height, radiusTopLeft, radiusTopRight, radiusBottomRight, radiusBottomLeft, color) }
}

@Composable
fun ComposeScope.RoundRectHorizontalGradient(
    x: Float, y: Float, width: Float, height: Float, radius: Float, left: Color, right: Color,
) {
    Canvas { RoundRectHorizontalGradient(x, y, width, height, radius, left, right) }
}

@Composable
fun ComposeScope.Fill(radius: Float, color: Color) {
    Canvas { Fill(radius, color) }
}

@Composable
fun ComposeScope.Fill(color: Color) {
    Canvas { Fill(color) }
}

@Composable
fun ComposeScope.Rect(x: Float, y: Float, width: Float, height: Float, color: Color, antialias: Boolean = true) {
    Canvas { Rect(x, y, width, height, color, antialias) }
}

@Composable
fun ComposeScope.RectOutline(x: Float, y: Float, width: Float, height: Float, outlineWidth: Float, color: Color) {
    Canvas { RectOutline(x, y, width, height, outlineWidth, color) }
}

@Composable
fun ComposeScope.RectGradient(
    x: Float, y: Float, width: Float, height: Float,
    topLeft: Color, bottomLeft: Color, bottomRight: Color, topRight: Color,
) {
    Canvas { RectGradient(x, y, width, height, topLeft, bottomLeft, bottomRight, topRight) }
}

@Composable
fun ComposeScope.RectHorizontalGradient(
    x: Float, y: Float, width: Float, height: Float, left: Color, right: Color, antialias: Boolean = true,
) {
    Canvas { RectHorizontalGradient(x, y, width, height, left, right, antialias) }
}

@Composable
fun ComposeScope.Outline(
    x: Float, y: Float, width: Float, height: Float, radius: Float, outlineWidth: Float, color: Color,
) {
    Canvas { Outline(x, y, width, height, radius, outlineWidth, color) }
}

@Composable
fun ComposeScope.Outline(
    x: Float, y: Float, width: Float, height: Float,
    radiusTopLeft: Float, radiusTopRight: Float, radiusBottomRight: Float, radiusBottomLeft: Float,
    outlineWidth: Float, color: Color,
) {
    Canvas { Outline(x, y, width, height, radiusTopLeft, radiusTopRight, radiusBottomRight, radiusBottomLeft, outlineWidth, color) }
}

@Composable
fun ComposeScope.Text(text: String, x: Float, y: Float, fontSize: Float, color: Color) {
    Canvas { Text(text, x, y, fontSize, color) }
}

@Composable
fun ComposeScope.Text(text: String, x: Float, y: Float, fontSize: Float, color: Color, fontLoader: TtfFontLoader?) {
    Canvas { Text(text, x, y, fontSize, color, fontLoader) }
}

@Composable
fun ComposeScope.TextWithShadow(text: String, x: Float, y: Float, fontSize: Float, color: Color) {
    Canvas { TextWithShadow(text, x, y, fontSize, color) }
}

@Composable
fun ComposeScope.TextWithShadow(
    text: String, x: Float, y: Float, fontSize: Float, color: Color, fontLoader: TtfFontLoader?,
) {
    Canvas { TextWithShadow(text, x, y, fontSize, color, fontLoader) }
}

@Composable
fun ComposeScope.MarqueeText(text: String, x: Float, y: Float, fontSize: Float, color: Color, clip: UiRect) {
    Canvas { MarqueeText(text, x, y, fontSize, color, clip) }
}

@Composable
fun ComposeScope.MarqueeText(
    text: String, x: Float, y: Float, fontSize: Float, color: Color, fontLoader: TtfFontLoader?, clip: UiRect,
) {
    Canvas { MarqueeText(text, x, y, fontSize, color, fontLoader, clip) }
}

@Composable
fun ComposeScope.Item(
    stack: ItemStack, x: Float, y: Float, size: Float = 16f, color: Color = Color.WHITE,
    owner: LivingEntity? = null, seed: Int = 0, decorations: Boolean = false, countText: String? = null,
) {
    Canvas { Item(stack, x, y, size, color, owner, seed, decorations, countText) }
}

@Composable
fun ComposeScope.Texture(
    texture: Render2DTexture, x: Float, y: Float, width: Float, height: Float,
    u0: Float, v0: Float, u1: Float, v1: Float, color: Color,
) {
    Canvas { Texture(texture, x, y, width, height, u0, v0, u1, v1, color) }
}

@Composable
fun ComposeScope.Texture(
    texture: LuminTexture, x: Float, y: Float, width: Float, height: Float,
    u0: Float, v0: Float, u1: Float, v1: Float, color: Color,
) {
    Canvas { Texture(texture, x, y, width, height, u0, v0, u1, v1, color) }
}

@Composable
fun ComposeScope.Texture(
    texture: Identifier, x: Float, y: Float, width: Float, height: Float,
    u0: Float, v0: Float, u1: Float, v1: Float, color: Color, linearFilter: Boolean = false,
) {
    Canvas { Texture(texture, x, y, width, height, u0, v0, u1, v1, color, linearFilter) }
}

@Composable
fun ComposeScope.Triangle(centerX: Float, centerY: Float, size: Float, progress: Float, color: Color) {
    Canvas { Triangle(centerX, centerY, size, progress, color) }
}

@Composable
fun ComposeScope.Button(
    x: Float, y: Float, width: Float, height: Float, radius: Float, background: Color,
    label: String, labelFontSize: Float, labelColor: Color,
) {
    Canvas { Button(x, y, width, height, radius, background, label, labelFontSize, labelColor) }
}

@Composable
fun ComposeScope.Button(
    bounds: UiRect, radius: Float, background: Color, label: String, labelFontSize: Float, labelColor: Color,
) {
    Canvas { Button(bounds, radius, background, label, labelFontSize, labelColor) }
}

@Composable
fun ComposeScope.Toggle(bounds: UiRect, toggleProgress: Float, hoverProgress: Float) {
    Canvas { Toggle(bounds, toggleProgress, hoverProgress) }
}

@Composable
fun ComposeScope.Input(
    bounds: UiRect, focused: Boolean, hoverProgress: Float,
    focusRingProgress: Float, focusRingColor: Color, focusRingInset: Float,
    textInset: Float, text: String?, textFontSize: Float, textColor: Color,
    selection: UiTree.SelectionRange?, selectionColor: Color?,
    caretIndex: Int?, caretColor: Color?,
    trailingHint: String?, trailingHintFontSize: Float, trailingHintColor: Color?,
) {
    Canvas { Input(bounds, focused, hoverProgress, focusRingProgress, focusRingColor, focusRingInset, textInset, text, textFontSize, textColor, selection, selectionColor, caretIndex, caretColor, trailingHint, trailingHintFontSize, trailingHintColor) }
}

@Composable
fun ComposeScope.Chip(
    bounds: UiRect, label: String, textFontSize: Float, background: Color, foreground: Color,
    trailingIcon: String?, trailingIconFontSize: Float, trailingIconFont: TtfFontLoader?,
) {
    Canvas { Chip(bounds, label, textFontSize, background, foreground, trailingIcon, trailingIconFontSize, trailingIconFont) }
}

@Composable
fun ComposeScope.Segmented(
    bounds: UiRect, leadingLabel: String, trailingLabel: String, progress: Float, hoverProgress: Float,
) {
    Canvas { Segmented(bounds, leadingLabel, trailingLabel, progress, hoverProgress) }
}

@Composable
fun ComposeScope.IconButton(bounds: UiRect, label: String, fontSize: Float, tone: Color, hoverProgress: Float) {
    Canvas { IconButton(bounds, label, fontSize, tone, hoverProgress) }
}

@Composable
fun ComposeScope.PopupCard(bounds: UiRect, radius: Float, blurRadius: Float, shadowColor: Color, surfaceColor: Color) {
    Canvas { PopupCard(bounds, radius, blurRadius, shadowColor, surfaceColor) }
}

@Composable
fun ComposeScope.Slider(
    bounds: UiRect, progress: Float, trackRadius: Float,
    trackColor: Color, activeEndInset: Float, activeMinWidth: Float, activeColor: Color,
    handleWidth: Float, handleHeight: Float, handleRadius: Float, handleColor: Color,
) {
    Canvas { Slider(bounds, progress, trackRadius, trackColor, activeEndInset, activeMinWidth, activeColor, handleWidth, handleHeight, handleRadius, handleColor) }
}

@Composable
fun ComposeScope.InputRegion(
    key: Any,
    bounds: UiRect = size,
    onPress: ((MouseButtonEvent, Boolean) -> Boolean)? = null,
    onPreviewPress: ((MouseButtonEvent, Boolean) -> Boolean)? = null,
    onDrag: ((MouseButtonEvent, Double, Double) -> Boolean)? = null,
    onRelease: ((MouseButtonEvent) -> Boolean)? = null,
    onCancel: () -> Unit = {},
    onKey: ((KeyEvent) -> Boolean)? = null,
    onText: ((CharacterEvent) -> Boolean)? = null,
    onPreedit: ((PreeditEvent?) -> Boolean)? = null,
    // 路由焦点不等于内部文本框正在编辑；控件须自行核验编辑状态后再提交缓冲。
    onBlur: () -> Unit = {},
    onScroll: ((Double, Double, Double, Double) -> Boolean)? = null,
    autoFocus: Boolean = false,
    screenCoordinates: Boolean = true,
) {
    val identity = remember(key) { ComposeInputKey(key) }
    Canvas { InputRegion(identity, bounds, onPress, onPreviewPress, onDrag, onRelease, onCancel, onKey, onText, onPreedit, onBlur, onScroll, autoFocus, screenCoordinates) }
}
