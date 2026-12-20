package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.epsilon.graphics.render2d.Canvas2D
import com.github.epsilon.gui.panel.utils.IMEFocusHelper
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.kernel.client.KeybindUtils
import com.mojang.blaze3d.platform.InputConstants
import java.awt.Color

internal val LocalColorScheme = staticCompositionLocalOf { MD3Theme.colors }

/** 主题变化时使整个界面的颜色读取失效，同时保留滚动、输入和弹窗状态。 */
@Composable
internal fun ProvideTheme(content: @Composable () -> Unit) {
    val scheme = observe { MD3Theme.colors }
    CompositionLocalProvider(LocalColorScheme provides scheme, content = content)
}

internal fun Canvas2D.fill(area: Bounds, color: Color, radius: Float = 5f) {
    addRoundRect(area.x, area.y, area.width, area.height, minOf(radius, area.height / 2, area.width / 2), color)
}

internal fun Canvas2D.label(area: Bounds, value: String, color: Color, size: Float = 7f) {
    val font = minOf(size, area.height * 0.43f)
    addText(value, area.x + minOf(5f, area.width * 0.12f), area.y + (area.height - font) / 2f, font, color)
}

@Composable
internal fun Button(
    modifier: Modifier = Modifier,
    title: String,
    active: Boolean = false,
    click: (Int) -> Unit
) {
    val colors = LocalColorScheme.current
    val bg = if (active) colors.primary.color else colors.surfaceContainer
    val fg = if (active) colors.primary.onColor else colors.onSurface
    Control(
        modifier = modifier,
        events = Events(press = { _, button -> click(button) })
    ) { fill(it, bg); label(it, title, fg) }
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
    paint: (Canvas2D.(Bounds, String, Int?) -> Unit)? = null,
    change: (String) -> Unit,
) {
    val host = LocalScene.current
    var focused by remember { mutableStateOf(false) }
    var cursor by remember { mutableIntStateOf(value.length) }
    val index = cursor.coerceIn(0, value.length)
    val colors = LocalColorScheme.current
    val color = if (focused) colors.primary.color else colors.onSurface
    Control(
        modifier = modifier,
        events = Events(
            focusId = focusId,
            press = { _, _ -> cursor = value.length },
            focus = {
                focused = it
                if (it) IMEFocusHelper.activate() else IMEFocusHelper.deactivate()
                onFocusChange?.invoke(it)
            },
            key = { event ->
                when (event.key()) {
                    InputConstants.KEY_ESCAPE -> dismiss?.invoke() ?: host.focus(null)
                    InputConstants.KEY_RETURN -> submit?.invoke() ?: host.focus(null)
                    InputConstants.KEY_LEFT -> if (index > 0) cursor = value.offsetByCodePoints(index, -1)
                    InputConstants.KEY_RIGHT -> if (index < value.length) cursor = value.offsetByCodePoints(index, 1)
                    InputConstants.KEY_HOME -> cursor = 0
                    InputConstants.KEY_END -> cursor = value.length
                    InputConstants.KEY_BACKSPACE -> if (index > 0) {
                        cursor = value.offsetByCodePoints(index, -1)
                        change(value.removeRange(cursor, index))
                    }

                    InputConstants.KEY_DELETE -> if (index < value.length) {
                        change(value.removeRange(index, value.offsetByCodePoints(index, 1)))
                    }
                }
                true
            },
            text = {
                change(value.take(index) + it + value.drop(index))
                cursor = index + it.length
            }
        ),
        paint = {
            val display = if (focused) value.take(index) + "|" + value.drop(index) else value.ifBlank { hint }
            if (paint != null) paint(it, display, if (focused) index else null) else {
                fill(it, MD3Theme.SURFACE_DIM)
                label(it, display, color)
            }
        }
    )
}

@Composable
internal fun Binding(
    modifier: Modifier = Modifier,
    code: Int,
    size: Float = 7f,
    toggleMode: (() -> Unit)? = null,
    clearOnEscape: Boolean = false,
    paint: (Canvas2D.(Bounds, String, Boolean) -> Unit)? = null,
    update: (Int) -> Unit,
) {
    val host = LocalScene.current
    var listening by remember { mutableStateOf(false) }
    val text = if (listening) "…" else KeybindUtils.format(code)
    val colors = LocalColorScheme.current
    val color = if (listening) colors.primary.color else colors.onSurface
    Control(
        modifier = modifier,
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
        paint = {
            if (paint != null) paint(it, text, listening) else {
                fill(it, if (listening) MD3Theme.PRIMARY_CONTAINER else MD3Theme.SURFACE_CONTAINER_HIGHEST)
                caption(it, text, size, color)
            }
        }
    )
}

