package com.github.epsilon.gui.troll

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.assets.i18n.EpsilonTranslations as Tr
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.GuiSetting
import com.github.epsilon.settings.Setting
import com.github.epsilon.settings.SettingGroup
import com.github.epsilon.settings.impl.*
import com.mojang.blaze3d.platform.InputConstants
import java.awt.Color
import kotlin.math.roundToInt

@Composable
internal fun TrollToggle(area: Bounds, name: String, active: Boolean, toggle: () -> Unit) {
    TrollValue(area, name, "", if (active) 1f else 0f, Events(press = { _, button -> if (button == InputConstants.MOUSE_BUTTON_LEFT) toggle() }))
}

@Composable
private fun TrollValue(area: Bounds, name: String, value: String, fraction: Float, events: Events) {
    val ink = Ink.current
    val primary = Accent.current
    val hover = LocalScene.current.pointer in area
    val progress = motion(fraction.coerceIn(0f, 1f), 160)
    Element(area, events, {
        if (progress > 0) addRect(it.x, it.y, it.width * progress, it.height, primary)
        if (hover) addRect(it.x, it.y, it.width, it.height, Color(255, 255, 255, GuiSetting.hoverAlpha))
        val inner = it.inset(2f)
        val valueWidth = if (value.isBlank()) 0f else minOf(inner.width * 0.55f, textMetrics.getWidth(value, 7.8f) + 4f)
        val label = inner.copy(width = inner.width - valueWidth)
        caption(label, name, TEXT_SIZE, ink, Alignment.CenterStart, shadow = true)
        if (value.isNotEmpty()) caption(inner, value, 7.8f, ink, Alignment.CenterEnd, shadow = true)
    })
}

@Composable
@NonRestartableComposable
internal fun Rows.trollSettings(module: Module, popup: (Setting<*>, Offset) -> Unit) {
    val values = observe { module.settings.filter { it.isVisible } }
    trollSections(values, module.settingGroups, null, popup)
}

