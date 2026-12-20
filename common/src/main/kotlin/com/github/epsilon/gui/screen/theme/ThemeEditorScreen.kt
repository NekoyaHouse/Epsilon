package com.github.epsilon.gui.screen.theme

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import com.github.epsilon.assets.i18n.EpsilonTranslations.ThemeEditor as Text
import com.github.epsilon.graphics.render2d.Canvas2D
import com.github.epsilon.graphics.text.IconChars
import com.github.epsilon.gui.dropdown.dropdownOutline
import com.github.epsilon.gui.dropdown.dropdownText
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.theme.*
import com.github.epsilon.gui.theme.ThemeRole.*
import com.github.epsilon.modules.impl.ClientSetting
import com.github.epsilon.modules.impl.ClientSetting.ThemeMode
import com.github.epsilon.modules.impl.ClientSetting.ThemePreset
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.gui.screens.Screen
import java.awt.Color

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
private const val WIDTH = 560f
private const val HEIGHT = 354f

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
    val scale = size * (0.97f + 0.03f * progress)
    val entrance = Entrance(
        scale, viewport.x + (viewport.width - WIDTH * scale) / 2,
        viewport.y + (viewport.height - HEIGHT * scale) / 2 + 6f * (1 - progress), progress
    )
    // 外框始终使用内置配色。即使草稿把文字和背景调成同色，恢复和撤销也清晰可见。
    val chrome = editor.original(editor.key)
    Element(viewport, paint = { fill(it, MD3Theme.withAlpha(chrome[SCRIM], (progress * 85).toInt()), 0f) })
    CompositionLocalProvider(LocalEntrance provides entrance) {
        val panel = Bounds(0f, 0f, WIDTH, HEIGHT)
        Element(panel.inset(-20f), paint = {
            addShadow(0f, 0f, WIDTH, HEIGHT, 20f, 20f, chrome[SHADOW])
            fill(panel, chrome[SURFACE_CONTAINER], 20f)
            dropdownOutline(panel, 20f, 0.6f, chrome[OUTLINE_VARIANT])
            fill(Bounds(14f, 10f, 26f, 26f), chrome[PRIMARY_CONTAINER], 13f)
            caption(Bounds(14f, 10f, 26f, 26f), IconChars.PALETTE, 14f, chrome[ON_PRIMARY_CONTAINER], icon = true)
            dropdownText(Bounds(47f, 9f, 145f, 28f), ClientSetting.themeEditorTitle(), 11f, chrome[ON_SURFACE])
        })
        ModePicker(editor, chrome)
        EditorButton(Bounds(409f, 11f, 65f, 24f), chrome, IconChars.UNDO, Text.UNDO::getTranslatedName,
            enabled = editor.canUndo, click = editor::undo)
        EditorButton(Bounds(480f, 11f, 66f, 24f), chrome, IconChars.REDO, Text.REDO::getTranslatedName,
            enabled = editor.canRedo, click = editor::redo)

        Presets(editor, chrome)
        RoleList(editor, chrome)
        ThemePreview(editor)
        ColorPicker(editor, chrome)

        EditorButton(Bounds(14f, 318f, 112f, 25f), chrome, IconChars.RESTART_ALT, Text.RESET::getTranslatedName,
            enabled = editor.changes.isNotEmpty(), click = editor::resetPalette)
        Element(Bounds(135f, 318f, 248f, 25f), paint = {
            val name = ClientSetting.themePresetSetting.getTranslatedValue(editor.key.preset)
            val count = Text.CHANGES.getTranslatedName().format(editor.changes.size)
            dropdownText(it, "$name  ·  $count", 7f, chrome[ON_SURFACE_VARIANT])
        })
        EditorButton(Bounds(396f, 318f, 66f, 25f), chrome, null, Text.CANCEL::getTranslatedName, click = cancel)
        EditorButton(Bounds(470f, 318f, 76f, 25f), chrome, IconChars.CHECK, Text.APPLY::getTranslatedName,
            filled = true) {
            editor.finish()
            apply(editor.draft)
        }
    }
}

