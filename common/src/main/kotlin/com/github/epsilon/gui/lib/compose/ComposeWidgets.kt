package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.epsilon.gui.panel.utils.IMEFocusHelper
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.gui.theme.ThemeRole
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.kernel.render.animation.Easing
import com.github.epsilon.modules.Module
import com.mojang.blaze3d.platform.InputConstants
import kotlinx.coroutines.delay
import java.awt.Color
import kotlin.math.abs

internal val LocalColorScheme = staticCompositionLocalOf { MD3Theme.colors }

/** 主题变化时使整个界面的颜色读取失效，同时保留滚动、输入和弹窗状态。 */
@Composable
internal fun ProvideTheme(content: @Composable () -> Unit) {
    val scheme = observe { MD3Theme.colors }
    CompositionLocalProvider(LocalColorScheme provides scheme, content = content)
}

@Composable
internal fun Button(
    modifier: Modifier = Modifier,
    title: String,
    active: Boolean = false,
    click: (Int) -> Unit
) {
    val colors = LocalColorScheme.current
    val bg = if (active) colors[ThemeRole.PRIMARY] else colors[ThemeRole.SURFACE_CONTAINER]
    val fg = if (active) colors[ThemeRole.ON_PRIMARY] else colors[ThemeRole.ON_SURFACE]
    ListItemText(
        modifier = modifier
            .events(Events(press = { _, button -> click(button) }))
            .background(bg, 5.dp),
        text = title,
        size = 7f,
        color = fg
    )
}

@Composable
internal fun Field(
    modifier: Modifier = Modifier,
    value: String,
    hint: String,
    focusId: Any? = null,
    submit: (() -> Unit)? = null,
    dismiss: (() -> Unit)? = null,
    onFocusChange: ((Boolean) -> Unit)? = null,
    onSelectAllChange: ((Boolean) -> Unit)? = null,
    content: (@Composable (display: String, cursor: Int?) -> Unit)? = null,
    change: (String) -> Unit,
) {
    val host = LocalScene.current
    var focused by remember { mutableStateOf(false) }
    var cursor by remember { mutableIntStateOf(value.length) }
    var selectAll by remember { mutableStateOf(false) }
    if (selectAll && (!focused || value.isEmpty())) selectAll = false
    val selected = focused && selectAll && value.isNotEmpty()
    val displayIndex = cursor.coerceIn(0, value.length)
    val colors = LocalColorScheme.current
    val color = if (focused) colors[ThemeRole.PRIMARY] else colors[ThemeRole.ON_SURFACE]

    // 输入法一次上屏会在重组前逐码点回调。事件共享本轮最新文本，重组后以外部校验过的 value 为准。
    var text by remember { mutableStateOf(value) }
    if (text != value) SideEffect {
        text = value
        cursor = displayIndex
    }
    SideEffect { onSelectAllChange?.invoke(selected) }

    fun edit(next: String, nextCursor: Int) {
        text = next
        cursor = nextCursor
        selectAll = false
        change(next)
    }

    fun replaceOrInsert(input: String) {
        if (selectAll) {
            edit(input, input.length)
        } else {
            val index = cursor.coerceIn(0, text.length)
            edit(text.take(index) + input + text.drop(index), index + input.length)
        }
    }
    Box(
        modifier = modifier.fillMaxSize(),
        events = Events(
            focusId = focusId,
            press = { _, _ ->
                selectAll = false
                cursor = text.length
            },
            focus = {
                focused = it
                if (!it) selectAll = false
                if (it) IMEFocusHelper.activate() else IMEFocusHelper.deactivate()
                onFocusChange?.invoke(it)
            },
            key = { event ->
                val index = cursor.coerceIn(0, text.length)
                when {
                    event.key() == InputConstants.KEY_ESCAPE -> {
                        selectAll = false
                        dismiss?.invoke() ?: host.focus(null)
                    }

                    event.key() == InputConstants.KEY_RETURN -> {
                        selectAll = false
                        submit?.invoke() ?: host.focus(null)
                    }

                    event.isSelectAll -> {
                        if (text.isNotEmpty()) {
                            selectAll = true
                            cursor = text.length
                        }
                    }

                    event.isCopy -> {
                        if (text.isNotEmpty()) mc.keyboardHandler.clipboard = text
                    }

                    event.isCut -> {
                        if (text.isNotEmpty()) {
                            mc.keyboardHandler.clipboard = text
                            edit("", 0)
                        }
                    }

                    event.isPaste -> {
                        val pasted = mc.keyboardHandler.clipboard.replace("\r", "").replace("\n", "")
                        if (pasted.isNotEmpty()) replaceOrInsert(pasted)
                    }

                    event.key() == InputConstants.KEY_LEFT -> {
                        cursor = if (selectAll || index == 0) 0 else text.offsetByCodePoints(index, -1)
                        selectAll = false
                    }

                    event.key() == InputConstants.KEY_RIGHT -> {
                        cursor =
                            if (selectAll || index == text.length) text.length else text.offsetByCodePoints(index, 1)
                        selectAll = false
                    }

                    event.key() == InputConstants.KEY_HOME -> {
                        cursor = 0
                        selectAll = false
                    }

                    event.key() == InputConstants.KEY_END -> {
                        cursor = text.length
                        selectAll = false
                    }

                    event.key() == InputConstants.KEY_BACKSPACE -> {
                        if (selectAll) {
                            edit("", 0)
                        } else if (index > 0) {
                            val start = text.offsetByCodePoints(index, -1)
                            edit(text.removeRange(start, index), start)
                        }
                    }

                    event.key() == InputConstants.KEY_DELETE -> {
                        if (selectAll) {
                            edit("", 0)
                        } else if (index < text.length) {
                            edit(text.removeRange(index, text.offsetByCodePoints(index, 1)), index)
                        }
                    }
                }
                true
            },
            text = ::replaceOrInsert
        ),
    ) {
        val display = if (focused) value.take(displayIndex) + "|" + value.drop(displayIndex) else value.ifBlank { hint }
        if (content != null) content(display, if (focused) displayIndex else null)
        else ListItemText(
            modifier = Modifier
                .fillMaxSize()
                .background(MD3Theme.SURFACE_DIM, 5.dp),
            text = display,
            size = 7f,
            color = color
        )
    }
}

