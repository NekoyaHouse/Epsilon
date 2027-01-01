package com.github.epsilon.gui.panel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.graphics.text.IconMapping
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.screen.PlatformNoticeScreen
import com.github.epsilon.kernel.render.animation.Easing
import com.github.epsilon.managers.sound.SoundKey
import com.github.epsilon.managers.sound.SoundManager
import com.github.epsilon.settings.impl.EnumSetting
import com.mojang.blaze3d.platform.InputConstants
import kotlin.math.ceil
import com.github.epsilon.assets.i18n.EpsilonTranslations as Tr
import com.github.epsilon.gui.theme.MD3Theme as T

private const val BUTTON_HEIGHT = 20f
private const val BUTTON_GAP = 1f
private const val LABEL_SIZE = 6.5f
private const val CHECK_SPACE = 11f
private const val MENU_PADDING = 6f
private const val MENU_ROW = 24f
private const val MENU_GAP = 2f
internal const val MIN_MENU_HEIGHT = MENU_ROW + 2f * MENU_PADDING
private const val MENU_STEP = MENU_ROW + MENU_GAP
private const val MENU_RADIUS = T.SECTION_RADIUS - MENU_PADDING
private const val CONFIRM_MS = 90L
private const val EXIT_MS = 100L

/** Tab 按实际显示顺序切换枚举行，跳过嵌套分组内被裁剪的选项，保留模块搜索快捷键。 */
@Composable
internal fun PanelEnumNavigation() {
    val scene = LocalScene.current
    DisposableEffect(scene) {
        val previous = scene.shortcuts
        scene.shortcuts = { event ->
            (event.isCycleFocus && scene.focusEnum(event.hasShiftDown())) || previous?.invoke(event) == true
        }
        onDispose { scene.shortcuts = previous }
    }
}

private fun ComposeScene.focusEnum(backward: Boolean): Boolean {
    val visible = mutableListOf<Node>()
    fun collect(node: Node, clip: Bounds) {
        val region = node.bounds.intersect(clip)
        if (region.width <= 0f || region.height <= 0f) return
        if (node.input?.focusId is EnumSetting<*> && region.height >= node.bounds.height / 2) visible.add(node)
        else node.children.forEach { collect(it, region) }
    }
    collect(root, viewport)
    if (visible.isEmpty()) return false
    val index = visible.indexOf(focused)
    val next = if (backward) index.coerceAtLeast(0) - 1 else index + 1
    focus(visible[next.mod(visible.size)])
    return true
}

