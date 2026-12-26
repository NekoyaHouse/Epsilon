package com.github.epsilon.gui.dropdown

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.graphics.text.IconMapping
import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.screen.PlatformNoticeScreen
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.gui.utils.RegistryListUi
import com.github.epsilon.kernel.render.animation.Easing
import com.github.epsilon.managers.sound.SoundKey
import com.github.epsilon.managers.sound.SoundManager
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.ClientSetting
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
    DropdownSettings(values, module.settingGroups, clientRoot = module === ClientSetting)
}

@Composable
@NonRestartableComposable
internal fun Rows.DropdownSettings(
    values: List<Setting<*>>, groups: List<SettingGroup>, clientRoot: Boolean = false,
) {
    val settings = Rows(scale, DropdownTheme.SETTING_GAP * scale, DropdownTheme.SETTING_HEIGHT)
    settings.DropdownSections(values, groups, null, 0, clientRoot)
    val gap = (settings.spacing - spacing).coerceAtLeast(0f)
    if (gap > 0f && settings.entries.isNotEmpty()) {
        append(Rows.Item("settings-top-gap" to values.firstOrNull(), gap) {})
    }
    for (entry in settings.entries) {
        append(Rows.Item(entry.id, entry.height + gap) { bounds ->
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
    depth: Int,
    clientRoot: Boolean = false,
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
                if (clientRoot) {
                    Row(
                        modifier = area
                            .padding(horizontal = (2f * scale).dp)
                            .hoverable(interaction)
                            .clickable { value.value.run() }
                            .background(DropdownTheme.buttonSurface(hover), (9f * scale).dp)
                            .padding(horizontal = inset.dp),
                        horizontalArrangement = Arrangement.spacedBy((4f * scale).dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(IconMapping.DASHBOARD, 9f * scale, DropdownTheme.buttonText())
                        Text(
                            text = name,
                            size = font,
                            color = DropdownTheme.buttonText(),
                            fontLoader = StaticFontLoader.DEFAULT_BOLD,
                            ellipsis = true
                        )
                    }
                } else Box(
                    modifier = area.padding(horizontal = inset.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height((DropdownTheme.BUTTON_HEIGHT * scale).dp)
                            .hoverable(interaction)
                            .events(Events(press = { _, btn ->
                                if (btn == InputConstants.MOUSE_BUTTON_LEFT) value.value.run()
                            }))
                            .background(DropdownTheme.buttonSurface(hover), (DropdownTheme.BUTTON_RADIUS * scale).dp)
                            .padding(horizontal = (4f * scale).dp),
                        contentAlignment = Alignment.Center
                    ) {
                        MarqueeText(
                            modifier = Modifier.fillMaxSize(),
                            text = name,
                            size = font,
                            color = DropdownTheme.buttonText(),
                            scale = scale,
                            alignment = Alignment.Center
                        )
                    }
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
                        MarqueeText(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height((12f * scale).dp)
                                .events(Events(press = { _, button ->
                                    if (button == InputConstants.MOUSE_BUTTON_RIGHT) value.reset()
                                })),
                            text = name,
                            size = font,
                            color = DropdownTheme.settingLabel(),
                            scale = scale
                        )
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
                    Row(
                        modifier = modifier.padding(horizontal = inset.dp),
                        horizontalArrangement = Arrangement.spacedBy((3f * scale).dp)
                    ) {
                        MarqueeText(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .events(Events(press = { _, button ->
                                    if (button == InputConstants.MOUSE_BUTTON_RIGHT) value.reset()
                                })),
                            text = name,
                            size = font,
                            color = DropdownTheme.settingLabel(),
                            scale = scale
                        )
                        DropdownBinding(
                            modifier = Modifier.width((DropdownTheme.KEYBIND_WIDTH * scale).dp),
                            code = code,
                            scale = scale,
                            clearOnEscape = true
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
                        MarqueeText(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            text = name,
                            size = font,
                            color = DropdownTheme.settingLabel(),
                            scale = scale
                        )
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
                        MarqueeText(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height((titleHeight * scale).dp),
                            text = name,
                            size = font,
                            color = DropdownTheme.settingLabel(),
                            scale = scale
                        )
                        val suffix = observe {
                            if (value is RegistryListSetting<*>) RegistryListUi.labelText(value.registryType)
                            else Tr.Gui.LIST_ENTRIES.getTranslatedName()
                        }
                        val radius = (DropdownTheme.INPUT_RADIUS * scale).dp
                        val surface =
                            MD3Theme.lerp(MD3Theme.SECONDARY_CONTAINER, MD3Theme.PRIMARY_CONTAINER, hover * 0.6f)
                        val stroke = MD3Theme.lerp(MD3Theme.withAlpha(MD3Theme.OUTLINE, 90), MD3Theme.PRIMARY, hover)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height((14f * scale).dp)
                                .hoverable(interaction)
                                .track(field)
                                .clickable {
                                    SoundManager.playInUi(SoundKey.SETTINGS_OPEN)
                                    open(value, field.bounds)
                                }
                                .background(surface, radius)
                                .border((0.7f * scale).dp, stroke, radius)
                        ) {
                            Text(
                                modifier = Modifier.fillMaxSize(),
                                text = count.toString() + suffix,
                                size = 5.3f * scale,
                                color = MD3Theme.ON_SECONDARY_CONTAINER,
                                alignment = Alignment.CenterStart,
                                horizontalInset = (6f * scale).dp
                            )
                            Text(
                                modifier = Modifier.fillMaxSize(),
                                text = "+",
                                size = 5.7f * scale,
                                color = MD3Theme.ON_SECONDARY_CONTAINER,
                                alignment = Alignment.CenterEnd,
                                horizontalInset = (6f * scale).dp
                            )
                        }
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
            val title = observe { group.getDisplayName() }
            val arrow = expansion(!closed, DropdownTheme.ANIM_GROUP, Easing.EASE_OUT_CUBIC)
            val contents = if (arrow > 0f) Rows(scale, spacing, DropdownTheme.SETTING_HEIGHT) else null
            contents?.DropdownSections(values, group.children, group, depth + 1)
            val headerHeight = (if (clientRoot) 19f else DropdownTheme.GROUP_HEADER_HEIGHT) * scale
            val padding = DropdownTheme.GROUP_INSET * scale
            // 旧版每个子项（包括末项）后都有一段间距，标题下也留一段。
            val bodyHeight = if (contents == null) 0f else contents.height() + 2f * (padding + spacing)
            append(Rows.Item(group, headerHeight + bodyHeight * arrow) { area ->
                val width = remember { WidthState() }
                val inset = DropdownTheme.groupNestInset(depth, width.width / scale) * scale
                val radius = DropdownTheme.groupCardRadius(arrow) * scale
                val interaction = rememberHoverState()
                val hover = motion(if (interaction.hovered) 1f else 0f, DropdownTheme.ANIM_HOVER)
                val surface = if (clientRoot) {
                    Modifier.background(
                        MD3Theme.lerp(MD3Theme.SURFACE_CONTAINER, MD3Theme.SURFACE_CONTAINER_HIGH, arrow), radius.dp
                    )
                } else {
                    Modifier.background(DropdownTheme.groupCardBackground(depth), radius.dp)
                        .border((0.8f * scale).dp, DropdownTheme.groupCardOutline(depth), radius.dp)
                }
                Column(
                    modifier = area
                        .then(width.modifier)
                        .padding(horizontal = inset.coerceAtLeast(0f).dp)
                        .clipToBounds()
                        .then(surface)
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
                            .background(DropdownTheme.groupHeaderHover(hover), radius.dp),
                        horizontalArrangement = Arrangement.spacedBy(scale.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        MarqueeText(
                            modifier = Modifier
                                .weight(6f)
                                .fillMaxHeight()
                                .padding(horizontal = (5f * scale).dp),
                            text = title,
                            size = (if (clientRoot) DropdownTheme.MODULE_TEXT_SCALE else DropdownTheme.GROUP_HEADER_TEXT_SCALE) * scale,
                            color = if (clientRoot) MD3Theme.lerp(MD3Theme.ON_SURFACE, MD3Theme.PRIMARY, arrow)
                            else DropdownTheme.groupText(),
                            scale = scale
                        )
                        if (!clientRoot) Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                modifier = Modifier
                                    .size(
                                        (15f * scale).dp,
                                        (DropdownTheme.GROUP_COUNT_CHIP_HEIGHT * scale).dp
                                    )
                                    .background(
                                        DropdownTheme.groupCountChip(),
                                        (DropdownTheme.GROUP_COUNT_CHIP_HEIGHT * scale / 2).dp
                                    ),
                                text = count.toString(),
                                size = DropdownTheme.GROUP_COUNT_TEXT_SCALE * scale,
                                color = DropdownTheme.groupCountText()
                            )
                        }
                        if (clientRoot) Icon(
                            modifier = Modifier.width((16f * scale).dp).fillMaxHeight(),
                            glyph = if (closed) IconMapping.CHEVRON_RIGHT else IconMapping.EXPAND_MORE,
                            size = 9.5f * scale,
                            color = DropdownTheme.groupChevron(hover)
                        ) else Chevron(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            size = (2f * scale).dp,
                            progress = arrow,
                            color = DropdownTheme.groupChevron(hover)
                        )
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
            SettingLabel(
                modifier = Modifier
                    .fillMaxWidth()
                    .height((labelHeight * scale).dp),
                name = name,
                size = DropdownTheme.SETTING_TEXT_SCALE * scale,
                color = DropdownTheme.settingLabel(),
                requirement = if (supported) null else observe { Tr.PlatformOnly.BADGE.getTranslatedName() },
                scale = scale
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
                    .background(
                        if (supported) MD3Theme.filledFieldSurface(
                            open,
                            hover
                        ) else MD3Theme.SURFACE_CONTAINER_HIGH, radius.dp
                    )
                    .border(
                        (0.7f * scale).dp,
                        if (supported) MD3Theme.filledFieldIndicator(open, hover) else MD3Theme.OUTLINE_SOFT,
                        radius.dp
                    )
                    .padding(horizontal = (FIELD_TEXT_PADDING * scale).dp)
            ) {
                Text(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    text = current,
                    size = 6.4f * scale,
                    color = if (supported) MD3Theme.filledFieldContent(open) else MD3Theme.TEXT_MUTED,
                    alignment = Alignment.CenterStart,
                    ellipsis = true
                )
                Chevron(
                    modifier = Modifier
                        .width((8f * scale).dp)
                        .fillMaxHeight(),
                    size = (3f * scale).dp,
                    progress = progress,
                    color = if (supported) DropdownTheme.expandArrow(progress) else MD3Theme.TEXT_MUTED
                )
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
                        .background(DropdownTheme.settingSurface(), radius.dp)
                        .border((0.7f * scale).dp, DropdownTheme.inputIndicator(false), radius.dp)
                        .padding(vertical = (LIST_PADDING * scale).dp)
                        .clipToBounds(),
                    verticalArrangement = Arrangement.spacedBy((OPTION_GAP * scale).dp)
                ) {
                    for (index in modes.indices) {
                        val mode = modes[index]
                        val available = value.isModeSupportedUnchecked(mode)
                        val option = rememberHoverState()
                        val hovered = available && option.hovered
                        Box(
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
                        ) {
                            if (hovered) RoundRect(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = (1.5f * scale).dp),
                                color = MD3Theme.rowSurface(1f),
                                radius = (radius - scale).dp
                            )
                            SettingLabel(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = (FIELD_TEXT_PADDING * scale).dp),
                                name = observe { value.getTranslatedValueUnchecked(mode) },
                                size = 5.8f * scale,
                                color = if (hovered) MD3Theme.TEXT_PRIMARY else DropdownTheme.settingLabelMuted(),
                                requirement = if (available) null else observe { Tr.PlatformOnly.BADGE.getTranslatedName() },
                                scale = scale,
                                badgeFont = 5.1f,
                                badgeHeight = 11f
                            )
                        }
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
                    MarqueeText(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(((DropdownTheme.SETTING_HEIGHT - 1f) * scale).dp)
                            .offset(y = scale.dp),
                        text = name,
                        size = DropdownTheme.SETTING_TEXT_SCALE * scale,
                        color = DropdownTheme.settingLabel(),
                        scale = scale,
                        alignment = Alignment.TopStart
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
                        content = { display, cursor ->
                            val radius = (DropdownTheme.INPUT_RADIUS * scale).dp
                            FieldText(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(DropdownTheme.inputSurface(true), radius)
                                    .border((0.65f * scale).dp, DropdownTheme.inputIndicator(true), radius),
                                text = display,
                                cursor = cursor,
                                size = DropdownTheme.SETTING_TEXT_SCALE * scale,
                                color = DropdownTheme.inputText(),
                                horizontalInset = (5f * scale).dp
                            )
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
                Slider(
                    modifier = Modifier.fillMaxSize(),
                    progress = clamped,
                    deferred = deferred,
                    trackInset = inset,
                    update = applyPreview
                ) { amount ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = inset.dp)
                    ) {
                        Spacer(modifier = Modifier.height(scale.dp))
                        MarqueeText(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(((DropdownTheme.SETTING_HEIGHT - 1f) * scale).dp),
                            text = name,
                            size = DropdownTheme.SETTING_TEXT_SCALE * scale,
                            color = DropdownTheme.settingLabel(),
                            scale = scale,
                            alignment = Alignment.TopStart
                        )
                        DropdownSliderTrack(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height((DropdownTheme.SLIDER_HEIGHT * scale).dp),
                            amount = amount,
                            scale = scale
                        )
                        Spacer(modifier = Modifier.height((3f * scale).dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                        ) {
                            val size = 4.9f * scale
                            Text(
                                modifier = Modifier.fillMaxSize(),
                                text = minText,
                                size = size,
                                color = DropdownTheme.settingLabelMuted(),
                                alignment = Alignment.TopStart
                            )
                            Text(
                                modifier = Modifier.fillMaxSize(),
                                text = if (deferred && amount != clamped) formatProgress(amount) else formatDisplay(
                                    current
                                ),
                                size = size,
                                color = DropdownTheme.settingLabel(),
                                alignment = Alignment.TopCenter
                            )
                            Text(
                                modifier = Modifier.fillMaxSize(),
                                text = maxText,
                                size = size,
                                color = DropdownTheme.settingLabelMuted(),
                                alignment = Alignment.TopEnd
                            )
                        }
                    }
                }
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

@Composable
private fun DropdownSliderTrack(
    modifier: Modifier = Modifier,
    amount: Float,
    scale: Float,
) {
    val knob = DropdownTheme.SLIDER_KNOB_RADIUS * scale
    val radius = DropdownTheme.SLIDER_RADIUS * scale
    Canvas(modifier = modifier.outset(knob.dp)) {
        val track = it.inset(knob)
        fill(track, DropdownTheme.sliderTrack(), radius)
        val active = track.width * amount
        if (active > 0.5f * scale) fill(track.copy(width = active), DropdownTheme.sliderActive(), radius)
        val x = track.x + active
        val y = track.y + track.height * 0.5f
        addRoundRect(x - knob, y - knob, knob * 2f, knob * 2f, knob, DropdownTheme.sliderKnob())
    }
}
