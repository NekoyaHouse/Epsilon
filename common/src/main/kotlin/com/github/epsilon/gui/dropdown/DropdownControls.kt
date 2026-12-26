package com.github.epsilon.gui.dropdown

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.graphics.text.IconMapping
import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.kernel.render.animation.Easing
import java.awt.Color
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import com.github.epsilon.assets.i18n.EpsilonTranslations as Tr

@Composable
internal fun DropdownSearch(
    modifier: Modifier,
    value: String,
    focusId: Any,
    matchCount: Int = -1,
    onFocusChange: (Boolean) -> Unit = {},
    change: (String) -> Unit,
) {
    val host = LocalScene.current
    val interaction = rememberHoverState()
    val hover = motion(if (interaction.hovered) 1f else 0f, DropdownTheme.ANIM_HOVER)
    val hint = observe { Tr.Gui.SEARCH.getTranslatedName() }
    val hasQuery = value.isNotEmpty()
    val queryProgress = motion(
        if (hasQuery) 1f else 0f,
        200L,
        start = if (hasQuery) 1f else 0f,
        easing = Easing.EASE_OUT_CUBIC
    )
    val noMatch = value.isNotBlank() && matchCount == 0
    val errorProgress = motion(
        if (noMatch) 1f else 0f,
        200L,
        start = if (noMatch) 1f else 0f,
        easing = Easing.EASE_OUT_CUBIC
    )
    var displayedCount by remember { mutableIntStateOf(0) }
    var hasShownCount by remember { mutableStateOf(false) }
    if (matchCount >= 0) {
        displayedCount = matchCount
        hasShownCount = true
    } else if (queryProgress <= 0.01f) {
        hasShownCount = false
    }

    // 每次输入变更触发一次柔和的光束扫过与搜索图标微脉冲，静止后自动停止，零空转开销。
    var shimmerProgress by remember { mutableFloatStateOf(1f) }
    var iconPulse by remember { mutableFloatStateOf(0f) }
    var lastQuery by remember { mutableStateOf(value) }
    LaunchedEffect(value) {
        if (value != lastQuery) {
            lastQuery = value
            if (value.isNotEmpty()) {
                val shimmerNs = 380_000_000L
                val pulseNs = 220_000_000L
                val origin = withFrameNanos { it }
                while (true) {
                    val elapsed = withFrameNanos { it } - origin
                    val t = (elapsed.toFloat() / shimmerNs).coerceIn(0f, 1f)
                    shimmerProgress = Easing.EASE_OUT_CUBIC.function.apply(t)
                    val pt = (elapsed.toFloat() / pulseNs).coerceIn(0f, 1f)
                    iconPulse = sin(PI * pt).toFloat()
                    if (t >= 1f) break
                }
            }
            shimmerProgress = 1f
            iconPulse = 0f
        }
    }

    var selectedAll by remember { mutableStateOf(false) }
    val radius = (DropdownTheme.SEARCH_HEIGHT / 2f).dp
    Field(
        modifier = modifier.hoverable(interaction),
        value = value,
        hint = hint,
        focusId = focusId,
        onFocusChange = onFocusChange,
        onSelectAllChange = { selectedAll = it },
        content = { _, cursor ->
            val focused = cursor != null
            val focus = motion(
                if (focused) 1f else 0f,
                180L,
                start = if (focused) 1f else 0f,
                easing = Easing.EASE_OUT_CUBIC
            )
            val accent = MD3Theme.lerp(MD3Theme.PRIMARY, MD3Theme.ERROR, errorProgress)
            val surface = MD3Theme.lerp(MD3Theme.SURFACE_CONTAINER_HIGH, MD3Theme.SURFACE_CONTAINER_HIGHEST, focus)
            val glow = maxOf(focus, errorProgress * 0.7f)
            val ringStrength = maxOf(focus, errorProgress)
            val restingOutline = MD3Theme.withAlpha(MD3Theme.OUTLINE_VARIANT, (76 + 48 * hover).toInt())
            val activeOutline = MD3Theme.withAlpha(accent, (210 * ringStrength).toInt())
            val outlineColor = MD3Theme.lerp(restingOutline, activeOutline, ringStrength)
            val outlineWidth = (0.65f + 0.35f * ringStrength).dp
            Box(modifier = Modifier.fillMaxSize()) {
                Shadow(
                    modifier = Modifier.fillMaxSize(),
                    color = MD3Theme.shadow((36 + 26 * focus).toInt()),
                    radius = radius,
                    blur = (7f + 4f * focus + 2f * hover).dp
                )
                if (glow > 0.01f) {
                    Shadow(
                        modifier = Modifier.fillMaxSize(),
                        color = MD3Theme.withAlpha(accent, (34 * glow).toInt()),
                        radius = radius,
                        blur = (8f * glow).dp
                    )
                }
                Row(
                    modifier = Modifier.fillMaxSize()
                        .background(MD3Theme.hoverSurface(surface, MD3Theme.ON_SURFACE, hover), radius)
                        .drawBehind { area ->
                            if (shimmerProgress < 0.999f) {
                                val envelope = sin(PI * shimmerProgress).toFloat()
                                val inset = 1.5f
                                val innerH = (area.height - inset * 2f).coerceAtLeast(1f)
                                val innerR = innerH * 0.5f
                                val bandW = minOf(52f, (area.width - inset * 2f) * 0.38f)
                                val travel = (area.width - inset * 2f - bandW).coerceAtLeast(0f)
                                val leftX = area.x + inset + travel * shimmerProgress
                                val halfW = bandW * 0.5f
                                val topY = area.y + inset
                                val peak = MD3Theme.withAlpha(accent, (34 * envelope).toInt())
                                val clear = MD3Theme.withAlpha(accent, 0)
                                addRoundRectGradient(
                                    leftX, topY, halfW, innerH,
                                    innerR, 0f, 0f, innerR,
                                    clear, clear, peak, peak
                                )
                                addRoundRectGradient(
                                    leftX + halfW, topY, halfW, innerH,
                                    0f, innerR, innerR, 0f,
                                    peak, peak, clear, clear
                                )
                            }
                        }
                        .border(outlineWidth, outlineColor, radius)
                        .padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        modifier = Modifier.size(15.dp),
                        glyph = IconMapping.SEARCH,
                        size = 9.5f + 1.1f * iconPulse,
                        color = MD3Theme.lerp(MD3Theme.ON_SURFACE_VARIANT, accent, maxOf(focus, queryProgress * 0.85f))
                    )
                    SearchFieldText(
                        modifier = Modifier.weight(1f).fillMaxHeight().clipToBounds(),
                        value = value,
                        hint = hint,
                        cursor = cursor,
                        selectedAll = selectedAll,
                        focus = focus,
                        accent = accent
                    )
                    Box(
                        modifier = Modifier.fillMaxHeight(),
                        contentAlignment = Alignment.CenterEnd
                    ) {
                        if (queryProgress < 0.99f) {
                            val hintAlpha = 1f - queryProgress
                            val keySurface = MD3Theme.lerp(
                                MD3Theme.SURFACE_CONTAINER_HIGHEST,
                                MD3Theme.SECONDARY_CONTAINER,
                                focus
                            )
                            val keyText = MD3Theme.lerp(
                                MD3Theme.ON_SURFACE_VARIANT,
                                MD3Theme.ON_SECONDARY_CONTAINER,
                                focus
                            )
                            Text(
                                modifier = Modifier
                                    .offset(x = (queryProgress * 4f).dp)
                                    .height(13.dp)
                                    .background(
                                        MD3Theme.withAlpha(keySurface, (keySurface.alpha * hintAlpha).toInt()),
                                        4.5.dp
                                    ),
                                text = observe { Tr.Gui.DROPDOWN_HINT_SEARCH.getTranslatedName() },
                                size = 5.2f,
                                color = MD3Theme.withAlpha(keyText, (keyText.alpha * hintAlpha).toInt()),
                                horizontalInset = 4.5.dp,
                                ellipsis = true
                            )
                        }
                        if (queryProgress > 0.01f) {
                            val clearHover = rememberHoverState()
                            val clearHighlight = motion(if (clearHover.hovered) 1f else 0f, DropdownTheme.ANIM_HOVER)
                            Row(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .offset(x = ((1f - queryProgress) * 4f).dp),
                                horizontalArrangement = Arrangement.spacedBy(2.5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (hasShownCount) {
                                    val badgeSurface = MD3Theme.lerp(
                                        MD3Theme.PRIMARY_CONTAINER,
                                        MD3Theme.ERROR_CONTAINER,
                                        errorProgress
                                    )
                                    val badgeInk = MD3Theme.lerp(
                                        MD3Theme.ON_PRIMARY_CONTAINER,
                                        MD3Theme.ON_ERROR_CONTAINER,
                                        errorProgress
                                    )
                                    Text(
                                        modifier = Modifier
                                            .height(13.dp)
                                            .background(
                                                MD3Theme.withAlpha(
                                                    badgeSurface,
                                                    (badgeSurface.alpha * queryProgress).toInt()
                                                ),
                                                6.5.dp
                                            ),
                                        text = displayedCount.toString(),
                                        size = 5.2f,
                                        fontLoader = StaticFontLoader.DEFAULT_BOLD,
                                        color = MD3Theme.withAlpha(badgeInk, (badgeInk.alpha * queryProgress).toInt()),
                                        horizontalInset = 4.5.dp
                                    )
                                }
                                val clearInk =
                                    MD3Theme.lerp(MD3Theme.ON_SURFACE_VARIANT, MD3Theme.ON_SURFACE, clearHighlight)
                                Icon(
                                    modifier = Modifier
                                        .size(14.dp)
                                        .hoverable(clearHover)
                                        .then(
                                            if (hasQuery) Modifier.clickable {
                                                change("")
                                                host.focus(host.root.findFocus(focusId))
                                            } else Modifier
                                        )
                                        .background(
                                            MD3Theme.hoverLayer(MD3Theme.ON_SURFACE, clearHighlight * queryProgress),
                                            7.dp
                                        ),
                                    glyph = IconMapping.CLOSE,
                                    size = 8.5f * (0.7f + 0.3f * queryProgress),
                                    color = MD3Theme.withAlpha(clearInk, (clearInk.alpha * queryProgress).toInt())
                                )
                            }
                        }
                    }
                }
            }
        },
        change = change
    )
}