/** 按最长译文为每个选项预留勾选位置，选择变化不会挤动按钮或切换布局。 */
@Composable
internal fun PanelEnumRow(
    modifier: Modifier = Modifier,
    name: String,
    setting: EnumSetting<*>,
    selected: Enum<*>,
    measure: (String, Float) -> Float = { text, size -> textMetrics.getWidth(text, size) },
) {
    val line = remember { WidthState() }
    val labels = observe { List(setting.modes.size, setting::getTranslatedValueByIndex) }
    val widest = observe { labels.maxOf { measure(it, LABEL_SIZE) } }
    val nameWidth = observe { measure(name, 7.2f) }
    val buttonWidth = ceil(maxOf(34f, widest + CHECK_SPACE + 12f))
    val groupWidth = buttonWidth * labels.size + BUTTON_GAP * (labels.size - 1)
    val expanded = LocalActivePicker.current === setting
    val inline = !expanded && labels.size in 2..5 && groupWidth <= minOf(216f, line.width - nameWidth - 8f) &&
            setting.modes.all(setting::isModeSupportedUnchecked)
    val width = if (inline) groupWidth else ceil(widest + 26f).coerceIn(80f, 150f)
    val interaction = rememberHoverState()
    val hover = panelHover(interaction)
    val field = remember { LayoutCoordinates() }
    var focused by remember { mutableStateOf(false) }
    val scene = LocalScene.current
    val open = LocalOpenPicker.current
    fun show() {
        SoundManager.playInUi(SoundKey.SETTINGS_OPEN)
        open(setting, field.bounds)
    }

    val events = if (inline) null else Events(
        focusId = setting,
        acceptsPress = { it == InputConstants.MOUSE_BUTTON_LEFT || it == InputConstants.MOUSE_BUTTON_RIGHT },
        focus = { focused = it },
        press = { _, _ -> scene.focus(null); show() },
        key = { event ->
            val activate = !expanded && (event.isSelection || event.isDown || event.isUp)
            if (activate && !event.repeat()) show()
            activate
        },
    )
    Row(
        modifier = modifier
            .background(T.rowSurface(hover), T.CARD_RADIUS.dp)
            .padding(horizontal = T.ROW_CONTENT_INSET.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Layout(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .then(if (inline) Modifier else Modifier.hoverable(interaction))
                .then(line.modifier),
            measurePolicy = Linear(horizontal = Arrangement.spacedBy(6.dp), alignY = Alignment.CenterVertically),
            events = events
        ) {
            val supported = observe { setting.isModeSupportedUnchecked(selected) }
            SettingLabel(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                name = name,
                size = 7.2f,
                color = T.TEXT_PRIMARY,
                requirement = if (supported) null else observe { Tr.PlatformOnly.BADGE.getTranslatedName() }
            )
            if (inline) EnumButtons(
                modifier = Modifier
                    .width(width.dp)
                    .fillMaxHeight()
                    .hoverable(interaction),
                setting = setting,
                labels = labels,
                selected = selected,
                width = buttonWidth
            )
            else EnumField(
                modifier = Modifier
                    .widthAtMost(width.dp, 0.56f)
                    .height(BUTTON_HEIGHT.dp)
                    .alignToPixels(LocalPanelPixelScale.current)
                    .track(field),
                value = labels[selected.ordinal],
                hover = hover,
                active = focused || expanded,
                expanded = expanded
            )
        }
        SettingResetButton { setting.reset() }
    }
}

private fun <E : Enum<E>> choose(setting: EnumSetting<E>, index: Int): Boolean {
    val mode = setting.modes[index]
    if (!setting.isModeSupported(mode)) {
        PlatformNoticeScreen.showOption(setting, mode)
        return false
    }
    if (mode !== setting.value) {
        SoundManager.playInUi(SoundKey.SETTINGS_CLOSE)
        setting.setMode(mode)
    }
    return true
}

@Composable
private fun EnumButtons(
    modifier: Modifier = Modifier,
    setting: EnumSetting<*>,
    labels: List<String>,
    selected: Enum<*>,
    width: Float,
) {
    val slots = remember(labels.size) { List(labels.size) { LayoutCoordinates() } }
    var cursor by remember { mutableIntStateOf(-1) }
    var pressed by remember { mutableIntStateOf(-1) }
    Box(
        modifier = modifier,
        events = Events(
            focusId = setting,
            acceptsPress = { it == InputConstants.MOUSE_BUTTON_LEFT },
            focus = { cursor = if (it) 0 else -1 },
            press = { point, _ ->
                cursor = -1
                pressed = slots.indexOfFirst { point in it.bounds }
                if (pressed >= 0) choose(setting, pressed)
            },
            release = { pressed = -1 },
            key = { event ->
                val from = if (cursor < 0) selected.ordinal else cursor
                when {
                    event.isLeft || event.isUp -> cursor = (from - 1).mod(labels.size)
                    event.isRight || event.isDown -> cursor = (from + 1).mod(labels.size)
                    event.isSelection -> if (!event.repeat()) choose(setting, from)
                    else -> return@Events false
                }
                true
            },
        )
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(BUTTON_GAP.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            for ((i, slot) in slots.withIndex()) {
                val active = expansion(i == selected.ordinal, 160L)
                val press = expansion(pressed == i, 90L)
                val interaction = rememberHoverState()
                val hover = panelHover(interaction)
                Box(
                    modifier = Modifier
                        .width(width.dp)
                        .fillMaxHeight()
                        .track(slot)
                        .hoverable(interaction),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(BUTTON_HEIGHT.dp)
                    ) { box ->
                        val full = box.height / 2f
                        val inner = 4f + (full - 4f) * active
                        val left = (if (i == 0) full else inner) * (1f - press * 0.5f)
                        val right = (if (i == slots.lastIndex) full else inner) * (1f - press * 0.5f)
                        val ink = if (active < 0.5f) T.TEXT_PRIMARY else T.ON_PRIMARY
                        val base = T.lerp(T.SURFACE_CONTAINER_HIGHEST, T.PRIMARY, active)
                        addRoundRect(
                            box.x, box.y, box.width, box.height, left, right, right, left,
                            T.lerp(base, ink, maxOf(hover * T.HOVER_OPACITY, press * T.PRESSED_OPACITY))
                        )
                        if (i == cursor) innerOutline(box.inset(1.25f), (left + right) / 2f, 1f, ink)
                        val text = labels[i]
                        val mark = CHECK_SPACE * active
                        val content =
                            ComposeLayout.box(
                                box,
                                textMetrics.getWidth(text, LABEL_SIZE) + mark,
                                box.height,
                                Alignment.Center
                            )
                        if (active > 0f) caption(
                            content.copy(width = 9f * active), IconMapping.CHECK,
                            9f * active, ink, icon = true
                        )
                        caption(content.copy(x = content.x + mark, width = content.width - mark), text, LABEL_SIZE, ink)
                    }
                }
            }
        }
    }
}

