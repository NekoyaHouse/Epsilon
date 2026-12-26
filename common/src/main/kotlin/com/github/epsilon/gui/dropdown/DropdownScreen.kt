package com.github.epsilon.gui.dropdown

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import com.github.epsilon.Constants
import com.github.epsilon.graphics.render2d.Canvas2D
import com.github.epsilon.graphics.text.IconMapping
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.kernel.render.animation.Easing
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.ClientSetting
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.input.KeyEvent
import java.awt.Color
import kotlin.math.abs
import kotlin.math.roundToInt
import com.github.epsilon.assets.i18n.EpsilonTranslations as Tr

object DropdownScreen : ComposeScreen("DropdownGui") {
    /**
     * 重置 Dropdown GUI 的面板位置与展开/显示状态，并清除已持久化的布局文件。
     */
    fun resetLayout(): Boolean = DropdownLayoutState.reset()

    @Composable
    internal override fun Content(bounds: Bounds) {
        var showInfo by remember { mutableStateOf(false) }
        SettingPopupHost(bounds) {
            DropdownMouseShortcut(observe { ClientSetting.guiKeybind }, ::onClose) {
                CompositionLocalProvider(LocalHoverBlocker provides if (showInfo) bounds else LocalHoverBlocker.current) {
                    WorkspaceContent(bounds) { showInfo = true }
                }
            }
        }
        if (showInfo) InfoPopup(bounds) { showInfo = false }
    }

    @Composable
    private fun InfoPopup(bounds: Bounds, dismiss: () -> Unit) {
        PopupShortcuts(dismiss)
        val viewport = bounds.inset(6f)
        var adjusted by remember { mutableStateOf<Bounds?>(null) }
        val minimum = Size(224f, 208f)
        val initial = viewport.box(Modifier.size(minimum.width.dp, minimum.height.dp), Alignment.Center)
        val window = FloatingWindow(adjusted ?: initial, viewport, minimum) { adjusted = it }
        Box(
            modifier = Modifier.fillMaxSize(),
            events = Events(press = { _, _ -> dismiss() }, scroll = {})
        )
        PopupCard(window, motion(1f, 160L)) {
            EpsilonInfo(Modifier.fillMaxSize(), dismiss)
        }
    }