@Composable
private fun ModePicker(editor: ThemeEditorState, chrome: MD3ColorScheme) {
    val area = Bounds(202f, 10f, 156f, 26f)
    val dark = editor.key.mode == ThemeMode.Dark
    val progress = expansion(!dark, 150L)
    val slots = area.inset(2f).divide(1f, 1f, gap = 0f)
    Element(area, paint = {
        fill(it, chrome[SURFACE_CONTAINER_HIGHEST], 13f)
        fill(slots[0].copy(x = slots[0].x + slots[0].width * progress), chrome[SECONDARY_CONTAINER], 11f)
        dropdownOutline(it, 13f, 0.65f, chrome[OUTLINE])
    }) {
        ThemeMode.entries.forEachIndexed { index, mode ->
            val icon = if (mode == ThemeMode.Dark) IconChars.DARK_MODE else IconChars.LIGHT_MODE
            val ink = chrome[if (editor.key.mode == mode) ON_SECONDARY_CONTAINER else ON_SURFACE]
            val hover = hoverAt(slots[index])
            Element(slots[index], pickerClick { editor.select(editor.key.copy(mode = mode)) }, {
                fill(it, MD3Theme.hoverLayer(ink, hover), 11f)
                actionLabel(it, icon, ClientSetting.themeModeSetting.getTranslatedValue(mode), ink)
            })
        }
    }
}

@Composable
internal fun hoverAt(area: Bounds) = motion(if (pointerPosition() in area) 1f else 0f, 110L)

@Composable
internal fun EditorButton(
    area: Bounds, chrome: MD3ColorScheme, icon: String?, label: () -> String,
    enabled: Boolean = true, filled: Boolean = false, click: () -> Unit,
) {
    val hover = hoverAt(area)
    val ink = when {
        !enabled -> MD3Theme.withAlpha(chrome[ON_SURFACE], 100)
        filled -> chrome[ON_PRIMARY]
        else -> chrome[PRIMARY]
    }
    val base = chrome[if (filled) PRIMARY else SURFACE_CONTAINER_HIGH]
    Element(area, if (enabled) pickerClick(click) else null, {
        fill(it, if (enabled) MD3Theme.hoverSurface(base, ink, hover) else base, it.height / 2)
        if (!filled) dropdownOutline(it, it.height / 2, 0.6f, chrome[OUTLINE_VARIANT])
        actionLabel(it, icon, label(), ink)
    })
}

private fun Canvas2D.actionLabel(area: Bounds, icon: String?, title: String, color: Color) {
    val lead = if (icon == null) 0f else 14f
    val width = minOf(area.width - 6f, textMetrics.getWidth(title, 7.4f) + lead + 1f)
    val line = ComposeLayout.box(area, width, area.height, Alignment.Center)
    if (icon != null) caption(line.copy(width = 11f), icon, 10f, color, icon = true)
    dropdownText(line.copy(x = line.x + lead, width = width - lead), title, 7.4f, color, Alignment.Center)
}

@Composable
private fun Presets(editor: ThemeEditorState, chrome: MD3ColorScheme) {
    val area = Bounds(12f, 46f, 128f, 262f)
    val list = Bounds(18f, 73f, 116f, 228f)
    ListCard(area, chrome, Text.PRESETS::getTranslatedName, ThemePreset.entries.size)
    val current = editor.key
    val rows = Rows(spacing = 2f)
    for (preset in ThemePreset.entries) {
        val key = current.copy(preset = preset)
        rows.item(preset, 23f) { row ->
            val selected = current == key
            val colors = if (selected) editor.preview else editor.original(key).withOverrides(editor.draft.edits[key].orEmpty())
            val hover = hoverAt(row)
            Element(row, pickerClick { editor.select(key) }, {
                val ink = choiceBackground(it, chrome, selected, hover)
                for ((index, role) in listOf(PRIMARY, SECONDARY, TERTIARY).withIndex()) {
                    val dot = Bounds(it.x + 6f + 7f * index, it.y + 6f, 11f, 11f)
                    fill(dot.inset(-0.8f), chrome[SURFACE_CONTAINER_LOW], 7f)
                    fill(dot, colors[role], 6f)
                }
                val title = ClientSetting.themePresetSetting.getTranslatedValue(preset)
                dropdownText(it.copy(x = it.x + 36f, width = it.width - 51f), title, 7.2f, ink)
                marker(it, selected, colors.overrides.isNotEmpty(), ink)
            })
        }
    }
    val scroll = remember { mutableFloatStateOf(0f) }
    RevealRow(scroll, current.preset.ordinal * 25f, 23f, list.height)
    PlaceRows(list, rows, scrollState = scroll, scrollStep = 25f, scrollDuration = 110L)
}