@Composable
internal fun Binding(
    modifier: Modifier = Modifier,
    code: Int,
    size: Float = 7f,
    toggleMode: (() -> Unit)? = null,
    clearOnEscape: Boolean = false,
    content: (@Composable (text: String, listening: Boolean) -> Unit)? = null,
    update: (Int) -> Unit,
) {
    val host = LocalScene.current
    var listening by remember { mutableStateOf(false) }
    val text = if (listening) "…" else KeybindUtils.format(code)
    val colors = LocalColorScheme.current
    val color = if (listening) colors[ThemeRole.PRIMARY] else colors[ThemeRole.ON_SURFACE]
    Box(
        modifier = modifier.fillMaxSize(),
        events = Events(
            acceptsPress = { it == InputConstants.MOUSE_BUTTON_LEFT || (toggleMode != null && it == InputConstants.MOUSE_BUTTON_MIDDLE) },
            press = { _, button ->
                if (button == InputConstants.MOUSE_BUTTON_MIDDLE && toggleMode != null) {
                    host.focus(null)
                    toggleMode()
                } else listening = true
            },
            focus = { listening = it },
            preview = { update(KeybindUtils.encodeMouseButton(it)); host.focus(null); true },
            key = {
                when (it.key()) {
                    InputConstants.KEY_ESCAPE -> if (clearOnEscape) update(KeybindUtils.NONE)
                    InputConstants.KEY_DELETE, InputConstants.KEY_BACKSPACE -> update(KeybindUtils.NONE)
                    else -> update(it.key())
                }
                host.focus(null)
                true
            }
        ),
    ) {
        if (content != null) content(text, listening)
        else Text(
            modifier = Modifier
                .fillMaxSize()
                .background(if (listening) MD3Theme.PRIMARY_CONTAINER else MD3Theme.SURFACE_CONTAINER_HIGHEST, 5.dp),
            text = text,
            size = size,
            color = color
        )
    }
}