@Composable
@NonRestartableComposable
private fun Rows.trollSections(values: List<Setting<*>>, groups: List<SettingGroup>, parent: SettingGroup?,
                               popup: (Setting<*>, Offset) -> Unit) {
    for (s in values.filter { it.groupRef === parent }) key(s) {
        val name = observe { s.displayName }
        val current = observe { s.value }
        when {
            !s.isSupported() -> setting(s)
            s is ColorSetting -> item(s) { area ->
                val color = current as Color
                TrollValue(area, name, "", 0f, Events(press = { p, button -> if (button == InputConstants.MOUSE_BUTTON_RIGHT) popup(s, p) }))
                val swatch = ComposeLayout.box(area.inset(1f), area.height, area.height, Alignment.CenterEnd)
                Element(swatch, paint = { fill(it, color, 0f) })
            }
            s is StringListSetting || s is RegistryListSetting<*> -> item(s) { area ->
                TrollValue(area, name, (current as? Collection<*>)?.size?.toString().orEmpty(), 0f,
                    Events(press = { point, _ -> popup(s, point) }))
            }
            s is BoolSetting -> item(s) { area -> TrollToggle(area, name, current == true) { s.value = !s.value } }
            s is ButtonSetting -> item(s) { area -> TrollToggle(area, name, false) { s.value.run() } }
            s is EnumSetting<*> -> item(s) { area ->
                val options = s.modes.filter { s.isModeSupportedUnchecked(it) }
                var preview by remember { mutableStateOf<Int?>(null) }
                if (options.isNotEmpty()) {
                    val index = preview ?: options.indexOf(current).coerceAtLeast(0)
                    val selected = options[index.coerceIn(options.indices)]
                    TrollValue(area, name, s.getTranslatedValueUnchecked(selected), (index + 1f) / options.size, Events(
                        press = { _, _ -> preview = null },
                        drag = { p, _ -> preview = (((p.x - area.x) / area.width) * options.size).toInt().coerceIn(options.indices) },
                        release = {
                            s.setMode(options[preview ?: ((index + 1) % options.size)].name)
                            preview = null
                        }
                    ))
                }
            }
            s is IntSetting || s is DoubleSetting -> item(s) { area ->
                val min = if (s is IntSetting) s.range.first.toDouble() else (s as DoubleSetting).range.start
                val max = if (s is IntSetting) s.range.last.toDouble() else (s as DoubleSetting).range.endInclusive
                val span = (max - min).coerceAtLeast(1e-9)
                var pending by remember { mutableStateOf<Double?>(null) }
                val value = pending ?: (current as Number).toDouble()
                fun apply(number: Double) {
                    if (s is IntSetting) s.value = number.roundToInt() else (s as DoubleSetting).value = number
                }
                fun change(x: Float) {
                    val step = if (s is IntSetting) s.step.toDouble() else (s as DoubleSetting).step
                    val raw = ((x - area.x) / area.width).coerceIn(0f, 1f) * span
                    val next = (min + if (step > 0) (raw / step).roundToInt() * step else raw).coerceIn(min, max)
                    val deferred = if (s is IntSetting) s.isApplyWhenRelease else (s as DoubleSetting).isApplyWhenRelease
                    if (deferred) pending = next else apply(next)
                }
                TrollValue(area, name, if (s is IntSetting) value.toInt().toString() else "%.3f".format(value),
                    ((value - min) / span).toFloat(), Events(
                        press = { p, button -> if (button == InputConstants.MOUSE_BUTTON_LEFT) change(p.x) },
                        drag = { p, _ -> change(p.x) },
                        release = { pending?.let(::apply); pending = null }
                    ))
            }
            else -> setting(s)
        }
    }
    for (group in groups) key(group) {
        if (values.any { generateSequence(it.groupRef) { g -> g.parent }.contains(group) }) {
            val collapsed = observe { group.isCollapsed }
            item(group) { area ->
                TrollValue(area, group.getDisplayName(), if (collapsed) "+" else "−", 0f,
                    Events(press = { _, _ -> group.toggleCollapsed() }))
            }
            if (!collapsed) trollSections(values, group.children, group, popup)
        }
    }
}

