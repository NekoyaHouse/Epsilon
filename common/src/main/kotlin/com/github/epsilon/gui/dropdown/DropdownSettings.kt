package com.github.epsilon.gui.dropdown

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.screen.PlatformNoticeScreen
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.gui.utils.RegistryListUi
import com.github.epsilon.kernel.render.animation.Easing
import com.github.epsilon.managers.sound.SoundKey
import com.github.epsilon.managers.sound.SoundManager
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.Setting
import com.github.epsilon.settings.SettingGroup
import com.github.epsilon.settings.impl.*
import com.mojang.blaze3d.platform.InputConstants
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.*
import kotlin.math.roundToInt
import com.github.epsilon.assets.i18n.EpsilonTranslations as Tr

@Composable
@NonRestartableComposable
internal fun Rows.DropdownSettings(module: Module) {
    val values = observe { module.settings.filter { it.isVisible } }
    DropdownSettings(values, module.settingGroups)
}

@Composable
@NonRestartableComposable
internal fun Rows.DropdownSettings(values: List<Setting<*>>, groups: List<SettingGroup>) {
    val settings = Rows(scale, DropdownTheme.SETTING_GAP * scale, DropdownTheme.SETTING_HEIGHT)
    settings.DropdownSections(values, groups, null, 0)
    val gap = (settings.spacing - spacing).coerceAtLeast(0f)
    if (gap > 0f && settings.entries.isNotEmpty()) {
        entries.add(Rows.Item("settings-top-gap" to values.firstOrNull(), gap) {})
    }
    for (entry in settings.entries) {
        entries.add(Rows.Item(entry.id, entry.height + gap) { bounds ->
            Box(
                modifier = bounds,
                contentAlignment = Alignment.TopCenter
            ) {
                entry.content(
                    Modifier
                        .fillMaxWidth()
                        .height(entry.height.dp)
                        .padding(horizontal = (2f * scale).dp)
                )
            }
        })
    }
}