internal const val SWITCH_STATE_LAYER_OUTSET = (MD3Theme.SWITCH_STATE_LAYER_SIZE - MD3Theme.SWITCH_HEIGHT) / 2f

/** 只绘制开关，点击和悬停区域由所在行决定。状态层可以超出轨道两端。 */
@Composable
internal fun SwitchIndicator(
    modifier: Modifier = Modifier,
    checked: Boolean,
    hover: Float,
    press: Float = 0f,
    scale: Float = 1f,
) {
    val progress = expansion(checked, 160L)
    val overflow = SWITCH_STATE_LAYER_OUTSET * scale
    Canvas(
        modifier = modifier
            .size((MD3Theme.SWITCH_WIDTH * scale).dp, (MD3Theme.SWITCH_HEIGHT * scale).dp)
            .outset(overflow.dp)
    ) { area ->
        val track = area.inset(overflow)
        val radius = track.height / 2f
        fill(track, MD3Theme.switchTrack(progress), radius)
        val stroke = MD3Theme.switchTrackOutlineWidth(progress) * scale
        if (stroke > 0f) innerOutline(track, radius, stroke, MD3Theme.switchTrackOutline(progress, hover))

        // 滑钮以轨道两端的圆心为起止点，按下放大时不改变圆心。
        val x = track.x + radius + (track.width - track.height) * progress
        val center = Bounds(x, track.y + radius, 0f, 0f)
        val active = maxOf(hover, press)
        if (active > 0f) {
            val halo = MD3Theme.SWITCH_STATE_LAYER_SIZE * scale / 2f
            fill(center.inset(-halo), MD3Theme.switchStateLayer(progress, hover, press), halo)
        }
        val off = MD3Theme.SWITCH_HANDLE_SIZE_OFF
        val size = off + (MD3Theme.SWITCH_HANDLE_SIZE_ON - off) * progress
        val handle = (size + (MD3Theme.SWITCH_HANDLE_SIZE_PRESSED - size) * press) * scale / 2f
        fill(center.inset(-handle), MD3Theme.switchKnob(progress, active), handle)
    }
}

/** 拖动和延迟提交由滑块维护，内容接收当前显示的进度（包括尚未提交的值）。 */
@Composable
internal fun Slider(
    modifier: Modifier = Modifier,
    progress: Float,
    deferred: Boolean = false,
    trackInset: Float = 0f,
    onDragChange: ((Boolean) -> Unit)? = null,
    update: (Float) -> Unit,
    content: @Composable (Float) -> Unit,
) {
    val coordinates = remember { LayoutCoordinates() }
    var pending by remember { mutableStateOf<Float?>(null) }
    val apply = { point: Offset ->
        val range = coordinates.bounds.inset(trackInset)
        val next = ((point.x - range.x) / range.width.coerceAtLeast(1f)).coerceIn(0f, 1f)
        if (deferred) pending = next else update(next)
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .track(coordinates),
        events = Events(
            acceptsPress = { it == InputConstants.MOUSE_BUTTON_LEFT },
            press = { point, _ -> onDragChange?.invoke(true); apply(point) },
            drag = { point, _ -> apply(point) },
            release = { onDragChange?.invoke(false); pending?.let(update); pending = null }
        )
    ) {
        content(pending ?: progress.coerceIn(0f, 1f))
    }
}

internal const val ROW_GAP = 3f

internal class Rows(val scale: Float = 1f, val spacing: Float = ROW_GAP, private val itemHeight: Float = 21f) {
    internal class Item(val id: Any, val height: Float, val content: @Composable (Modifier) -> Unit)