    @Composable
    private fun WorkspaceContent(bounds: Bounds, openInfo: () -> Unit) {
        val host = LocalScene.current
        val searchId = remember { Any() }
        var query by remember { mutableStateOf("") }
        val main = remember { DropdownPanel("main") }
        val panels = remember {
            val windows = ModuleGroup.categories.map { DropdownPanel(it.id) } + main
            DropdownLayoutState.load(windows)
            main.isVisible = true
            windows
        }
        val order = remember { panels.toMutableStateList() }
        DisposableEffect(host) {
            DropdownLayoutState.attach(panels)
            host.shortcuts = { event ->
                when {
                    event.key() == InputConstants.KEY_F && event.hasControlDown() -> {
                        host.focus(host.root.findFocus(searchId))
                        true
                    }

                    event.isEscape && query.isNotEmpty() -> {
                        if (!event.repeat()) query = ""
                        true
                    }

                    event.isEscape && main.page != null -> {
                        if (!event.repeat()) main.page = null
                        true
                    }

                    else -> event.handleDropdownClose(ClientSetting.guiKeybind, ::onClose)
                }
            }
            onDispose {
                host.shortcuts = null
                DropdownLayoutState.save(panels)
                DropdownLayoutState.detach(panels)
            }
        }
        val inner = bounds.inset(minOf(DropdownTheme.PANEL_MARGIN_X, bounds.height * 0.045f))
        var searchFocused by remember { mutableStateOf(false) }
        val searchActive = searchFocused || query.isNotEmpty()
        val searchExpand = motion(
            if (searchActive) 1f else 0f,
            DropdownTheme.ANIM_SEARCH,
            start = if (searchActive) 1f else 0f,
            easing = Easing.EASE_OUT_CUBIC
        )
        val baseSearch = inner.box(
            Modifier.size(DropdownTheme.SEARCH_WIDTH.dp, DropdownTheme.SEARCH_HEIGHT.dp), Alignment.TopCenter
        )
        val searchWidth =
            minOf(inner.width, DropdownTheme.SEARCH_WIDTH + DropdownTheme.SEARCH_EXPAND_WIDTH * searchExpand)
        val search = inner.box(
            Modifier.size(searchWidth.dp, DropdownTheme.SEARCH_HEIGHT.dp), Alignment.TopCenter
        )
        val top = minOf(inner.bottom(), baseSearch.bottom() + DropdownTheme.SEARCH_GAP)
        val workspace = inner.copy(y = top, height = inner.bottom() - top)
        // 浮动面板仍可贴边，标题栏始终留在搜索框下方。
        val viewport = bounds.copy(y = top, height = bounds.bottom() - top)
        val entrance = remember { DropdownEntrance(panels) }
        val time = entrance.time()
        val overlay = entrance.transform(bounds, entrance.progress(time))
        val visible = panels.filter { it.isVisible }
        val maxHeight = bounds.height * observe { ClientSetting.dropdownHeightPercent } / 100f
        val lists = mutableMapOf<DropdownPanel, Rows>()
        val heights = ArrayList<Float>()
        val opening = ArrayList<Float>()
        val panelSearchMatch = mutableMapOf<DropdownPanel, Float>()
        val panelTitleMatch = mutableMapOf<DropdownPanel, Float>()
        val panelDimAlpha = mutableMapOf<DropdownPanel, Float>()
        val trimmedQuery = query.trim()
        val searching = trimmedQuery.isNotEmpty()
        val matchedModules = HashSet<Module>()
        var draggingPanel by remember { mutableStateOf<DropdownPanel?>(null) }
        var currentSnap by remember { mutableStateOf(DropdownGridSnap.SnapResult.none()) }
        val activeDragging = draggingPanel?.takeIf { it.isVisible }
        val gridMode = observe { ClientSetting.dropdownGrid }
        val gridSize = observe { ClientSetting.dropdownGridSize }.coerceIn(4, 40).toFloat()
        val snapEnabled = observe { ClientSetting.dropdownSnap }
        val snapDistance = observe { ClientSetting.dropdownSnapDistance }.coerceIn(2, 16).toFloat()
        val shouldShowGrid = when (gridMode) {
            ClientSetting.DropdownGridMode.Off -> false
            ClientSetting.DropdownGridMode.Drag -> activeDragging != null
            ClientSetting.DropdownGridMode.Always -> true
        }
        val gridInitial = remember {
            if (ClientSetting.dropdownGrid == ClientSetting.DropdownGridMode.Always) 1f else 0f
        }
        val gridProgress =
            motion(if (shouldShowGrid) 1f else 0f, 160L, start = gridInitial, easing = Easing.EASE_OUT_SINE)
        for (panel in visible) key(panel) {
            val group = panel.group
            val spacing = when {
                group != null -> 0f
                panel.page != null -> 4f
                else -> DropdownTheme.SETTING_GAP
            }
            val rows = Rows(spacing = spacing, itemHeight = DropdownTheme.MODULE_HEIGHT)
            val progress = expansion(panel.isOpened, DropdownTheme.ANIM_OPEN)
            opening.add(progress)
            var hasMatches = true
            var titleMatches = false
            if (group != null) {
                val allModules = filtered(group, "")
                titleMatches = searching && observe { group.matchesTitle(trimmedQuery) }
                val queryText = if (titleMatches) "" else trimmedQuery
                val hits = observe { allModules.filter { it.matchesQuery(queryText) } }
                if (searching) matchedModules.addAll(hits)
                hasMatches = !searching || hits.isNotEmpty()
                if (progress > 0f) key(panel.page) {
                    rows.DropdownModules(panel, allModules, queryText)
                }
            } else if (progress > 0f) key(panel.page) {
                when (panel.page) {
                    DropdownPage.Friends -> rows.DropdownFriends()
                    DropdownPage.Config -> rows.DropdownConfigs()
                    else -> {
                        rows.Shortcuts(panels) { main.page = it }
                        rows.DropdownSettings(ClientSetting)
                    }
                }
            }
            val contentReveal = motion(
                if (hasMatches) 1f else 0f,
                DropdownTheme.ANIM_SEARCH,
                start = if (hasMatches) 1f else 0f,
                easing = Easing.EASE_OUT_CUBIC
            )
            val matchGlow = motion(
                if (searching && group != null && hasMatches) 1f else 0f,
                DropdownTheme.ANIM_SEARCH,
                start = if (searching && group != null && hasMatches) 1f else 0f,
                easing = Easing.EASE_OUT_CUBIC
            )
            val titleGlow = motion(
                if (titleMatches) 1f else 0f,
                DropdownTheme.ANIM_SEARCH,
                start = if (titleMatches) 1f else 0f,
                easing = Easing.EASE_OUT_CUBIC
            )
            val targetDim = when {
                !searching -> 1f
                group != null && hasMatches -> 1f
                group != null -> 0.45f
                else -> 0.62f
            }
            val dimAlpha =
                motion(targetDim, DropdownTheme.ANIM_SEARCH, start = targetDim, easing = Easing.EASE_OUT_CUBIC)
            panelSearchMatch[panel] = matchGlow
            panelTitleMatch[panel] = titleGlow
            panelDimAlpha[panel] = dimAlpha
            val limit = observe {
                when {
                    group != null -> ClientSetting.dropdownCategoryMaxHeight
                    panel.page != null -> ClientSetting.dropdownUtilityMaxHeight
                    else -> ClientSetting.dropdownMainMaxHeight
                }
            }
            lists[panel] = rows
            heights.add(rows.dropdownHeight(panel, minOf(limit.toFloat(), maxHeight), progress, contentReveal))
        }
        val placements = ComposeLayout.windows(
            workspace, heights, visible.map { it.position }, visible.indexOf(main), viewport
        )
        SideEffect {
            if (workspace.width > 0f && workspace.height > 0f) {
                visible.forEachIndexed { index, visiblePanel ->
                    if (visiblePanel.position == null) {
                        val current = placements[index]
                        visiblePanel.position = Offset(current.x, current.y)
                    }
                }
            }
        }
        DropdownGridOverlay(gridSize, gridProgress * entrance.gridProgress(time))
        CompositionLocalProvider(LocalEntrance provides overlay) { DropdownHints(inner, baseSearch) }
        for (panel in order.filter { it.isVisible }) key(panel) {
            val index = visible.indexOf(panel)
            val slot = placements[index]
            val t = entrance.progress(time, panel)
            val reveal = entrance.reveal(t)
            val area = slot.copy(y = slot.y - (1f - reveal) * 10f, height = slot.height * reveal)
            val events = panel.headerEvents(
                area = area,
                workspace = viewport,
                onTitleClick = if (panel === main) openInfo else null,
                raise = {
                    if (order.last() !== panel) {
                        order.remove(panel); order.add(panel)
                    }
                },
                onDragStart = {
                    visible.forEachIndexed { index, visiblePanel ->
                        if (visiblePanel.position == null) {
                            val current = placements[index]
                            visiblePanel.position = Offset(current.x, current.y)
                        }
                    }
                    draggingPanel = panel
                    currentSnap = DropdownGridSnap.SnapResult(slot.x, slot.y, null, null)
                },
                resolveDrag = { raw ->
                    val clamped = slot.at(raw, viewport)
                    val result = if (snapEnabled && !isSnapBypassed()) {
                        val otherRects = visible.indices.mapNotNull { i ->
                            if (visible[i] !== panel) placements[i] else null
                        }
                        DropdownGridSnap.compute(
                            draggingRect = clamped,
                            otherRects = otherRects,
                            viewport = viewport,
                            gridSize = gridSize,
                            snapDistance = snapDistance,
                        )
                    } else {
                        DropdownGridSnap.SnapResult(clamped.x, clamped.y, null, null)
                    }
                    draggingPanel = panel
                    currentSnap = result
                    Offset(result.x, result.y)
                },
                onDragEnd = {
                    if (draggingPanel === panel) {
                        draggingPanel = null
                        currentSnap = DropdownGridSnap.SnapResult.none()
                    }
                },
            )
            val panelTransform = entrance.transform(slot, t)
            val dim = panelDimAlpha[panel] ?: 1f
            CompositionLocalProvider(LocalEntrance provides panelTransform.copy(alpha = panelTransform.alpha * dim)) {
                Box(
                    modifier = Modifier
                        .offset(area.x.dp, area.y.dp)
                        .size(area.width.dp, area.height.dp)
                ) {
                    DropdownCard(
                        modifier = Modifier.fillMaxSize(),
                        panel = panel,
                        rows = lists.getValue(panel),
                        query = query,
                        events = events,
                        openProgress = opening[index],
                        searchMatch = panelSearchMatch[panel] ?: 0f,
                        titleMatch = panelTitleMatch[panel] ?: 0f
                    )
                }
            }
        }
        val draggingSlot = activeDragging?.let { panel ->
            visible.indexOf(panel).takeIf { it >= 0 }?.let { placements[it] }
        }
        if (draggingSlot != null) {
            DropdownSnapOverlay(draggingSlot, currentSnap)
        }
        CompositionLocalProvider(LocalEntrance provides overlay) {
            DropdownSearch(
                modifier = Modifier
                    .offset(search.x.dp, search.y.dp)
                    .size(search.width.dp, search.height.dp),
                value = query,
                focusId = searchId,
                matchCount = if (searching) matchedModules.size else -1,
                onFocusChange = { searchFocused = it }
            ) {
                query = it
            }
        }
    }
}

