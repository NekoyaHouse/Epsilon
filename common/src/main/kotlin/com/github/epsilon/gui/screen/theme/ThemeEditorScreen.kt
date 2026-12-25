package com.github.epsilon.gui.screen.theme

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.epsilon.graphics.text.IconMapping
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.lib.compose.Stack
import com.github.epsilon.gui.theme.*
import com.github.epsilon.gui.theme.ThemeRole.*
import com.github.epsilon.modules.impl.ClientSetting
import com.github.epsilon.modules.impl.ClientSetting.ThemeMode
import com.github.epsilon.modules.impl.ClientSetting.ThemePreset
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.gui.screens.Screen
import java.awt.Color
import com.github.epsilon.assets.i18n.EpsilonTranslations.ThemeEditor as Tr

internal class ThemeEditorScreen(
    private val parent: Screen?, initial: ThemeProfile, previous: ThemeProfile?,
) : ComposeScreen(ClientSetting.themeEditorTitle()) {
    private val editor = ThemeEditorState(initial, previous)

    override fun onClose() = minecraft.gui.setScreen(parent)

    @Composable
    override fun Content(bounds: Bounds) {
        ThemeEditorPanel(bounds, editor, ::onClose) { profile ->
            ClientSetting.applyTheme(profile)
            onClose()
        }
    }
}

// 绘制和命中共用变换，窗口缩小时仍然能访问底部操作和两个滚动列表。
private const val WIDTH = 632f
private const val HEIGHT = 390f