    private val items = ArrayList<Item>()
    val entries: List<Item> get() = items
    private var index: RowIndex? = null

    fun append(item: Item) {
        items.add(item)
        index = null
    }

    fun index(gap: Float = spacing): RowIndex {
        val current = index
        if (current != null && current.gap == gap) return current
        return RowIndex(items.size, gap) { items[it].height }.also { index = it }
    }

    fun height(gap: Float = spacing) = index(gap).total

    fun item(id: Any, height: Float = itemHeight, content: @Composable (Modifier) -> Unit) {
        val wrapped: @Composable (Modifier) -> Unit = if (id is Module) {
            { slot ->
                val description = observe { id.translatedDescription }
                val title = if (description != null) observe { id.translatedName } else null
                content(slot.descriptionTooltip(id, description, title))
            }
        } else {
            content
        }
        append(Item(id, height * scale, wrapped))
    }
}

/** 按 Compose 排列结果裁剪列表。滚动只组合可见项，焦点与拖动跟随稳定的业务键。 */
@Composable
internal fun LazyColumn(modifier: Modifier = Modifier, gap: Float = ROW_GAP, rows: @Composable Rows.() -> Unit) {
    val builder = Rows()
    builder.rows()
    PlaceRows(
        modifier = modifier,
        rows = builder,
        gap = gap
    )
}