/** 搜索栏文本、全选高亮与平滑滑动、呼吸闪烁的光标。 */
@Composable
private fun SearchFieldText(
    modifier: Modifier,
    value: String,
    hint: String,
    cursor: Int?,
    selectedAll: Boolean,
    focus: Float,
    accent: Color,
) {
    val font = 6.8f
    val horizontalInset = 2.5f
    val widthState = remember { WidthState() }
    val rawCaretX = if (cursor != null) {
        observe { textMetrics.getWidth(value.take(cursor.coerceIn(0, value.length)), font) }
    } else 0f
    val caretX = motion(rawCaretX, 75L, start = rawCaretX, easing = Easing.EASE_OUT_CUBIC)
    val visibleWidth = (widthState.width - horizontalInset * 2f).coerceAtLeast(1f)
    val targetScroll = if (cursor != null) (rawCaretX + 3f - visibleWidth).coerceAtLeast(0f) else 0f
    val scrollX = motion(targetScroll, 90L, start = targetScroll, easing = Easing.EASE_OUT_CUBIC)
    val selection = motion(
        if (selectedAll && value.isNotEmpty()) 1f else 0f,
        140L,
        start = if (selectedAll && value.isNotEmpty()) 1f else 0f,
        easing = Easing.EASE_OUT_CUBIC
    )
    var caretBreath by remember { mutableFloatStateOf(1f) }
    LaunchedEffect(cursor, value) {
        if (cursor == null) {
            caretBreath = 0f
            return@LaunchedEffect
        }
        caretBreath = 1f
        val holdNs = 450_000_000L
        val cycleNs = 1_050_000_000L
        val origin = withFrameNanos { it }
        while (true) {
            val elapsed = withFrameNanos { it } - origin
            if (elapsed >= holdNs) {
                val phase = ((elapsed - holdNs) % cycleNs).toFloat() / cycleNs
                caretBreath = 0.625f + 0.375f * cos(2.0 * PI * phase).toFloat()
            } else {
                caretBreath = 1f
            }
        }
    }
    Canvas(modifier = modifier.then(widthState.modifier).fillMaxSize()) { box ->
        val line = box.padSides(horizontalInset)
        if (value.isEmpty()) {
            val hintColor = MD3Theme.withAlpha(
                MD3Theme.ON_SURFACE_VARIANT,
                (MD3Theme.ON_SURFACE_VARIANT.alpha * (0.95f - 0.25f * focus)).toInt()
            )
            caption(line, hint, font, hintColor, Alignment.CenterStart)
        } else if (cursor == null) {
            val visible = ellipsize(value, line.width) { textMetrics.getWidth(it, font) }
            if (visible.isNotEmpty()) caption(line, visible, font, MD3Theme.ON_SURFACE, Alignment.CenterStart)
        } else {
            val scrolled = line.copy(x = line.x - scrollX)
            if (selection > 0.01f) {
                val textW = textMetrics.getWidth(value, font)
                val textH = textMetrics.getHeight(font)
                val textBox = ComposeLayout.box(scrolled, textW, textH, Alignment.CenterStart)
                fill(
                    Bounds(textBox.x - 1.2f, textBox.y - 1.0f, textBox.width + 2.4f, textBox.height + 2.0f),
                    MD3Theme.withAlpha(accent, (86 * selection).toInt()),
                    2.5f
                )
            }
            caption(scrolled, value, font, MD3Theme.ON_SURFACE, Alignment.CenterStart)
        }
        val caretAlpha = focus * caretBreath * (1f - selection)
        if (cursor != null && caretAlpha > 0.02f) {
            val caretH = 8.8f
            val caretW = 1.15f
            val drawX = (line.x + caretX - scrollX).coerceIn(line.x, line.right() - caretW)
            val drawY = line.y + (line.height - caretH) * 0.5f
            fill(
                Bounds(drawX, drawY, caretW, caretH),
                MD3Theme.withAlpha(accent, (255 * caretAlpha).toInt()),
                caretW * 0.5f
            )
        }
    }
}