internal inline fun KeyEvent.handleDropdownClose(guiKeybind: Int, close: () -> Unit): Boolean {
    if (isEscape && repeat()) return true
    if (key() <= 0 || key() != guiKeybind) return false
    if (!repeat()) close()
    return true
}

@Composable
internal fun DropdownMouseShortcut(
    guiKeybind: Int, close: () -> Unit, content: @Composable () -> Unit,
) {
    val button = guiKeybind.takeIf(KeybindUtils::isMouseButton)?.let(KeybindUtils::decodeMouseButton)
    val events = button?.let { code ->
        Events(acceptsPress = { it == code }, press = { _, _ -> close() })
    }
    if (button != null && button < InputConstants.MOUSE_BUTTON_4) Box(
        modifier = Modifier.fillMaxSize(),
        events = events
    )
    content()
    if (button != null && button >= InputConstants.MOUSE_BUTTON_4) Box(
        modifier = Modifier.fillMaxSize(),
        events = events
    )
}

@Composable
internal fun DropdownPanel.headerEvents(
    area: Bounds,
    workspace: Bounds,
    onTitleClick: (() -> Unit)? = null,
    raise: () -> Unit = {},
    onDragStart: () -> Unit = {},
    resolveDrag: (Offset) -> Offset = { raw ->
        val moved = area.at(raw, workspace)
        Offset(moved.x, moved.y)
    },
    onDragEnd: () -> Unit = {},
): Events {
    var titlePressed by remember(this) { mutableStateOf(false) }
    var grab by remember(this) { mutableStateOf<Offset?>(null) }
    return Events(
        press = { point, button ->
            if (button == InputConstants.MOUSE_BUTTON_LEFT) {
                grab = point - Offset(area.x, area.y)
                titlePressed = onTitleClick != null && titleBounds?.contains(point) == true
                if (!titlePressed) onDragStart()
            } else {
                grab = null
            }
            if (button == InputConstants.MOUSE_BUTTON_RIGHT) {
                isOpened = !isOpened
            }
            raise()
        },
        drag = { point, _ ->
            grab?.let {
                if (titlePressed) {
                    if ((point - it - Offset(area.x, area.y)).getDistance() < 2f) return@let
                    titlePressed = false
                    onDragStart()
                }
                position = resolveDrag(point - it)
            }
        },
        release = {
            if (grab != null) {
                grab = null
                if (titlePressed) {
                    titlePressed = false
                    onTitleClick?.invoke()
                } else onDragEnd()
            }
        }
    )
}