/** 键盘导航可以通过 [scrollState] 与滚轮和滚动条共用同一滚动偏移。 */
@Composable
internal fun PlaceRows(
    modifier: Modifier = Modifier,
    rows: Rows,
    gap: Float = rows.spacing,
    scrollbarSpace: Float = 5f,
    scrollKey: Any? = null,
    scrollDuration: Long = 0L,
    scrollStep: Float = 26f,
    scrollState: MutableFloatState = remember(scrollKey) { mutableFloatStateOf(0f) },
    contentHorizontalPadding: Float = 0f,
    overlayScrollbar: Boolean = false,
    scrollbarVisible: Boolean = true,
    edgeFadeColor: Color? = null,
) {
    val scale = rows.scale
    val viewport = remember { Viewport() }
    val height = viewport.height
    var scroll by scrollState
    var draggingScrollbar by remember(scrollKey) { mutableStateOf(false) }
    var scrollbarGrab by remember(scrollKey) { mutableFloatStateOf(0f) }
    val index = rows.index(gap)
    val total = index.total
    val limit = (total - height).takeIf { it > 1f / ComposeLayout.density } ?: 0f
    val target = scroll.coerceAtMost(limit)
    val offset = if (scrollDuration > 0L) key(scrollKey) {
        motion(target, if (draggingScrollbar) 0L else scrollDuration, start = target).coerceIn(0f, limit)
    } else target
    val viewportModifier = modifier
        .then(viewport.modifier)
        .clipToBounds()
        .events(Events(scroll = { scroll = (scroll.coerceAtMost(limit) - it * scrollStep).coerceIn(0f, limit) }))
    Box(modifier = viewportModifier.fillMaxSize()) {
        val scrollable = limit > 0f && height > 0f
        val showOverlayScrollbar = overlayScrollbar && scrollable && (scrollbarVisible || draggingScrollbar)
        val overlayReveal = if (overlayScrollbar) {
            motion(
                if (showOverlayScrollbar) 1f else 0f,
                180L,
                start = if (showOverlayScrollbar) 1f else 0f,
                easing = Easing.EASE_OUT_CUBIC
            )
        } else 0f
        val channelWidth = 7.5f * scale
        val extraOverlayGutter = (channelWidth - contentHorizontalPadding).coerceAtLeast(0f) * overlayReveal
        val gutter = if (limit > 0f && !overlayScrollbar) scrollbarSpace else 0f
        VisibleRows(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    contentHorizontalPadding.dp,
                    0.dp,
                    (contentHorizontalPadding + gutter + extraOverlayGutter).dp,
                    0.dp
                ),
            rows = rows,
            height = height,
            offset = offset,
            index = index
        )
        if (edgeFadeColor != null && scrollable) {
            val topFade = (offset / (14f * scale)).coerceIn(0f, 1f)
            val bottomFade = ((limit - offset) / (14f * scale)).coerceIn(0f, 1f)
            if (topFade > 0.01f || bottomFade > 0.01f) {
                Canvas(modifier = Modifier.fillMaxSize()) { area ->
                    val clear = MD3Theme.withAlpha(edgeFadeColor, 0)
                    if (topFade > 0.01f) {
                        val fadeH = minOf(10f * scale, area.height * 0.25f)
                        val solid = MD3Theme.withAlpha(edgeFadeColor, (205 * topFade).toInt())
                        addRectGradient(area.x, area.y, area.width, fadeH, solid, clear, clear, solid)
                    }
                    if (bottomFade > 0.01f) {
                        val fadeH = minOf(12f * scale, area.height * 0.28f)
                        val solid = MD3Theme.withAlpha(edgeFadeColor, (220 * bottomFade).toInt())
                        addRectGradient(
                            area.x,
                            area.bottom() - fadeH,
                            area.width,
                            fadeH,
                            clear,
                            solid,
                            solid,
                            clear
                        )
                    }
                }
            }
        }
        if (overlayScrollbar) {
            val reveal = overlayReveal
            var scrollActive by remember(scrollKey) { mutableStateOf(false) }
            var lastTarget by remember(scrollKey) { mutableFloatStateOf(target) }
            LaunchedEffect(target) {
                if (abs(target - lastTarget) > 0.1f) {
                    lastTarget = target
                    if (scrollable) {
                        scrollActive = true
                        delay(650L)
                        scrollActive = false
                    }
                }
            }
            val trackHover = rememberHoverState()
            val interaction = motion(
                if (trackHover.hovered || draggingScrollbar) 1f else 0f,
                140L,
                easing = Easing.EASE_OUT_CUBIC
            )
            val activeBoost = motion(
                if (scrollActive || draggingScrollbar) 1f else 0f,
                180L,
                easing = Easing.EASE_OUT_CUBIC
            )
            var lastThumbY by remember(scrollKey) { mutableFloatStateOf(0f) }
            var lastThumbLength by remember(scrollKey) { mutableFloatStateOf(0f) }
            val trackInsetY = 4f * scale
            val trackHeight = (height - trackInsetY * 2f).coerceAtLeast(1f)
            if (scrollable) {
                val minThumb = minOf(22f * scale, trackHeight * 0.45f)
                val thumbLength = (trackHeight * (height / total)).coerceIn(minThumb, trackHeight)
                val travel = (trackHeight - thumbLength).coerceAtLeast(1f)
                lastThumbLength = thumbLength
                lastThumbY = trackInsetY + travel * (offset / limit).coerceIn(0f, 1f)
            }
            if (reveal > 0.01f && lastThumbLength > 0f) {
                val thumbLength = lastThumbLength
                val thumbY = lastThumbY
                val travel = (trackHeight - thumbLength).coerceAtLeast(1f)
                val track = remember { LayoutCoordinates() }
                val events = if (scrollable) Events(
                    acceptsPress = { it == InputConstants.MOUSE_BUTTON_LEFT },
                    press = { point, _ ->
                        val local = point.y - track.bounds.y - trackInsetY
                        val currentY = thumbY - trackInsetY
                        scrollbarGrab =
                            if (local in currentY..(currentY + thumbLength)) local - currentY else thumbLength * 0.5f
                        scroll = ((local - scrollbarGrab) / travel * limit).coerceIn(0f, limit)
                        draggingScrollbar = true
                    },
                    drag = { point, _ ->
                        if (draggingScrollbar) {
                            val local = point.y - track.bounds.y - trackInsetY
                            scroll = ((local - scrollbarGrab) / travel * limit).coerceIn(0f, limit)
                        }
                    },
                    release = { draggingScrollbar = false }
                ) else null
                val thumbWidth =
                    (2.0f + 0.25f * activeBoost + 0.55f * interaction + if (draggingScrollbar) 0.2f else 0f) * scale
                val resting = MD3Theme.withAlpha(
                    MD3Theme.ON_SURFACE_VARIANT,
                    ((105 + 55 * activeBoost) * reveal).toInt()
                )
                val emphasized = MD3Theme.withAlpha(
                    MD3Theme.PRIMARY,
                    ((205 + if (draggingScrollbar) 35 else 0) * reveal).toInt()
                )
                val thumbColor =
                    MD3Theme.lerp(resting, emphasized, maxOf(interaction, if (draggingScrollbar) 1f else 0f))
                val trackAlpha = ((12 + 18 * interaction) * reveal).toInt()
                val slideOffset = (1f - reveal) * 2.5f * scale
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .width(channelWidth.dp)
                        .fillMaxHeight()
                        .track(track)
                        .hoverable(trackHover)
                        .then(if (events != null) Modifier.events(events) else Modifier)
                        .drawBehind { area ->
                            // 轨道与滑块在独立留白通道内居中，左右均与圆角模块行和面板边缘留出呼吸间距。
                            val centerX = area.x + area.width * 0.5f + slideOffset
                            val trackW = maxOf(thumbWidth, 2.2f * scale)
                            if (trackAlpha > 1) {
                                val trackRect = Bounds(
                                    centerX - trackW * 0.5f,
                                    area.y + trackInsetY,
                                    trackW,
                                    trackHeight
                                )
                                fill(trackRect, MD3Theme.withAlpha(MD3Theme.ON_SURFACE, trackAlpha), trackW * 0.5f)
                            }
                            val thumbRect = Bounds(
                                centerX - thumbWidth * 0.5f,
                                area.y + thumbY,
                                thumbWidth,
                                thumbLength
                            )
                            fill(thumbRect, thumbColor, thumbWidth * 0.5f)
                        }
                )
            }
        } else if (gutter > 0f && height > 0f) {
            val length = height * height / total
            val y = (height - length) * offset / limit
            val track = remember { LayoutCoordinates() }
            val events = Events(
                acceptsPress = { it == InputConstants.MOUSE_BUTTON_LEFT },
                press = { point, _ ->
                    val local = point.y - track.bounds.y
                    scrollbarGrab = if (local in y..(y + length)) local - y else length / 2f
                    scroll = ((local - scrollbarGrab) / (height - length) * limit).coerceIn(0f, limit)
                    draggingScrollbar = true
                },
                drag = { point, _ ->
                    if (draggingScrollbar) scroll =
                        ((point.y - track.bounds.y - scrollbarGrab) / (height - length) * limit).coerceIn(0f, limit)
                },
                release = { draggingScrollbar = false }
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .width(gutter.dp)
                    .fillMaxHeight()
                    .track(track)
                    .events(events)
            ) {
                RoundRect(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(2.dp, length.dp)
                        .offset(y = y.dp),
                    color = MD3Theme.withAlpha(MD3Theme.OUTLINE, 64),
                    radius = 5.dp
                )
            }
        }
    }
}