@Composable
internal fun DropdownField(
    modifier: Modifier = Modifier,
    value: String,
    hint: String,
    scale: Float,
    focusId: Any? = null,
    change: (String) -> Unit,
) {
    val interaction = rememberHoverState()
    val hover = motion(if (interaction.hovered) 1f else 0f, DropdownTheme.ANIM_HOVER)
    Field(
        modifier = modifier.hoverable(interaction),
        value = value,
        hint = hint,
        focusId = focusId,
        content = { display, cursor ->
            val focused = cursor != null
            val radius = (DropdownTheme.INPUT_RADIUS * scale).dp
            FieldText(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MD3Theme.filledFieldSurface(focused, hover), radius)
                    .border(
                        ((if (focused) 1f else 0.65f) * scale).dp,
                        MD3Theme.filledFieldIndicator(focused, hover),
                        radius
                    ),
                text = display,
                cursor = cursor,
                size = 6.7f * scale,
                color = if (!focused && value.isBlank()) MD3Theme.TEXT_MUTED else DropdownTheme.inputText(),
                horizontalInset = (5f * scale).dp
            )
        },
        change = change
    )
}

@Composable
internal fun DropdownButton(
    modifier: Modifier = Modifier,
    title: String,
    scale: Float,
    active: Boolean = false,
    align: Alignment = Alignment.Center,
    size: Float = 6.5f,
    click: (Int) -> Unit,
) {
    val interaction = rememberHoverState()
    val hover = motion(if (interaction.hovered) 1f else 0f, DropdownTheme.ANIM_HOVER)
    val bg = if (active) DropdownTheme.moduleEnabled(hover)
    else MD3Theme.hoverSurface(MD3Theme.SURFACE_CONTAINER_HIGH, MD3Theme.ON_SURFACE, hover)
    Text(
        modifier = modifier
            .fillMaxSize()
            .hoverable(interaction)
            .events(Events(press = { _, button -> click(button) }))
            .background(bg, (DropdownTheme.BUTTON_RADIUS * scale).dp),
        text = title,
        size = size * scale,
        color = if (active) MD3Theme.ON_PRIMARY_CONTAINER else MD3Theme.TEXT_PRIMARY,
        alignment = align,
        ellipsis = true,
        horizontalInset = (4f * scale).dp
    )
}