private fun isSnapBypassed(): Boolean =
    InputConstants.isKeyDown(InputConstants.KEY_LALT) || InputConstants.isKeyDown(InputConstants.KEY_RALT)

private fun Canvas2D.sharpRect(x: Float, y: Float, width: Float, height: Float, color: Color) {
    addRectGradient(x, y, width, height, color, color, color, color, antialias = false)
}

@Composable
private fun DropdownGridOverlay(step: Float, alpha: Float) {
    if (alpha <= 0.01f) return
    Canvas(
        modifier = Modifier.fillMaxSize(),
        paint = { area ->
            val minorColor = DropdownTheme.gridLine(alpha)
            val majorColor = DropdownTheme.gridMajorLine(alpha)
            val majorInterval = DropdownGridSnap.GRID_MAJOR_INTERVAL

            var col = 1
            while (true) {
                val x = col * step
                if (x >= area.width) break
                val color = if (col % majorInterval == 0) majorColor else minorColor
                sharpRect(x - 0.5f, 0f, 1f, area.height, color)
                col++
            }

            var row = 1
            while (true) {
                val y = row * step
                if (y >= area.height) break
                val color = if (row % majorInterval == 0) majorColor else minorColor
                sharpRect(0f, y - 0.5f, area.width, 1f, color)
                row++
            }
        }
    )
}