@Composable
private fun RoleList(editor: ThemeEditorState, chrome: MD3ColorScheme) {
    val area = Bounds(148f, 46f, 168f, 262f)
    val list = Bounds(154f, 73f, 156f, 228f)
    ListCard(area, chrome, Text.ROLES::getTranslatedName, ThemeRole.entries.size)
    val rows = Rows(spacing = 2f)
    var top = 0f
    for (section in ThemeSection.entries) {
        rows.item(section, 16f) { line ->
            Element(line, paint = {
                dropdownText(it.copy(x = it.x + 6f, width = it.width - 12f),
                    Text.sections.getValue(section).getTranslatedName(), 6.6f, chrome[PRIMARY])
            })
        }
        for (role in ThemeRole.entries.filter { it.section == section }) {
            val selected = role == editor.role
            if (selected) top = rows.height() + rows.spacing
            rows.item(role, 22f) { row ->
                val hover = hoverAt(row)
                val color = editor.preview[role]
                Element(row, pickerClick { editor.selectRole(role) }, {
                    val ink = choiceBackground(it, chrome, selected, hover)
                    val swatch = Bounds(it.x + 6f, it.y + 4f, 14f, 14f)
                    fill(swatch, color, 5f)
                    dropdownOutline(swatch, 5f, 0.6f, chrome[OUTLINE])
                    dropdownText(it.copy(x = it.x + 26f, width = it.width - 42f),
                        Text.roles.getValue(role).getTranslatedName(), 7.2f, ink)
                    marker(it, selected, role in editor.changes, ink)
                })
            }
        }
    }
    val scroll = remember { mutableFloatStateOf(0f) }
    RevealRow(scroll, top, 22f, list.height)
    PlaceRows(list, rows, scrollState = scroll, scrollStep = 24f, scrollDuration = 110L)
}

@Composable
private fun RevealRow(scroll: MutableFloatState, top: Float, height: Float, viewport: Float) {
    LaunchedEffect(top) {
        scroll.floatValue = scroll.floatValue.coerceIn((top + height - viewport).coerceAtLeast(0f), top)
    }
}

@Composable
private fun ListCard(area: Bounds, chrome: MD3ColorScheme, title: () -> String, count: Int) {
    Element(area, paint = {
        fill(it, chrome[SURFACE_CONTAINER_LOW], 14f)
        dropdownText(Bounds(it.x + 11f, it.y + 4f, it.width - 42f, 21f), title(), 8.4f, chrome[ON_SURFACE])
        val chip = Bounds(it.right() - 30f, it.y + 7f, 21f, 14f)
        fill(chip, chrome[SURFACE_CONTAINER_HIGHEST], 7f)
        caption(chip, count.toString(), 6.4f, chrome[ON_SURFACE_VARIANT])
    })
}

private fun Canvas2D.choiceBackground(area: Bounds, chrome: MD3ColorScheme, selected: Boolean, hover: Float): Color {
    val ink = chrome[if (selected) ON_SECONDARY_CONTAINER else ON_SURFACE]
    val base = chrome[if (selected) SECONDARY_CONTAINER else SURFACE_CONTAINER_LOW]
    fill(area, MD3Theme.hoverSurface(base, ink, hover), area.height / 2)
    return ink
}

private fun Canvas2D.marker(area: Bounds, selected: Boolean, edited: Boolean, ink: Color) {
    val end = area.copy(x = area.right() - 16f, width = 12f)
    if (selected) caption(end, IconChars.CHECK, 9f, ink, icon = true)
    else if (edited) fill(ComposeLayout.box(end, 4f, 4f, Alignment.Center), ink, 2f)
}