private class Viewport {
    var height by mutableFloatStateOf(0f)
    val modifier = Placement { area ->
        (height != area.height).also { if (it) height = area.height }
    }
}

/** 只组合可见的稳定键，位置由列表节点按原有的亚像素排列规则计算。 */
@Composable
private fun VisibleRows(modifier: Modifier = Modifier, rows: Rows, height: Float, offset: Float, index: RowIndex) {
    val policy = LazyListPolicy(index, height, offset)
    Layout(
        modifier = modifier,
        measurePolicy = policy
    ) {
        for (i in policy.visible) {
            val item = rows.entries[i]
            key(item.id) { Box(modifier = Modifier.fillMaxSize()) { item.content(Modifier.fillMaxSize()) } }
        }
    }
}

@Composable
internal fun RowGroup(modifier: Modifier = Modifier, rows: Rows) {
    Column(
        modifier = modifier.clipToBounds(),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(rows.spacing.dp)
    ) {
        for (item in rows.entries) key(item.id) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .requiredHeight(item.height.dp)
            ) { item.content(Modifier.fillMaxSize()) }
        }
    }
}

/** 键盘选择按行滚动。只组合视口内的整行和两端的部分行，保留小数滚动量。 */
@Composable
internal fun FixedLazyColumn(
    modifier: Modifier = Modifier,
    count: Int,
    visibleCount: Int,
    itemHeight: Dp,
    gap: Dp,
    scroll: Float,
    scrollBy: (Float) -> Unit,
    itemKey: (Int) -> Any,
    content: @Composable (Int) -> Unit,
) {
    val limit = (count - visibleCount).coerceAtLeast(0)
    val offset = scroll.coerceIn(0f, limit.toFloat())
    val first = offset.toInt()
    val last = minOf(count, first + visibleCount + 1)
    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds(),
            events = Events(scroll = { scrollBy(-it) })
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .offset(y = ((first - offset) * (itemHeight.value + gap.value)).dp),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(gap)
            ) {
                for (index in first until last) key(itemKey(index)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .requiredHeight(itemHeight)
                    ) { content(index) }
                }
            }
        }
        if (limit > 0) {
            val track = remember { LayoutCoordinates() }
            val trackHover = rememberHoverState()
            var draggingScrollbar by remember { mutableStateOf(false) }
            var scrollbarGrab by remember { mutableFloatStateOf(0f) }
            var appliedOffset by remember { mutableFloatStateOf(offset) }
            val highlight = motion(if (draggingScrollbar || trackHover.hovered) 1f else 0f, 120L)
            fun thumbMetrics(trackHeight: Float): Pair<Float, Float>? {
                if (trackHeight <= 0f) return null
                val length = maxOf(22f, trackHeight * visibleCount / count).coerceAtMost(trackHeight)
                val travel = trackHeight - length
                return if (travel > 0f) length to travel else null
            }

            fun dragTo(localY: Float, travel: Float) {
                val target = ((localY - scrollbarGrab) / travel * limit).coerceIn(0f, limit.toFloat())
                val delta = target - appliedOffset
                if (delta != 0f) {
                    scrollBy(delta)
                    appliedOffset = target
                }
            }

            val events = Events(
                acceptsPress = { it == InputConstants.MOUSE_BUTTON_LEFT },
                press = { point, _ ->
                    val metrics = thumbMetrics(track.bounds.height) ?: return@Events
                    val (length, travel) = metrics
                    val local = point.y - track.bounds.y
                    val thumbY = travel * (offset / limit)
                    scrollbarGrab = if (local in thumbY..(thumbY + length)) local - thumbY else length * 0.5f
                    appliedOffset = offset
                    draggingScrollbar = true
                    dragTo(local, travel)
                },
                drag = { point, _ ->
                    if (!draggingScrollbar) return@Events
                    val (_, travel) = thumbMetrics(track.bounds.height) ?: return@Events
                    dragTo(point.y - track.bounds.y, travel)
                },
                release = { draggingScrollbar = false }
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .width(12.dp)
                    .fillMaxHeight()
                    .offset(x = 15.dp)
                    .track(track)
                    .hoverable(trackHover)
                    .events(events)
                    .drawBehind { area ->
                        val length = maxOf(22f, area.height * visibleCount / count).coerceAtMost(area.height)
                        val top = area.y + (area.height - length) * offset / limit
                        val barWidth = 4f + highlight
                        val color = MD3Theme.lerp(MD3Theme.OUTLINE, MD3Theme.PRIMARY, highlight)
                        fill(
                            Bounds(area.x + (area.width - barWidth) * 0.5f, top, barWidth, length),
                            color,
                            barWidth * 0.5f
                        )
                    }
            )
        }
    }
}