@Composable
internal fun Slider(
    modifier: Modifier = Modifier,
    title: String,
    progress: Float,
    deferred: Boolean = false,
    trackInset: Float = 0f,
    onDragChange: ((Boolean) -> Unit)? = null,
    paint: (Canvas2D.(Bounds, Float) -> Unit)? = null,
    update: (Float) -> Unit,
) {
    val coordinates = remember { LayoutCoordinates() }
    var pending by remember { mutableStateOf<Float?>(null) }
    val apply = { point: Offset ->
        val range = coordinates.bounds.inset(trackInset)
        val next = ((point.x - range.x) / range.width.coerceAtLeast(1f)).coerceIn(0f, 1f)
        if (deferred) pending = next else update(next)
    }
    val fill = pending ?: progress.coerceIn(0f, 1f)
    val colors = LocalColorScheme.current
    val accent = colors.primary.color
    val text = colors.onSurface
    Control(
        modifier = modifier.track(coordinates),
        events = Events(
            press = { point, _ -> onDragChange?.invoke(true); apply(point) },
            drag = { point, _ -> apply(point) },
            release = { onDragChange?.invoke(false); pending?.let(update); pending = null }
        ),
        paint = {
            if (paint != null) paint(it, fill) else {
                fill(it, MD3Theme.SURFACE_CONTAINER)
                label(it, title, text)
                addRect(it.x, it.bottom() - 2f, it.width * fill, 2f, accent)
            }
        }
    )
}

internal const val ROW_GAP = 3f

internal class Rows(val scale: Float = 1f, val spacing: Float = ROW_GAP, private val itemHeight: Float = 21f) {
    internal class Item(val id: Any, val height: Float, val content: @Composable (Modifier) -> Unit)

    val entries = ArrayList<Item>()
    fun height(gap: Float = spacing) =
        entries.sumOf { it.height.toDouble() }.toFloat() + gap * (entries.size - 1).coerceAtLeast(0)

    /** 从上到下揭示子列表，末行使用同一裁剪区限制绘制和点击。 */
    fun reveal(children: Rows, progress: Float) {
        if (progress >= 1f) {
            entries.addAll(children.entries)
            return
        }
        var remaining = children.height() * progress
        for (entry in children.entries) {
            if (remaining <= 0f) break
            if (remaining >= entry.height) entries.add(entry)
            else entries.add(Item(entry.id, remaining) { slot ->
                Box(modifier = slot.clipToBounds()) {
                    entry.content(
                        Modifier
                            .fillMaxWidth()
                            .requiredHeight(entry.height.dp)
                    )
                }
            })
            remaining -= entry.height + children.spacing
        }
    }

    fun item(id: Any, height: Float = itemHeight, content: @Composable (Modifier) -> Unit) {
        entries.add(Item(id, height * scale, content))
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
) {
    val viewport = remember { Viewport() }
    val height = viewport.height
    var scroll by scrollState
    var draggingScrollbar by remember(scrollKey) { mutableStateOf(false) }
    var scrollbarGrab by remember(scrollKey) { mutableFloatStateOf(0f) }
    val total = rows.height(gap)
    val limit = (total - height).takeIf { it > 1f / ComposeLayout.density } ?: 0f
    val target = scroll.coerceAtMost(limit)
    val offset = if (scrollDuration > 0L) key(scrollKey) {
        motion(target, scrollDuration, start = target).coerceIn(0f, limit)
    } else target
    val viewportModifier = modifier
        .then(viewport.modifier)
        .clipToBounds()
        .events(Events(scroll = { scroll = (scroll.coerceAtMost(limit) - it * scrollStep).coerceIn(0f, limit) }))
    Box(modifier = viewportModifier.fillMaxSize()) {
        val gutter = if (limit > 0f) scrollbarSpace else 0f
        VisibleRows(
            modifier = Modifier
                .fillMaxSize()
                .padding(0.dp, 0.dp, gutter.dp, 0.dp),
            rows = rows,
            height = height,
            offset = offset,
            gap = gap
        )
        if (gutter > 0f && height > 0f) {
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
                Canvas(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(2.dp, length.dp)
                        .offset(y = y.dp)
                ) {
                    fill(it, MD3Theme.withAlpha(MD3Theme.OUTLINE, 64))
                }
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
private fun VisibleRows(modifier: Modifier = Modifier, rows: Rows, height: Float, offset: Float, gap: Float) {
    val policy = LazyListPolicy(rows.entries.map { it.height }, height, offset, gap)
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
            Canvas(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .width(4.dp)
                    .fillMaxHeight()
                    .offset(x = 11.dp)
            ) { track ->
                val length = maxOf(22f, track.height * visibleCount / count)
                val top = track.y + (track.height - length) * offset / limit
                fill(track.copy(y = top, height = length), MD3Theme.OUTLINE, 2f)
            }
        }
    }
}