@Composable
private fun DropdownSnapOverlay(panelSlot: Bounds, snap: DropdownGridSnap.SnapResult) {
    Canvas(
        modifier = Modifier.fillMaxSize(),
        paint = { area ->
            val screenW = area.width
            val screenH = area.height
            val guideColor = DropdownTheme.snapGuide()
            val subtleColor = DropdownTheme.snapGuideSubtle()
            val gapColor = DropdownTheme.snapGapGuide()
            val gridHighlight = DropdownTheme.snapGridHighlight()

            val vertical = snap.verticalGuide
            if (vertical != null) {
                when (vertical.kind) {
                    DropdownGridSnap.SnapKind.PANEL_ALIGN -> {
                        sharpRect(
                            vertical.position - 0.5f, vertical.spanStart, 1f,
                            vertical.spanEnd - vertical.spanStart, subtleColor
                        )
                        sharpRect(
                            vertical.position - 0.5f,
                            vertical.spanStart,
                            1f,
                            maxOf(1f, vertical.spanEnd - vertical.spanStart),
                            guideColor,
                        )
                    }

                    DropdownGridSnap.SnapKind.PANEL_GAP -> {
                        sharpRect(
                            vertical.position - 0.5f,
                            vertical.spanStart,
                            1f,
                            maxOf(1f, vertical.spanEnd - vertical.spanStart),
                            subtleColor,
                        )
                        if (vertical.hasGapIndicator) {
                            val gx = minOf(vertical.gapStart, vertical.gapEnd)
                            val gw = abs(vertical.gapEnd - vertical.gapStart)
                            val gy = vertical.gapCrossCenter
                            sharpRect(gx, gy - 0.5f, gw, 1f, gapColor)
                            sharpRect(gx - 0.5f, gy - 3.5f, 1f, 7f, gapColor)
                            sharpRect(gx + gw - 0.5f, gy - 3.5f, 1f, 7f, gapColor)
                        }
                    }

                    DropdownGridSnap.SnapKind.SCREEN -> {
                        sharpRect(vertical.position - 0.5f, 0f, 1f, screenH, guideColor)
                    }

                    DropdownGridSnap.SnapKind.GRID -> {
                        sharpRect(
                            vertical.position - 0.5f, vertical.spanStart, 1f,
                            vertical.spanEnd - vertical.spanStart, gridHighlight
                        )
                    }
                }
            }

            val horizontal = snap.horizontalGuide
            if (horizontal != null) {
                when (horizontal.kind) {
                    DropdownGridSnap.SnapKind.PANEL_ALIGN -> {
                        sharpRect(
                            horizontal.spanStart, horizontal.position - 0.5f,
                            horizontal.spanEnd - horizontal.spanStart, 1f, subtleColor
                        )
                        sharpRect(
                            horizontal.spanStart,
                            horizontal.position - 0.5f,
                            maxOf(1f, horizontal.spanEnd - horizontal.spanStart),
                            1f,
                            guideColor,
                        )
                    }

                    DropdownGridSnap.SnapKind.PANEL_GAP -> {
                        sharpRect(
                            horizontal.spanStart,
                            horizontal.position - 0.5f,
                            maxOf(1f, horizontal.spanEnd - horizontal.spanStart),
                            1f,
                            subtleColor,
                        )
                        if (horizontal.hasGapIndicator) {
                            val gy = minOf(horizontal.gapStart, horizontal.gapEnd)
                            val gh = abs(horizontal.gapEnd - horizontal.gapStart)
                            val gx = horizontal.gapCrossCenter
                            sharpRect(gx - 0.5f, gy, 1f, gh, gapColor)
                            sharpRect(gx - 3.5f, gy - 0.5f, 7f, 1f, gapColor)
                            sharpRect(gx - 3.5f, gy + gh - 0.5f, 7f, 1f, gapColor)
                        }
                    }

                    DropdownGridSnap.SnapKind.SCREEN -> {
                        sharpRect(0f, horizontal.position - 0.5f, screenW, 1f, guideColor)
                    }

                    DropdownGridSnap.SnapKind.GRID -> {
                        sharpRect(
                            horizontal.spanStart, horizontal.position - 0.5f,
                            horizontal.spanEnd - horizontal.spanStart, 1f, gridHighlight
                        )
                    }
                }
            }

            val px = if (snap.x.isNaN()) panelSlot.x else snap.x
            val py = if (snap.y.isNaN()) panelSlot.y else snap.y
            if (vertical?.kind == DropdownGridSnap.SnapKind.GRID || horizontal?.kind == DropdownGridSnap.SnapKind.GRID) {
                sharpRect(px - 3f, py - 0.5f, 6f, 1f, guideColor)
                sharpRect(px - 0.5f, py - 3f, 1f, 6f, guideColor)
            }

            val label = "${px.roundToInt()}, ${py.roundToInt()}"
            val textScale = 5.4f
            val textW = textMetrics.getWidth(label, textScale)
            val pillW = textW + 10f
            val pillH = 13f
            val pillRadius = pillH * 0.5f
            val pillX = (px + panelSlot.width - pillW).coerceIn(4f, maxOf(4f, screenW - pillW - 4f))
            val pillY = if (py - pillH - 4f >= 4f) py - pillH - 4f else py + DropdownTheme.PANEL_HEADER_HEIGHT + 4f
            val pill = Bounds(pillX, pillY, pillW, pillH)
            fill(pill, DropdownTheme.snapCoordSurface(), pillRadius)
            addOutline(
                pill.x,
                pill.y,
                pill.width,
                pill.height,
                pillRadius,
                0.8f,
                DropdownTheme.snapCoordOutline(snap.hasAny())
            )
            caption(pill, label, textScale, DropdownTheme.snapCoordText())
        }
    )
}