@Composable
private fun EnumField(
    modifier: Modifier = Modifier,
    value: String,
    hover: Float,
    active: Boolean,
    expanded: Boolean
) {
    Row(
        modifier = modifier
            .background(T.filledFieldSurface(active, hover), T.CONTROL_RADIUS.dp)
            .border(if (active) 1.dp else 0.65.dp, T.filledFieldIndicator(active, hover), T.CONTROL_RADIUS.dp)
            .padding(horizontal = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            text = value,
            size = LABEL_SIZE,
            color = T.filledFieldContent(active),
            alignment = Alignment.CenterStart,
            ellipsis = true
        )
        Icon(
            modifier = Modifier
                .width(11.dp)
                .fillMaxHeight(),
            glyph = if (expanded) IconMapping.ARROW_DROP_UP else IconMapping.ARROW_DROP_DOWN,
            size = 11f,
            color = if (active) T.PRIMARY else T.TEXT_SECONDARY
        )
    }
}

/** 初始高度按触发控件同一侧可容纳的完整行计算，手动缩放后至少保留一行。 */
internal fun enumMenuHeight(frame: Bounds, anchor: Bounds, count: Int): Float {
    val limit = frame.inset(T.PANEL_VIEWPORT_INSET)
    val space = maxOf(anchor.y - limit.y, limit.bottom() - anchor.bottom()) - 4f
    val visible = ((space - 2f * MENU_PADDING + MENU_GAP) / MENU_STEP).toInt().coerceIn(1, 5)
    return minOf(count, visible) * MENU_STEP - MENU_GAP + 2f * MENU_PADDING
}