@Composable
internal fun DropdownBinding(
    modifier: Modifier = Modifier,
    code: Int,
    scale: Float,
    active: Float = 0f,
    moduleRow: Boolean = false,
    hold: Boolean = false,
    toggleMode: (() -> Unit)? = null,
    clearOnEscape: Boolean = false,
    update: (Int) -> Unit,
) {
    val interaction = rememberHoverState()
    val hover = motion(if (interaction.hovered) 1f else 0f, DropdownTheme.ANIM_HOVER)
    Binding(
        modifier = modifier.hoverable(interaction),
        code = code,
        toggleMode = toggleMode,
        clearOnEscape = clearOnEscape,
        content = { text, listening ->
            val radius = (DropdownTheme.KEYBIND_RADIUS * scale).dp
            val bound = moduleRow && code != KeybindUtils.NONE
            val emphasis = if (bound) 1f else active
            val base = MD3Theme.lerp(MD3Theme.SURFACE_CONTAINER, MD3Theme.SURFACE_CONTAINER_HIGHEST, emphasis)
            val surface = if (listening) DropdownTheme.keybindSurface(true)
            else MD3Theme.lerp(base, MD3Theme.TEXT_PRIMARY, 0.1f * hover)
            val outline =
                if (listening) MD3Theme.PRIMARY else MD3Theme.withAlpha(MD3Theme.OUTLINE, 38 + (92 * hover).toInt())
            val key = if (!listening && KeybindUtils.isMouseButton(code)) "M${KeybindUtils.decodeMouseButton(code)}"
            else text.uppercase()
            val font = (if (key.length >= 3) 4.9f else 5.5f) * scale
            val color = if (moduleRow && !bound && !listening) MD3Theme.ON_SURFACE_VARIANT
            else DropdownTheme.keybindText(listening)
            val face = if (bound && !listening) StaticFontLoader.DEFAULT_BOLD else StaticFontLoader.DEFAULT_REGULAR
            Text(
                modifier = Modifier
                    .fillMaxSize()
                    .background(surface, radius)
                    .border((0.65f * scale).dp, outline, radius),
                text = key,
                size = font,
                fontLoader = face,
                color = color,
                ellipsis = true,
                horizontalInset = (2f * scale).dp
            )
            if (hold && !listening) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding((2f * scale).dp),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    RoundRect(
                        modifier = Modifier.size(textMetrics.getWidth(key, font, face).dp, (0.75f * scale).dp),
                        color = color,
                        radius = 5.dp
                    )
                }
            }
        },
        update = update
    )
}