@Composable
internal fun ThemeEditorPanel(
    viewport: Bounds, editor: ThemeEditorState, cancel: () -> Unit, apply: (ThemeProfile) -> Unit,
) {
    val scene = LocalScene.current
    PopupShortcuts(cancel) { event ->
        if (!event.hasControlDownWithQuirk() || event.hasAltDown()) return@PopupShortcuts
        if (event.key() != InputConstants.KEY_Z && event.key() != InputConstants.KEY_Y) return@PopupShortcuts
        scene.focus(null)
        if (event.key() == InputConstants.KEY_Y || event.hasShiftDown()) editor.redo() else editor.undo()
    }
    val progress = motion(1f, 210L)
    val size = minOf(1.12f, viewport.width / (WIDTH + 20f), viewport.height / (HEIGHT + 20f))
    var window by remember { mutableStateOf<Bounds?>(null) }
    val initial = Bounds(
        viewport.x + (viewport.width - WIDTH * size) / 2, viewport.y + (viewport.height - HEIGHT * size) / 2,
        WIDTH * size, HEIGHT * size
    )
    val panel = FloatingWindow(
        window ?: initial, viewport.inset(6f), Size(WIDTH * 0.75f, HEIGHT * 0.75f), lockAspectRatio = true
    ) { window = it }
    val area = panel.area
    val scale = area.width / WIDTH
    if (scale <= 0f) return
    val entrance = Entrance.centered(area, 0.97f + 0.03f * progress, 6f * (1 - progress), progress)
    // 外框始终使用内置配色。即使草稿把文字和背景调成同色，恢复和撤销也清晰可见。
    val chrome = editor.original(editor.key)
    RoundRect(
        modifier = Modifier.fillMaxSize(),
        color = MD3Theme.withAlpha(chrome[SCRIM], (progress * 85).toInt()),
        radius = 0.dp
    )
    CompositionLocalProvider(LocalEntrance provides entrance) {
        val radius = 20f * scale
        panel.Content(radius, background = { frame ->
            addShadow(frame.x, frame.y, frame.width, frame.height, radius, radius, chrome[SHADOW])
            fill(frame, chrome[SURFACE_CONTAINER], radius)
            innerOutline(frame, radius, 0.6f * scale, chrome[OUTLINE_VARIANT])
        }) {
            val origin = entrance.map(area)
            val transform = Entrance(scale * entrance.scale, origin.x, origin.y, progress)
            EditorSurface(transform) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        modifier = Modifier
                            .size(28.dp)
                            .background(chrome[PRIMARY_CONTAINER], 14.dp),
                        glyph = IconMapping.PALETTE,
                        size = 15f,
                        color = chrome[ON_PRIMARY_CONTAINER]
                    )
                    Spacer(modifier = Modifier.width(9.dp))
                    Text(
                        modifier = Modifier.size(173.dp, 30.dp),
                        text = observe { ClientSetting.themeEditorTitle() },
                        size = 12f,
                        color = chrome[ON_SURFACE],
                        alignment = Alignment.CenterStart,
                        ellipsis = true
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    ModePicker(
                        modifier = Modifier.size(160.dp, 28.dp),
                        editor = editor,
                        chrome = chrome
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    EditorButton(
                        modifier = Modifier.width(70.dp),
                        chrome = chrome,
                        icon = IconMapping.UNDO,
                        label = Tr.UNDO::getTranslatedName,
                        enabled = editor.canUndo,
                        click = editor::undo
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    EditorButton(
                        modifier = Modifier.width(70.dp),
                        chrome = chrome,
                        icon = IconMapping.REDO,
                        label = Tr.REDO::getTranslatedName,
                        enabled = editor.canRedo,
                        click = editor::redo
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RoleList(
                        modifier = Modifier
                            .width(158.dp)
                            .fillMaxHeight(),
                        editor = editor,
                        chrome = chrome
                    )
                    ColorPicker(
                        modifier = Modifier
                            .width(264.dp)
                            .fillMaxHeight(),
                        editor = editor,
                        chrome = chrome
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ThemePreview(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(108.dp),
                            editor = editor,
                            chrome = chrome
                        )
                        Presets(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            editor = editor,
                            chrome = chrome
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    EditorButton(
                        modifier = Modifier.width(119.dp),
                        chrome = chrome,
                        icon = IconMapping.RESTART_ALT,
                        label = Tr.RESET::getTranslatedName,
                        enabled = editor.changes.isNotEmpty(),
                        click = editor::resetPalette
                    )
                    Spacer(modifier = Modifier.width(11.dp))
                    val name = observe { ClientSetting.themePresetSetting.getTranslatedValue(editor.key.preset) }
                    val count = observe { Tr.CHANGES.getTranslatedName() }.format(editor.changes.size)
                    Text(
                        modifier = Modifier
                            .weight(1f)
                            .height(26.dp),
                        text = "$name  ·  $count",
                        size = 7f,
                        color = chrome[ON_SURFACE_VARIANT],
                        alignment = Alignment.CenterStart,
                        ellipsis = true
                    )
                    Spacer(modifier = Modifier.width(14.dp))
                    EditorButton(
                        modifier = Modifier.width(70.dp),
                        chrome = chrome,
                        label = Tr.CANCEL::getTranslatedName,
                        click = cancel
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    EditorButton(
                        modifier = Modifier.width(82.dp),
                        chrome = chrome,
                        icon = IconMapping.CHECK,
                        label = Tr.APPLY::getTranslatedName,
                        filled = true
                    ) {
                        editor.finish()
                        apply(editor.draft)
                    }
                }
            }
        }
    }
}

@Composable
private fun EditorSurface(transform: Entrance, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalEntrance provides transform) {
        Layout(measurePolicy = EditorLayout) {
            Column(modifier = Modifier.fillMaxSize(), content = content)
        }
    }
}

// 子项按设计尺寸测量，入场变换统一缩放绘制、裁剪与命中区域。
private val EditorLayout = MeasurePolicy { limits, children ->
    val design = Stack(Alignment.TopStart).measure(Limits(WIDTH, HEIGHT, WIDTH, HEIGHT), children)
    Measured(limits.size(limits.width, limits.height)) { design.place(Bounds(0f, 0f, WIDTH, HEIGHT)) }
}

@Composable
private fun ModePicker(modifier: Modifier = Modifier, editor: ThemeEditorState, chrome: MD3ColorScheme) {
    val progress = expansion(editor.key.mode != ThemeMode.Dark, 150L)
    Box(
        modifier = modifier
            .background(chrome[SURFACE_CONTAINER_HIGHEST], 14.dp)
            .border(0.65.dp, chrome[OUTLINE], 14.dp)
            .padding(2.dp)
    ) {
        RoundRect(
            modifier = Modifier
                .fillMaxWidth(0.5f)
                .fillMaxHeight()
                .offset(x = (78f * progress).dp),
            color = chrome[SECONDARY_CONTAINER],
            radius = 12.dp
        )
        Row(modifier = Modifier.fillMaxSize()) {
            for (mode in ThemeMode.entries) {
                val icon = if (mode == ThemeMode.Dark) IconMapping.DARK_MODE else IconMapping.LIGHT_MODE
                val ink = chrome[if (editor.key.mode == mode) ON_SECONDARY_CONTAINER else ON_SURFACE]
                val interaction = rememberHoverState()
                ActionLabel(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .hoverable(interaction)
                        .clickable { editor.select(editor.key.copy(mode = mode)) }
                        .background(MD3Theme.hoverLayer(ink, editorHover(interaction)), 12.dp),
                    icon = icon,
                    title = observe { ClientSetting.themeModeSetting.getTranslatedValue(mode) },
                    color = ink
                )
            }
        }
    }
}

@Composable
internal fun editorHover(interaction: HoverState) = motion(if (interaction.hovered) 1f else 0f, 110L)

@Composable
internal fun EditorButton(
    modifier: Modifier = Modifier,
    chrome: MD3ColorScheme,
    icon: String? = null,
    label: () -> String,
    enabled: Boolean = true,
    filled: Boolean = false,
    height: Dp = 26.dp,
    click: () -> Unit,
) {
    val interaction = rememberHoverState()
    val hover = editorHover(interaction)
    val ink = when {
        !enabled -> MD3Theme.withAlpha(chrome[ON_SURFACE], 100)
        filled -> chrome[ON_PRIMARY]
        else -> chrome[PRIMARY]
    }
    val base = chrome[if (filled) PRIMARY else SURFACE_CONTAINER_HIGH]
    val radius = height / 2
    ActionLabel(
        modifier = modifier
            .height(height)
            .hoverable(interaction)
            .then(if (enabled) Modifier.clickable(click) else Modifier)
            .background(if (enabled) MD3Theme.hoverSurface(base, ink, hover) else base, radius)
            .then(if (filled) Modifier else Modifier.border(0.6.dp, chrome[OUTLINE_VARIANT], radius)),
        icon = icon,
        title = observe(label),
        color = ink
    )
}

@Composable
private fun ActionLabel(modifier: Modifier = Modifier, icon: String?, title: String, color: Color) {
    val lead = if (icon == null) 0f else 14f
    val width = observe { textMetrics.getWidth(title, 7.4f) } + lead + 1f
    Box(
        modifier = modifier.padding(horizontal = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .width(width.dp)
                .fillMaxHeight(),
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            if (icon != null) Icon(
                modifier = Modifier
                    .width(11.dp)
                    .fillMaxHeight(),
                glyph = icon,
                size = 10f,
                color = color
            )
            Text(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                text = title,
                size = 7.4f,
                color = color,
                ellipsis = true
            )
        }
    }
}

@Composable
private fun Presets(modifier: Modifier = Modifier, editor: ThemeEditorState, chrome: MD3ColorScheme) {
    val current = editor.key
    val rows = Rows(spacing = 2f)
    for (preset in ThemePreset.entries) {
        val key = current.copy(preset = preset)
        rows.item(preset, 22f) { row ->
            val selected = current == key
            val colors =
                if (selected) editor.preview else editor.original(key).withOverrides(editor.draft.edits[key].orEmpty())
            ChoiceRow(
                modifier = row,
                chrome = chrome,
                selected = selected,
                edited = colors.overrides.isNotEmpty(),
                click = { editor.select(key) }
            ) { ink ->
                Box(
                    modifier = Modifier
                        .width(43.dp)
                        .fillMaxHeight()
                        .padding(7.dp, 5.dp, 0.dp, 5.dp)
                ) {
                    for ((index, role) in listOf(PRIMARY, SECONDARY, TERTIARY).withIndex()) {
                        RoundRect(
                            modifier = Modifier
                                .size(12.dp)
                                .offset(x = (8 * index).dp)
                                .outset(0.8.dp)
                                .background(chrome[SURFACE_CONTAINER_LOW], 7.dp)
                                .padding(0.8.dp),
                            color = colors[role],
                            radius = 6.dp
                        )
                    }
                }
                Text(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .padding(0.dp, 0.dp, 3.dp, 0.dp),
                    text = observe { ClientSetting.themePresetSetting.getTranslatedValue(preset) },
                    size = 7.6f,
                    color = ink,
                    alignment = Alignment.CenterStart,
                    ellipsis = true
                )
            }
        }
    }
    ListCard(
        modifier = modifier,
        chrome = chrome,
        title = observe { Tr.PRESETS.getTranslatedName() },
        count = ThemePreset.entries.size,
        rows = rows,
        top = current.preset.ordinal * 24f
    )
}

@Composable
private fun RoleList(modifier: Modifier = Modifier, editor: ThemeEditorState, chrome: MD3ColorScheme) {
    val rows = Rows(spacing = 2f)
    var top = 0f
    for (section in ThemeSection.entries) {
        rows.item(section, 16f) { line ->
            Text(
                modifier = line.padding(horizontal = 6.dp),
                text = observe { Tr.sections.getValue(section).getTranslatedName() },
                size = 6.6f,
                color = chrome[PRIMARY],
                alignment = Alignment.CenterStart,
                ellipsis = true
            )
        }
        for (role in ThemeRole.entries.filter { it.section == section }) {
            val selected = role == editor.role
            if (selected) top = rows.height() + rows.spacing
            rows.item(role, 22f) { row ->
                ChoiceRow(
                    modifier = row,
                    chrome = chrome,
                    selected = selected,
                    edited = role in editor.changes,
                    click = { editor.selectRole(role) }
                ) { ink ->
                    ColorSwatch(
                        modifier = Modifier
                            .padding(horizontal = 6.dp)
                            .size(14.dp),
                        color = editor.preview[role],
                        radius = 5.dp,
                        chrome = chrome
                    )
                    Text(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        text = observe { Tr.roles.getValue(role).getTranslatedName() },
                        size = 7.2f,
                        color = ink,
                        alignment = Alignment.CenterStart,
                        ellipsis = true
                    )
                }
            }
        }
    }
    ListCard(
        modifier = modifier,
        chrome = chrome,
        title = observe { Tr.ROLES.getTranslatedName() },
        count = ThemeRole.entries.size,
        rows = rows,
        top = top
    )
}

@Composable
private fun ListCard(
    modifier: Modifier = Modifier,
    chrome: MD3ColorScheme,
    title: String,
    count: Int,
    rows: Rows,
    top: Float,
) {
    Column(modifier = modifier.background(chrome[SURFACE_CONTAINER_LOW], 14.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .padding(11.dp, 0.dp, 9.dp, 0.dp),
            horizontalArrangement = Arrangement.spacedBy(1.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                modifier = Modifier
                    .weight(1f)
                    .height(21.dp),
                text = title,
                size = 9.2f,
                color = chrome[ON_SURFACE],
                alignment = Alignment.CenterStart,
                ellipsis = true
            )
            Text(
                modifier = Modifier
                    .size(21.dp, 14.dp)
                    .background(chrome[SURFACE_CONTAINER_HIGHEST], 7.dp),
                text = count.toString(),
                size = 6.4f,
                color = chrome[ON_SURFACE_VARIANT]
            )
        }
        val scroll = remember { mutableFloatStateOf(0f) }
        var height by remember { mutableFloatStateOf(0f) }
        LaunchedEffect(top, height) {
            if (height > 0f) scroll.floatValue = scroll.floatValue.coerceIn((top + 22f - height).coerceIn(0f, top), top)
        }
        PlaceRows(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(6.dp, 0.dp, 6.dp, 8.dp)
                .onPlaced { height = it.height },
            rows = rows,
            scrollState = scroll,
            scrollStep = 24f,
            scrollDuration = 110L
        )
    }
}

@Composable
private fun ChoiceRow(
    modifier: Modifier = Modifier,
    chrome: MD3ColorScheme,
    selected: Boolean,
    edited: Boolean,
    click: () -> Unit,
    content: @Composable (Color) -> Unit
) {
    val ink = chrome[if (selected) ON_SECONDARY_CONTAINER else ON_SURFACE]
    val base = chrome[if (selected) SECONDARY_CONTAINER else SURFACE_CONTAINER_LOW]
    val interaction = rememberHoverState()
    Row(
        modifier = modifier
            .hoverable(interaction)
            .clickable(click)
            .background(MD3Theme.hoverSurface(base, ink, editorHover(interaction)), 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        content(ink)
        Box(
            modifier = Modifier
                .width(16.dp)
                .fillMaxHeight()
                .padding(0.dp, 0.dp, 4.dp, 0.dp),
            contentAlignment = Alignment.Center
        ) {
            if (selected) Icon(
                modifier = Modifier.fillMaxSize(),
                glyph = IconMapping.CHECK,
                size = 9f,
                color = ink
            )
            else if (edited) RoundRect(
                modifier = Modifier.size(4.dp),
                color = ink,
                radius = 2.dp
            )
        }
    }
}