@Composable
internal fun PanelEnumMenu(
    window: FloatingWindow, anchor: Bounds, setting: EnumSetting<*>, opening: Float, dismiss: () -> Unit,
) {
    val scene = LocalScene.current
    val viewport = remember { LayoutCoordinates() }
    val selected = observe { setting.value }
    var cursor by remember { mutableIntStateOf(if (scene.focused?.input?.focusId === setting) 0 else -1) }
    val scroll = remember { mutableFloatStateOf(0f) }
    val closeWithFocus = remember(setting) {
        {
            dismiss()
            scene.focus(scene.root.findFocus(setting))
        }
    }
    // 立即应用值，保留菜单完成勾选和退场。键盘确认后再将焦点交回触发控件。
    var finish by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun confirm(index: Int, close: () -> Unit) {
        if (finish != null) return
        if (choose(setting, index)) finish = close else dismiss()
    }

    val cancel = remember { { if (finish == null) closeWithFocus() } }
    PopupShortcuts(cancel) { event ->
        if (finish != null) return@PopupShortcuts
        val last = setting.modes.lastIndex
        when {
            event.isDown -> cursor = (cursor + 1).coerceAtMost(last)
            event.isUp -> cursor = (cursor - 1).coerceAtLeast(0)
            event.key() == InputConstants.KEY_HOME -> cursor = 0
            event.key() == InputConstants.KEY_END -> cursor = last
            event.isSelection && !event.repeat() && cursor >= 0 -> {
                confirm(cursor, closeWithFocus)
                return@PopupShortcuts
            }

            else -> return@PopupShortcuts
        }
        val top = cursor * MENU_STEP
        scroll.floatValue = scroll.floatValue.coerceIn(top - (viewport.bounds.height - MENU_ROW).coerceAtLeast(0f), top)
    }
    val confirming = finish != null
    val exit = if (confirming) motion(1f, EXIT_MS, delay = CONFIRM_MS, easing = Easing.SMOOTH_STEP) else 0f
    if (exit >= 1f) SideEffect { finish?.invoke() }
    val visibility = opening * (1f - exit)
    val parent = LocalEntrance.current
    // 以触发框为缩放中心，保留 Panel 自身的入场变换，向上、向下展开时均朝原处收起。
    val shrink = parent.scale * 0.08f * (1f - visibility)
    val transform = Entrance(
        parent.scale - shrink,
        parent.x + (anchor.x + anchor.width / 2f) * shrink,
        parent.y + (anchor.y + anchor.height / 2f) * shrink,
        parent.alpha * visibility
    )
    CompositionLocalProvider(LocalEntrance provides transform) {
        PopupCard(window, opening, menu = true) {
            EnumOptions(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(MENU_PADDING.dp)
                    .track(viewport),
                setting = setting,
                selected = selected,
                scroll = scroll,
                cursor = if (confirming) -1 else cursor,
                confirming = confirming
            ) {
                confirm(it, dismiss)
            }
        }
    }
    if (confirming) CompositionLocalProvider(LocalEntrance provides Entrance.None) {
        Box(
            modifier = Modifier.fillMaxSize(),
            events = Events(press = { _, _ -> }, scroll = {})
        )
    }
}

@Composable
private fun EnumOptions(
    modifier: Modifier = Modifier,
    setting: EnumSetting<*>,
    selected: Enum<*>,
    scroll: MutableFloatState,
    cursor: Int,
    confirming: Boolean,
    select: (Int) -> Unit,
) {
    val rows = Rows(spacing = MENU_GAP, itemHeight = MENU_ROW)
    for ([index, mode] in setting.modes.withIndex()) rows.item(mode) { row ->
        val active = mode === selected
        val supported = setting.isModeSupportedUnchecked(mode)
        val interaction = rememberHoverState()
        val hover = motion(if (!confirming && interaction.hovered) 1f else 0f, 100L)
        val selection = expansion(active && supported, CONFIRM_MS, Easing.EASE_OUT_CUBIC)
        val checkScale =
            if (active && confirming) motion(1f, CONFIRM_MS, start = 0.5f, easing = Easing.EASE_OUT_BACK) else 1f
        val label = observe { setting.getTranslatedValueByIndex(index) }
        val ink = if (selection >= 0.5f) T.ON_PRIMARY else T.TEXT_PRIMARY
        val surface = T.lerp(T.SURFACE_CONTAINER_HIGHEST, T.PRIMARY, selection)
        Box(
            modifier = row
                .hoverable(interaction)
                .clickable { select(index) }
                .background(T.hoverSurface(surface, ink, hover), MENU_RADIUS.dp)
        ) {
            if (cursor == index) Spacer(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(1.dp)
                    .border(1.dp, if (active) ink else T.PRIMARY, (MENU_RADIUS - 1f).dp)
            )
            if (active) Icon(
                modifier = Modifier
                    .padding(horizontal = 6.dp)
                    .width(12.dp)
                    .fillMaxHeight(),
                glyph = IconMapping.CHECK,
                size = 11f * checkScale,
                color = ink
            )
            SettingLabel(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(22.dp, 0.dp, 6.dp, 0.dp),
                name = label,
                size = LABEL_SIZE,
                color = ink,
                requirement = if (supported) null else observe { Tr.PlatformOnly.BADGE.getTranslatedName() }
            )
        }
    }
    PlaceRows(
        modifier = modifier,
        rows = rows,
        scrollbarSpace = 6f,
        scrollStep = MENU_STEP,
        scrollState = scroll
    )
}