@Composable
private fun DropdownHints(inner: Bounds, search: Bounds) {
    val right = inner.right()
    if (observe { ClientSetting.dropdownHints } && right - search.right() >= 120f && inner.height >= 220f) {
        val snapHint = observe { ClientSetting.dropdownSnap }
        val hints = buildList {
            add(Tr.Gui.DROPDOWN_HINT_PANELS)
            add(Tr.Gui.DROPDOWN_HINT_DRAG)
            if (snapHint) add(Tr.Gui.DROPDOWN_HINT_SNAP)
        }
        val blockHeight = hints.size * 8f + (hints.size - 1) * 5f
        val block = ComposeLayout.box(
            inner.copy(x = search.right(), width = right - search.right()),
            inner.width, blockHeight, Alignment.BottomEnd
        )
        Box(
            modifier = Modifier
                .offset(block.x.dp, block.y.dp)
                .size(block.width.dp, block.height.dp)
                .clipToBounds()
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                for (hint in hints) {
                    Text(
                        text = observe { hint.getTranslatedName() },
                        size = 6f,
                        color = Color.WHITE,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp),
                        alignment = Alignment.CenterEnd,
                        shadow = true
                    )
                }
            }
        }
    }
}

internal val DropdownPanel.group
    get() = if (page == DropdownPage.Favorites) ModuleGroup.favorites
    else ModuleGroup.categories.firstOrNull { id == it.id }

internal val DropdownPage.title
    get() = when (this) {
        DropdownPage.Favorites -> ModuleGroup.favorites.getName()
        DropdownPage.Friends -> Tr.Gui.TAB_FRIEND.getTranslatedName()
        DropdownPage.Config -> Tr.Gui.TAB_CONFIG.getTranslatedName()
    }

internal val DropdownPage.icon
    get() = when (this) {
        DropdownPage.Favorites -> IconMapping.STAR
        DropdownPage.Friends -> IconMapping.PEOPLE
        DropdownPage.Config -> IconMapping.SETTINGS
    }

internal val DropdownPanel.isModuleList get() = id == "hud" || group != null
internal val DropdownPanel.title
    get() = when (id) {
        "main" -> Constants.NAME
        "hud" -> "HUD"
        else -> requireNotNull(group).getName()
    }
internal val DropdownPanel.icon
    get() = when (id) {
        "main" -> IconMapping.EPSILON
        "hud" -> IconMapping.WIDGETS
        else -> group?.icon
    }