@Composable
@NonRestartableComposable
private fun Rows.DropdownSections(
    values: List<Setting<*>>,
    groups: List<SettingGroup>,
    parent: SettingGroup?,
    depth: Int
) {
    for (value in values.filter { it.groupRef === parent }) key(value) {
        val name = observe { value.displayName }
        val inset = DropdownTheme.SETTING_PADDING_X * scale
        val font = DropdownTheme.SETTING_TEXT_SCALE * scale
        when {
            !observe { value.isSupported() } -> item(value) { area ->
                RestrictedSetting(
                    modifier = area.padding(horizontal = inset.dp),
                    setting = value,
                    name = name,
                    font = font,
                    scale = scale
                )
            }

            value is ButtonSetting -> item(value, DropdownTheme.SETTING_HEIGHT + 2f) { area ->
                val interaction = rememberHoverState()
                val hover = motion(if (interaction.hovered) 1f else 0f, DropdownTheme.ANIM_HOVER)
                Box(
                    modifier = area.padding(horizontal = inset.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Control(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height((DropdownTheme.BUTTON_HEIGHT * scale).dp)
                            .hoverable(interaction),
                        events = Events(press = { _, btn ->
                            if (btn == InputConstants.MOUSE_BUTTON_LEFT) value.value.run()
                        }),
                        paint = {
                            fill(it, DropdownTheme.buttonSurface(hover), DropdownTheme.BUTTON_RADIUS * scale)
                            dropdownText(
                                it.padSides(4f * scale),
                                name,
                                font,
                                DropdownTheme.buttonText(),
                                Alignment.Center
                            )
                        }
                    )
                }
            }

            value is IntSetting -> {
                val current = observe { value.value }
                val from = value.range.first
                val to = value.range.last
                val span = (to - from).coerceAtLeast(1)
                val step = value.step.coerceAtLeast(1)
                fun number(p: Float) = (from + (p * span / step).roundToInt() * step).coerceIn(value.range)
                DropdownNumberSlider(
                    setting = value,
                    name = name,
                    scale = scale,
                    current = current,
                    progress = (current - from).toFloat() / span,
                    minText = from.toString(),
                    maxText = to.toString(),
                    formatDisplay = { it.toString() },
                    formatProgress = { number(it).toString() },
                    formatPlain = { it.toString() },
                    maxLength = 12,
                    charAllowed = { it in '0'..'9' || it == '-' },
                    parse = { it.toIntOrNull() },
                    applyPreview = { p -> value.value = number(p) },
                    applyUnbounded = { value.setUnboundedValue(it) },
                )
            }

            value is DoubleSetting -> {
                val current = observe { value.value }
                val from = value.range.start
                val to = value.range.endInclusive
                val span = (to - from).coerceAtLeast(1e-8)
                fun number(p: Float): Double {
                    val raw = p * span
                    val step = value.step
                    return (from + if (step > 0) (raw / step).roundToInt() * step else raw).coerceIn(value.range)
                }
                DropdownNumberSlider(
                    setting = value,
                    name = name,
                    scale = scale,
                    current = current,
                    progress = ((current - from) / span).toFloat(),
                    minText = DOUBLE_SLIDER_FORMAT.format(from),
                    maxText = DOUBLE_SLIDER_FORMAT.format(to),
                    formatDisplay = { DOUBLE_SLIDER_FORMAT.format(it) },
                    formatProgress = { DOUBLE_SLIDER_FORMAT.format(number(it)) },
                    formatPlain = { DOUBLE_SLIDER_FORMAT.format(it) },
                    maxLength = 16,
                    charAllowed = { it in '0'..'9' || it == '.' || it == '-' },
                    parse = { it.toDoubleOrNull() },
                    applyPreview = { p -> value.value = number(p) },
                    applyUnbounded = { value.setUnboundedValue(it) },
                )
            }

            value is StringSetting -> {
                val current = observe { value.value }
                item(value, 30f) { modifier ->
                    Column(
                        modifier = modifier.padding(horizontal = inset.dp),
                        verticalArrangement = Arrangement.spacedBy((2f * scale).dp)
                    ) {
                        Control(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height((12f * scale).dp),
                            events = Events(press = { _, button -> if (button == InputConstants.MOUSE_BUTTON_RIGHT) value.reset() })
                        ) { dropdownText(it, name, font, DropdownTheme.settingLabel()) }
                        DropdownField(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height((16f * scale).dp),
                            value = current,
                            hint = name,
                            scale = scale
                        ) { value.value = it }
                    }
                }
            }

            value is KeybindSetting -> {
                val code = observe { value.value }
                item(value) { modifier ->
                    Row(modifier = modifier.padding(horizontal = inset.dp)) {
                        Control(
                            modifier = Modifier.weight(1f),
                            events = Events(press = { _, button -> if (button == InputConstants.MOUSE_BUTTON_RIGHT) value.reset() })
                        ) { dropdownText(it, name, font, DropdownTheme.settingLabel()) }
                        DropdownBinding(
                            modifier = Modifier.width((DropdownTheme.KEYBIND_WIDTH * scale).dp),
                            code = code,
                            scale = scale
                        ) {
                            value.value = it
                        }
                    }
                }
            }

            value is BoolSetting -> {
                val checked = observe { value.value }
                item(value, 16f) { area ->
                    val target = if (checked) 1f else 0f
                    val progress = motion(target, DropdownTheme.ANIM_TOGGLE, start = target)
                    val position = remember { LayoutCoordinates() }
                    val interaction = rememberHoverState()
                    val bounce = motion(target, 450L, start = target, easing = Easing.EASE_OUT_ELASTIC)
                    val hover = motion(if (interaction.hovered) 1f else 0f, DropdownTheme.ANIM_HOVER)
                    Row(
                        modifier = area
                            .events(Events(press = { _, button ->
                                if (button == InputConstants.MOUSE_BUTTON_RIGHT) {
                                    value.reset()
                                } else {
                                    val next = !checked
                                    value.value = next
                                    SoundManager.playInUi(if (next) SoundKey.SETTINGS_OPEN else SoundKey.SETTINGS_CLOSE)
                                }
                            }))
                            .drawBehind {
                                val track = position.bounds
                                fill(track, MD3Theme.switchTrack(progress), track.height / 2)
                                val outline = MD3Theme.switchTrackOutlineWidth(progress) * scale
                                if (outline > 0.01f) {
                                    addOutline(
                                        track.x, track.y, track.width, track.height, track.height / 2, outline,
                                        MD3Theme.switchTrackOutline(progress, hover)
                                    )
                                }
                                val size = (6f + 3f * progress) * scale
                                val width = size + 3.5f * scale * 4f * progress * (1f - progress)
                                val inside = track.padSides((3.5f - 1.5f * progress) * scale)
                                val start = ComposeLayout.box(inside, width, size, Alignment.CenterStart)
                                val knob = start.copy(x = start.x + (inside.width - start.width) * bounce)
                                if (hover > 0.02f) {
                                    val halo =
                                        ComposeLayout.box(
                                            knob.inset(-8f * scale),
                                            16f * scale,
                                            16f * scale,
                                            Alignment.Center
                                        )
                                    fill(halo, MD3Theme.switchHoverLayer(progress, hover), halo.height / 2)
                                }
                                fill(knob, MD3Theme.switchKnob(progress, hover), size / 2)
                            }
                            .padding(horizontal = inset.dp),
                        horizontalArrangement = Arrangement.spacedBy((3f * scale).dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Canvas(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        ) {
                            dropdownText(
                                it,
                                name,
                                font,
                                DropdownTheme.settingLabel()
                            )
                        }
                        Spacer(
                            modifier = Modifier
                                .size((22f * scale).dp, (12f * scale).dp)
                                .track(position)
                                .outset((2f * scale).dp)
                                .hoverable(interaction)
                        )
                    }
                }
            }

            value is ColorSetting -> DropdownColor(value, name)
            value is EnumSetting<*> -> DropdownEnum(value, name)
            value is StringListSetting || value is RegistryListSetting<*> -> {
                val titleHeight = DropdownTheme.SETTING_HEIGHT - 1f
                item(value, titleHeight + 14f) { bounds ->
                    val open = LocalOpenPicker.current
                    val field = remember { LayoutCoordinates() }
                    val count = observe { value.value.size }
                    val interaction = rememberHoverState()
                    val hover = motion(if (interaction.hovered) 1f else 0f, DropdownTheme.ANIM_HOVER)
                    Column(modifier = bounds.padding(horizontal = inset.dp)) {
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height((titleHeight * scale).dp)
                        ) {
                            dropdownText(it, name, font, DropdownTheme.settingLabel())
                        }
                        Control(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height((14f * scale).dp)
                                .hoverable(interaction)
                                .track(field),
                            events = pickerClick {
                                SoundManager.playInUi(SoundKey.SETTINGS_OPEN)
                                open(value, field.bounds)
                            },
                            paint = {
                                val suffix =
                                    if (value is RegistryListSetting<*>) RegistryListUi.labelText(value.registryType)
                                    else Tr.Gui.LIST_ENTRIES.getTranslatedName()
                                val radius = DropdownTheme.INPUT_RADIUS * scale
                                fill(
                                    it,
                                    MD3Theme.lerp(
                                        MD3Theme.SECONDARY_CONTAINER,
                                        MD3Theme.PRIMARY_CONTAINER,
                                        hover * 0.6f
                                    ),
                                    radius
                                )
                                dropdownOutline(
                                    it, radius, 0.7f * scale,
                                    MD3Theme.lerp(MD3Theme.withAlpha(MD3Theme.OUTLINE, 90), MD3Theme.PRIMARY, hover)
                                )
                                val line = it.padSides(6f * scale)
                                caption(
                                    line,
                                    count.toString() + suffix,
                                    5.3f * scale,
                                    MD3Theme.ON_SECONDARY_CONTAINER,
                                    Alignment.CenterStart
                                )
                                caption(line, "+", 5.7f * scale, MD3Theme.ON_SECONDARY_CONTAINER, Alignment.CenterEnd)
                            }
                        )
                    }
                }
            }

            else -> Setting(value)
        }
    }
    for (group in groups) key(group) {
        val count = values.count { generateSequence(it.groupRef) { g -> g.parent }.contains(group) }
        if (count > 0) {
            val closed = observe { group.isCollapsed }
            val title = group.getDisplayName()
            val arrow = expansion(!closed, DropdownTheme.ANIM_GROUP, Easing.EASE_OUT_CUBIC)
            val contents = if (arrow > 0f) Rows(scale, spacing, DropdownTheme.SETTING_HEIGHT) else null
            contents?.DropdownSections(values, group.children, group, depth + 1)
            val headerHeight = DropdownTheme.GROUP_HEADER_HEIGHT * scale
            val padding = DropdownTheme.GROUP_INSET * scale
            // 旧版每个子项（包括末项）后都有一段间距，标题下也留一段。
            val bodyHeight = if (contents == null) 0f else contents.height() + 2f * (padding + spacing)
            entries.add(Rows.Item(group, headerHeight + bodyHeight * arrow) { area ->
                val width = remember { WidthState() }
                val inset = DropdownTheme.groupNestInset(depth, width.width / scale) * scale
                val radius = DropdownTheme.groupCardRadius(arrow) * scale
                val interaction = rememberHoverState()
                val hover = motion(if (interaction.hovered) 1f else 0f, DropdownTheme.ANIM_HOVER)
                Column(
                    modifier = area
                        .then(width.modifier)
                        .padding(horizontal = inset.coerceAtLeast(0f).dp)
                        .clipToBounds()
                        .drawBehind {
                            fill(it, DropdownTheme.groupCardBackground(depth), radius)
                            dropdownOutline(it, radius, 0.8f * scale, DropdownTheme.groupCardOutline(depth))
                        }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(headerHeight.dp)
                            .hoverable(interaction)
                            .events(Events(press = { _, _ ->
                                group.toggleCollapsed()
                                SoundManager.playInUi(if (group.isCollapsed) SoundKey.SETTINGS_CLOSE else SoundKey.SETTINGS_OPEN)
                            }))
                            .drawBehind { fill(it, DropdownTheme.groupHeaderHover(hover), radius) },
                        horizontalArrangement = Arrangement.spacedBy(scale.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Canvas(
                            modifier = Modifier
                                .weight(6f)
                                .fillMaxHeight()
                        ) {
                            dropdownText(
                                it.padSides(5f * scale), title, DropdownTheme.GROUP_HEADER_TEXT_SCALE * scale,
                                DropdownTheme.groupText()
                            )
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            contentAlignment = Alignment.Center
                        ) {
                            Canvas(
                                modifier = Modifier.size(
                                    (15f * scale).dp,
                                    (DropdownTheme.GROUP_COUNT_CHIP_HEIGHT * scale).dp
                                )
                            ) {
                                fill(it, DropdownTheme.groupCountChip(), it.height / 2)
                                caption(
                                    it, count.toString(), DropdownTheme.GROUP_COUNT_TEXT_SCALE * scale,
                                    DropdownTheme.groupCountText()
                                )
                            }
                        }
                        Canvas(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        ) {
                            addChevronTriangle(
                                it.x + it.width / 2, it.y + it.height / 2, 2f * scale,
                                arrow, DropdownTheme.groupChevron(hover)
                            )
                        }
                    }
                    if (contents != null) RowGroup(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(padding.dp, (padding + spacing).dp),
                        rows = contents
                    )
                }
            })
        }
    }
}

private const val OPTION_HEIGHT = 12f
private const val OPTION_GAP = 1f
private const val LIST_PADDING = 2f
private const val FIELD_HEIGHT = 14f
private const val FIELD_TEXT_PADDING = 6f

@Composable
@NonRestartableComposable
private fun Rows.DropdownEnum(value: EnumSetting<*>, name: String) {
    var expanded by remember { mutableStateOf(false) }
    val current = observe { value.translatedValue }
    val supported = observe { value.isCurrentValueSupported() }
    val modes = observe { value.modes.filter { it !== value.value } }
    val open = expanded && modes.isNotEmpty()
    val progress = expansion(open, DropdownTheme.ANIM_EXPAND, Easing.DECELERATE)
    val labelHeight = DropdownTheme.SETTING_HEIGHT - 1f
    val collapsedHeight = labelHeight + FIELD_HEIGHT
    val listHeight = 2 * LIST_PADDING + modes.size * OPTION_HEIGHT + (modes.size - 1).coerceAtLeast(0) * OPTION_GAP
    item(value, collapsedHeight + (DropdownTheme.SETTING_GAP + listHeight) * progress) { area ->
        val interaction = rememberHoverState()
        val hover = motion(if (open || interaction.hovered) 1f else 0f, DropdownTheme.ANIM_HOVER)
        Column(modifier = area.padding(horizontal = (DropdownTheme.SETTING_PADDING_X * scale).dp)) {
            val radius = DropdownTheme.INPUT_RADIUS * scale
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height((labelHeight * scale).dp),
                paint = {
                    if (supported) dropdownText(
                        it,
                        name,
                        DropdownTheme.SETTING_TEXT_SCALE * scale,
                        DropdownTheme.settingLabel()
                    )
                    else restrictedLabel(
                        it,
                        name,
                        DropdownTheme.SETTING_TEXT_SCALE * scale,
                        Tr.PlatformOnly.BADGE.getTranslatedName(),
                        scale
                    )
                }
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height((FIELD_HEIGHT * scale).dp)
                    .hoverable(interaction)
                    .events(Events(press = { _, code ->
                        if (code == InputConstants.MOUSE_BUTTON_RIGHT) {
                            value.reset()
                        } else {
                            expanded = !open && modes.isNotEmpty()
                            if (modes.isNotEmpty()) {
                                SoundManager.playInUi(if (expanded) SoundKey.SETTINGS_OPEN else SoundKey.SETTINGS_CLOSE)
                            }
                        }
                    }))
                    .drawBehind {
                        fill(
                            it,
                            if (supported) MD3Theme.filledFieldSurface(
                                open,
                                hover
                            ) else MD3Theme.SURFACE_CONTAINER_HIGH,
                            radius
                        )
                        dropdownOutline(
                            it, radius, 0.7f * scale,
                            if (supported) MD3Theme.filledFieldIndicator(open, hover) else MD3Theme.OUTLINE_SOFT
                        )
                    }
                    .padding(horizontal = (FIELD_TEXT_PADDING * scale).dp)
            ) {
                Canvas(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                ) {
                    dropdownText(
                        it, current, 6.4f * scale,
                        if (supported) MD3Theme.filledFieldContent(open) else MD3Theme.TEXT_MUTED
                    )
                }
                Canvas(
                    modifier = Modifier
                        .width((8f * scale).dp)
                        .fillMaxHeight()
                ) {
                    addChevronTriangle(
                        it.x + it.width / 2, it.y + it.height / 2, 3f * scale, progress,
                        if (supported) DropdownTheme.expandArrow(progress) else MD3Theme.TEXT_MUTED
                    )
                }
            }
            if (progress > 0f && modes.isNotEmpty()) {
                Spacer(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height((listHeight * scale * progress).dp)
                        .drawBehind {
                            fill(it, DropdownTheme.settingSurface(), radius)
                            dropdownOutline(it, radius, 0.7f * scale, DropdownTheme.inputIndicator(false))
                        }
                        .padding(vertical = (LIST_PADDING * scale).dp)
                        .clipToBounds(),
                    verticalArrangement = Arrangement.spacedBy((OPTION_GAP * scale).dp)
                ) {
                    for (index in modes.indices) {
                        val mode = modes[index]
                        val available = value.isModeSupportedUnchecked(mode)
                        val option = rememberHoverState()
                        val hovered = available && option.hovered
                        Control(
                            modifier = Modifier
                                .fillMaxWidth()
                                .requiredHeight((OPTION_HEIGHT * scale).dp)
                                .hoverable(option),
                            events = Events(press = { _, _ ->
                                if (value.isModeSupportedUnchecked(mode)) {
                                    value.setMode(mode.name)
                                    expanded = false
                                    SoundManager.playInUi(SoundKey.SETTINGS_CLOSE)
                                } else {
                                    SoundManager.playInUi(SoundKey.SETTINGS_CLOSE)
                                    PlatformNoticeScreen.showOption(value, mode)
                                }
                            }),
                            paint = {
                                if (hovered) fill(it.padSides(1.5f * scale), MD3Theme.rowSurface(1f), radius - scale)
                                val line = it.padSides(FIELD_TEXT_PADDING * scale)
                                val text = value.getTranslatedValueUnchecked(mode)
                                if (available) dropdownText(
                                    line, text, 5.8f * scale,
                                    if (hovered) MD3Theme.TEXT_PRIMARY else DropdownTheme.settingLabelMuted()
                                )
                                else restrictedLabel(
                                    line,
                                    text,
                                    5.8f * scale,
                                    Tr.PlatformOnly.BADGE.getTranslatedName(),
                                    scale,
                                    5.1f,
                                    11f
                                )
                            }
                        )
                    }
                }
            }
        }
    }
}