@Composable
internal fun SettingPopup(bounds: Bounds, entry: Setting<*>, at: Offset, header: Float, close: () -> Unit) {
    val window = remember { FloatingWindow().apply { origin = at } }
    val channels = if (entry is ColorSetting && entry.isAllowAlpha()) 4 else 3
    val height = header + 15f + (channels + 3) * (textMetrics.getHeight(TEXT_SIZE) + 7.5f)
    val size = if (entry is ColorSetting) ComposeLayout.box(bounds, 441f, height, Alignment.Center)
        else ComposeLayout.box(bounds, 360f, 300f, Alignment.Center)
    val title = if (entry is ColorSetting) Tr.TrollGui.COLOR_PICKER.getTranslatedName() else entry.displayName
    TrollWindow(window, bounds, size, title, header, {}) { body ->
        if (entry is ColorSetting) ColorPicker(body.inset(6f), entry, channels, close)
        else Column(body.inset(6f)) {
            when (entry) {
                is RegistryListSetting<*> -> registry(entry)
                is StringListSetting -> {
                    var input by remember { mutableStateOf("") }
                    item("input") { area ->
                        val (field, add) = area.divide(5f, 1f)
                        Field(field, input, Tr.Gui.LIST_TYPE_TO_ADD.getTranslatedName()) { input = it }
                        Button(add, "+") { entry.add(input); input = "" }
                    }
                    for (name in observe { entry.value }) item(entry to name) { area ->
                        Button(area, "−  $name") { entry.remove(name) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColorPicker(bounds: Bounds, setting: ColorSetting, count: Int, close: () -> Unit) {
    val original = remember { setting.value }
    val host = LocalScene.current
    var hsv by remember { mutableStateOf(Color.RGBtoHSB(original.red, original.green, original.blue, null)) }
    var alpha by remember { mutableIntStateOf(if (count == 4) original.alpha else 255) }
    val rgb = Color.getHSBColor(hsv[0], hsv[1], hsv[2])
    val color = Color(rgb.red, rgb.green, rgb.blue, alpha)
    val current by rememberUpdatedState(color)
    var accepted by remember { mutableStateOf(false) }
    fun confirm() {
        accepted = true
        setting.value = current
        close()
    }
    DisposableEffect(setting) {
        val previous = host.shortcuts
        host.shortcuts = { event ->
            when {
                event.isEscape -> close()
                event.isConfirmation -> confirm()
            }
            true
        }
        onDispose {
            host.shortcuts = previous
            if (!accepted && setting.value != original) setting.value = original
        }
    }
    val fieldSize = minOf(bounds.height, bounds.width * 0.42f)
    val (field, hue, controls) = ComposeLayout.row(bounds,
        listOf(fieldSize, 12f, (bounds.width - fieldSize - 30f).coerceAtLeast(0f)), 9f)
    fun pick(region: Bounds, update: (Float, Float) -> Unit): Events {
        fun select(p: Offset) {
            update(((p.x - region.x) / region.width).coerceIn(0f, 1f), ((p.y - region.y) / region.height).coerceIn(0f, 1f))
        }
        return Events(press = { p, _ -> select(p) }, drag = { p, _ -> select(p) })
    }
    Element(field, pick(field) { x, y -> hsv = floatArrayOf(hsv[0], x, 1f - y) }, {
        val vivid = Color.getHSBColor(hsv[0], 1f, 1f)
        val clear = Color(0, true)
        addRectGradient(it.x, it.y, it.width, it.height, Color.WHITE, Color.WHITE, vivid, vivid)
        addRectGradient(it.x, it.y, it.width, it.height, clear, Color.BLACK, Color.BLACK, clear)
        addRectOutline(it.x + hsv[1] * it.width - 3f, it.y + (1f - hsv[2]) * it.height - 3f, 6f, 6f, 1f, Color.WHITE)
    })
    Element(hue, pick(hue) { _, y -> hsv = floatArrayOf(y, hsv[1], hsv[2]) }, {
        for (i in 0 until 6) {
            val top = Color.getHSBColor(i / 6f, 1f, 1f)
            val bottom = Color.getHSBColor((i + 1) / 6f, 1f, 1f)
            addRectGradient(it.x, it.y + it.height * i / 6f, it.width, it.height / 6f + 0.25f, top, bottom, bottom, top)
        }
        addRect(it.x, it.y + hsv[0] * it.height, it.width, 1f, Color.WHITE)
    })
    val line = ((controls.height + 3f) / (count + 3) - 3f).coerceAtLeast(0f)
    val rows = ComposeLayout.column(controls, List(count + 3) { line }, 3f)
    val labels = listOf(Tr.TrollGui.RED, Tr.TrollGui.GREEN, Tr.TrollGui.BLUE, Tr.TrollGui.ALPHA)
    val values = intArrayOf(color.red, color.green, color.blue, alpha)
    repeat(count) { i ->
        Slider(rows[i], labels[i].getTranslatedName() + "  " + values[i], values[i] / 255f, false) { amount ->
            val channels = values.copyOf()
            channels[i] = (amount * 255).roundToInt()
            if (i == 3) alpha = channels[i]
            else hsv = Color.RGBtoHSB(channels[0], channels[1], channels[2], null)
        }
    }
    val footer = controls.copy(y = rows[count].y, height = line * 3 + 6f)
    val (before, after, actions) = footer.divide(1f, 1f, 2f)
    Element(before, paint = { fill(it, original, 0f) })
    Element(after, paint = { fill(it, color, 0f) })
    val buttons = ComposeLayout.column(actions, List(3) { line }, 3f)
    Button(buttons[0], Tr.TrollGui.OKAY.getTranslatedName()) { confirm() }
    Button(buttons[1], Tr.TrollGui.CANCEL.getTranslatedName()) { close() }
    Button(buttons[2], Tr.TrollGui.APPLY.getTranslatedName()) { setting.value = color }
}