private val DOUBLE_SLIDER_FORMAT = DecimalFormat("#0.00", DecimalFormatSymbols(Locale.ROOT))

@Composable
@NonRestartableComposable
private fun <T : Number> Rows.DropdownNumberSlider(
    setting: Setting<T>,
    name: String,
    scale: Float,
    current: T,
    progress: Float,
    minText: String,
    maxText: String,
    formatDisplay: (T) -> String,
    formatProgress: (Float) -> String,
    formatPlain: (T) -> String,
    maxLength: Int,
    charAllowed: (Char) -> Boolean,
    parse: (String) -> T?,
    applyPreview: (Float) -> Unit,
    applyUnbounded: (T) -> Unit,
) {
    val host = LocalScene.current
    var editing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var pendingInput by remember { mutableStateOf<T?>(null) }
    var cancelled by remember { mutableStateOf(false) }
    val focusId = remember { Any() }

    LaunchedEffect(editing) {
        if (editing) host.root.findFocus(focusId)?.let(host::focus)
    }

    fun commitDraft() {
        val parsed = parse(draft)
        if (parsed != null) {
            pendingInput = null
            applyUnbounded(parsed)
        } else {
            pendingInput?.let {
                pendingInput = null
                applyUnbounded(it)
            }
        }
    }

    item(setting, DropdownTheme.SETTING_HEIGHT + 15f) { area ->
        val deferred = setting.isApplyWhenRelease
        val inset = DropdownTheme.SETTING_PADDING_X * scale
        val editor = Modifier
            .fillMaxWidth()
            .height((DropdownTheme.INPUT_HEIGHT * scale).dp)
            .offset(y = ((DropdownTheme.SETTING_HEIGHT - 5f) * scale).dp)
        Box(modifier = area) {
            if (editing) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = inset.dp)
                ) {
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(((DropdownTheme.SETTING_HEIGHT - 1f) * scale).dp)
                            .offset(y = scale.dp),
                        paint = {
                            dropdownText(
                                it,
                                name,
                                DropdownTheme.SETTING_TEXT_SCALE * scale,
                                DropdownTheme.settingLabel(),
                                Alignment.TopStart
                            )
                        }
                    )
                    Field(
                        modifier = editor,
                        value = draft,
                        hint = formatPlain(current),
                        focusId = focusId,
                        submit = {
                            commitDraft()
                            editing = false
                            host.focus(null)
                        },
                        dismiss = {
                            cancelled = true
                            pendingInput = null
                            editing = false
                            host.focus(null)
                        },
                        onFocusChange = { focused ->
                            if (!focused && editing) {
                                if (!cancelled) commitDraft()
                                cancelled = false
                                pendingInput = null
                                editing = false
                            }
                        },
                        paint = { box, display, cursor ->
                            val radius = DropdownTheme.INPUT_RADIUS * scale
                            fill(box, DropdownTheme.inputSurface(true), radius)
                            dropdownOutline(box, radius, 0.65f * scale, DropdownTheme.inputIndicator(true))
                            val line = box.padSides(5f * scale)
                            val size = DropdownTheme.SETTING_TEXT_SCALE * scale
                            val color = DropdownTheme.inputText()
                            if (cursor != null) {
                                val caret = textMetrics.getWidth(display.take(cursor + 1), size)
                                caption(
                                    line.copy(x = line.x - (caret - line.width).coerceAtLeast(0f)),
                                    display,
                                    size,
                                    color,
                                    Alignment.CenterStart
                                )
                            } else {
                                dropdownText(line, display, size, color)
                            }
                        },
                        change = { next ->
                            val filtered = next.filter(charAllowed).take(maxLength)
                            if (filtered != draft) {
                                draft = filtered
                                parse(filtered)?.let { parsed ->
                                    if (deferred) pendingInput = parsed else applyUnbounded(parsed)
                                }
                            }
                        },
                    )
                }
            } else {
                val clamped = progress.coerceIn(0f, 1f)
                val title = remember { LayoutCoordinates() }
                val bar = remember { LayoutCoordinates() }
                val labels = remember { LayoutCoordinates() }
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = inset.dp)
                ) {
                    Spacer(modifier = Modifier.height(scale.dp))
                    Spacer(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(((DropdownTheme.SETTING_HEIGHT - 1f) * scale).dp)
                            .track(title)
                    )
                    Spacer(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height((DropdownTheme.SLIDER_HEIGHT * scale).dp)
                            .track(bar)
                    )
                    Spacer(modifier = Modifier.height((3f * scale).dp))
                    Spacer(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .track(labels)
                    )
                }
                Slider(
                    modifier = Modifier.fillMaxSize(),
                    title = name,
                    progress = clamped,
                    deferred = deferred,
                    trackInset = inset,
                    paint = { _, amount ->
                        val track = bar.bounds
                        val titleArea = title.bounds
                        val labelsArea = labels.bounds
                        dropdownText(
                            titleArea,
                            name,
                            DropdownTheme.SETTING_TEXT_SCALE * scale,
                            DropdownTheme.settingLabel(),
                            Alignment.TopStart
                        )
                        fill(track, DropdownTheme.sliderTrack(), DropdownTheme.SLIDER_RADIUS * scale)
                        val activeW = track.width * amount
                        if (activeW > 0.5f * scale) {
                            fill(
                                track.copy(width = activeW),
                                DropdownTheme.sliderActive(),
                                DropdownTheme.SLIDER_RADIUS * scale
                            )
                        }
                        val kr = DropdownTheme.SLIDER_KNOB_RADIUS * scale
                        val knobX = track.x + activeW
                        val knobY = track.y + track.height * 0.5f
                        addRoundRect(knobX - kr, knobY - kr, kr * 2f, kr * 2f, kr, DropdownTheme.sliderKnob())

                        val valueScale = 4.9f * scale
                        val currentText =
                            if (deferred && amount != clamped) formatProgress(amount) else formatDisplay(current)
                        caption(labelsArea, minText, valueScale, DropdownTheme.settingLabelMuted(), Alignment.TopStart)
                        caption(labelsArea, currentText, valueScale, DropdownTheme.settingLabel(), Alignment.TopCenter)
                        caption(labelsArea, maxText, valueScale, DropdownTheme.settingLabelMuted(), Alignment.TopEnd)
                    },
                    update = applyPreview
                )
                Box(
                    modifier = editor.padding(horizontal = inset.dp),
                    events = Events(
                        acceptsPress = { it == InputConstants.MOUSE_BUTTON_RIGHT },
                        press = { _, _ ->
                            draft = formatPlain(current)
                            pendingInput = null
                            cancelled = false
                            editing = true
                        },
                    )
                )
            }
        }
    }
}
