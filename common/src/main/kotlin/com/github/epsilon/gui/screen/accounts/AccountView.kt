package com.github.epsilon.gui.screen.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.accounts.Account
import com.github.epsilon.accounts.AccountType
import com.github.epsilon.assets.i18n.EpsilonTranslations.Gui
import com.github.epsilon.assets.resources.ResourceLocationUtils
import com.github.epsilon.graphics.render2d.Canvas2D
import com.github.epsilon.graphics.render2d.Render2DTexture
import com.github.epsilon.graphics.render2d.TextMetrics
import com.github.epsilon.graphics.text.IconMapping
import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.lib.control.UiTextField
import com.github.epsilon.gui.theme.MD3Theme
import java.awt.Color

internal fun AccountType.label(): String = when (this) {
    AccountType.Cracked -> Gui.ACCOUNTS_ADD_CRACKED
    AccountType.Microsoft -> Gui.ACCOUNTS_ADD_MICROSOFT
    AccountType.TheAltening -> Gui.ACCOUNTS_ADD_ALTENING
    AccountType.Session -> Gui.ACCOUNTS_ADD_SESSION
}.getTranslatedName()

internal enum class AccountButton {
    PRIMARY, TONAL, NEUTRAL, ICON, DESTRUCTIVE;

    val container: Color?
        get() = when (this) {
            PRIMARY -> MD3Theme.PRIMARY
            TONAL -> MD3Theme.SECONDARY_CONTAINER
            NEUTRAL -> MD3Theme.SURFACE_CONTAINER_HIGHEST
            ICON -> null
            DESTRUCTIVE -> MD3Theme.ERROR
        }

    val content: Color
        get() = when (this) {
            PRIMARY -> MD3Theme.ON_PRIMARY
            TONAL -> MD3Theme.ON_SECONDARY_CONTAINER
            NEUTRAL -> MD3Theme.TEXT_PRIMARY
            ICON -> MD3Theme.TEXT_SECONDARY
            DESTRUCTIVE -> MD3Theme.ON_ERROR
        }
}

internal class AccountView(val layout: AccountLayout, val interactive: Boolean) {
    private val text = TextMetrics()

    fun click(action: () -> Unit) = if (interactive) Events(press = { _, _ -> action() }) else null

    @Composable
    fun Fill(modifier: Modifier = Modifier, color: Color, radius: Int = 10) {
        RoundRect(
            modifier = modifier,
            color = color,
            radius = radius.dp
        )
    }

    @Composable
    fun OutlinedCard(
        modifier: Modifier = Modifier,
        color: Color,
        radius: Int,
        outline: Color = MD3Theme.OUTLINE_SOFT,
        shadowBlur: Float = 0f,
        shadowColor: Color = MD3Theme.SHADOW,
    ) {
        val corner = radius.toFloat()
        val bleed = shadowBlur + 1f / (layout.pixelScale * layout.scale).toFloat()
        Canvas(modifier = modifier.outset(bleed.dp)) {
            val area = layout.snap(it.inset(bleed))
            if (shadowBlur > 0f) addShadow(area.x, area.y, area.width, area.height, corner, shadowBlur, shadowColor)
            fill(area, color, corner)
            innerOutline(area, corner, 1.3f, outline)
        }
    }

    private fun Canvas2D.drawLabel(value: String, area: Bounds, size: Int, color: Color, centered: Boolean) {
        val font = size.toFloat()
        val width = text.getWidth(value, font)
        val actual = if (width > area.width) font * area.width / width else font
        val x = if (centered) area.x + (area.width - text.getWidth(value, actual)) / 2 else area.x
        addText(value, x, area.y + (area.height - text.getHeight(actual)) / 2, actual, color)
    }

    @Composable
    fun Label(
        modifier: Modifier = Modifier,
        value: String,
        size: Int,
        color: Color = MD3Theme.TEXT_PRIMARY,
        centered: Boolean = false
    ) {
        Canvas(modifier = modifier) { drawLabel(value, it, size, color, centered) }
    }

    private fun Canvas2D.drawIcon(glyph: String, x: Float, y: Float, size: Float, color: Color) {
        val font = StaticFontLoader.ICONS
        addText(glyph, x - text.getWidth(glyph, size, font) / 2, y - text.getHeight(size, font) / 2, size, color, font)
    }

    @Composable
    fun Icon(modifier: Modifier = Modifier, glyph: String, size: Int, color: Color = MD3Theme.TEXT_PRIMARY) {
        if (glyph != IconMapping.MICROSOFT) {
            Canvas(modifier = modifier) {
                drawIcon(
                    glyph,
                    it.x + it.width / 2,
                    it.y + it.height / 2,
                    size.toFloat(),
                    color
                )
            }
            return
        }
        // 同一个字体图标在四个象限分别着色，分割线始终对齐中心。
        Box(modifier = modifier) {
            val corners = listOf(Alignment.TopStart, Alignment.TopEnd, Alignment.BottomStart, Alignment.BottomEnd)
            for ([i, tint] in MICROSOFT_COLORS.withIndex()) {
                Canvas(
                    modifier = Modifier
                        .align(corners[i])
                        .fillMaxSize(0.5f)
                ) {
                    val x = if (i % 2 == 0) it.right() else it.x
                    val y = if (i < 2) it.bottom() else it.y
                    drawIcon(glyph, x, y, size.toFloat(), tint)
                }
            }
        }
    }

    @Composable
    fun ActionButton(
        modifier: Modifier = Modifier,
        style: AccountButton,
        title: String? = null,
        glyph: String? = null,
        size: Int = 16,
        enabled: Boolean = true,
        action: () -> Unit,
    ) {
        val foreground = if (enabled) style.content else MD3Theme.TEXT_MUTED
        val background = if (enabled) style.container else MD3Theme.SURFACE_CONTAINER_HIGH
        val hover = rememberHoverState()
        val highlighted = interactive && enabled && hover.hovered
        Control(
            modifier = modifier.hoverable(hover),
            events = if (enabled) click(action) else null
        ) { area ->
            if (background != null) fill(area, background, 10f)
            if (highlighted) fill(area, MD3Theme.hoverLayer(foreground, 1f), 10f)
            val gap = if (glyph != null && title != null) 30f else 0f
            val width = if (title == null) 0f else minOf(text.getWidth(title, size.toFloat()), area.width - gap - 16f)
            val center = area.x + area.width / 2
            val start = center - (gap + width) / 2
            if (glyph != null) drawIcon(
                glyph,
                if (title == null) center else start + 10f,
                area.y + area.height / 2,
                21f,
                foreground
            )
            if (title != null) drawLabel(title, area.copy(x = start + gap, width = width), size, foreground, true)
        }
    }

    @Composable
    fun DropdownButton(
        modifier: Modifier = Modifier,
        label: String,
        expanded: Boolean,
        leadingGlyph: String? = null,
        textSize: Int = 14,
        centered: Boolean = false,
        onClick: () -> Unit,
    ) {
        val hover = rememberHoverState()
        val color = MD3Theme.rowSurface(if (expanded || interactive && hover.hovered) 1f else 0f)
        Box(
            modifier = modifier
                .hoverable(hover)
                .background(color, 10.dp),
            events = click(onClick)
        ) {
            if (leadingGlyph != null) {
                Icon(
                    modifier = Modifier
                        .width(46.dp)
                        .fillMaxHeight(),
                    glyph = leadingGlyph,
                    size = 18,
                    color = MD3Theme.TEXT_SECONDARY
                )
            }
            Label(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        if (leadingGlyph != null) 39.dp else 14.dp,
                        0.dp,
                        if (leadingGlyph != null) 36.dp else 38.dp,
                        0.dp
                    ),
                value = label,
                size = textSize,
                centered = centered
            )
            val arrow = if (expanded) IconMapping.KEYBOARD_ARROW_UP else IconMapping.KEYBOARD_ARROW_DOWN
            Icon(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .width(if (leadingGlyph != null) 44.dp else 42.dp)
                    .fillMaxHeight(),
                glyph = arrow,
                size = 16,
                color = MD3Theme.TEXT_SECONDARY
            )
        }
    }

    @Composable
    fun <T> DropdownMenu(
        anchor: LayoutCoordinates,
        items: List<T>,
        selected: T,
        highlighted: T = selected,
        labelOf: (T) -> String,
        onSelect: (T) -> Unit,
    ) {
        BelowAnchor(
            anchor = anchor,
            gap = 6.dp
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height((12 + 40 * items.size).dp)
            ) {
                OutlinedCard(
                    modifier = Modifier.fillMaxSize(),
                    color = MD3Theme.SURFACE_CONTAINER_HIGH,
                    radius = 12,
                    shadowBlur = MD3Theme.POPUP_SHADOW_BLUR / layout.scale,
                    shadowColor = MD3Theme.shadow(MD3Theme.POPUP_SHADOW_ALPHA)
                )
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(6.dp)
                ) {
                    for (item in items) {
                        val isSelected = item == selected
                        val hover = rememberHoverState()
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(40.dp)
                                .hoverable(hover),
                            events = click { onSelect(item) }
                        ) {
                            if (item == highlighted) Fill(
                                modifier = Modifier.fillMaxSize(),
                                color = MD3Theme.withAlpha(MD3Theme.PRIMARY, 28),
                                radius = 8
                            )
                            if (hover.hovered) Fill(
                                modifier = Modifier.fillMaxSize(),
                                color = MD3Theme.withAlpha(MD3Theme.PRIMARY, 18),
                                radius = 8
                            )
                            if (isSelected) Icon(
                                modifier = Modifier
                                    .width(36.dp)
                                    .fillMaxHeight(),
                                glyph = IconMapping.CHECK,
                                size = 16,
                                color = MD3Theme.PRIMARY
                            )
                            Label(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(34.dp, 0.dp, 6.dp, 0.dp),
                                value = labelOf(item),
                                size = 15,
                                color = if (isSelected) MD3Theme.PRIMARY else MD3Theme.TEXT_PRIMARY
                            )
                        }
                    }
                }
            }
        }
    }

    @Composable
    fun Input(modifier: Modifier = Modifier, control: UiTextField, placeholder: String, search: Boolean) {
        val events = if (!interactive) null else Events(
            focusId = control,
            press = { _, _ -> },
            focus = { if (it) control.focus() else control.blur() },
            key = control::keyPressed,
            text = control::insertText,
        )
        val focused = observe { control.isFocused() }
        val hover = rememberHoverState()
        val surface = MD3Theme.filledFieldSurface(focused, if (interactive && hover.hovered) 1f else 0f)
        Box(
            modifier = modifier.hoverable(hover),
            events = events
        ) {
            if (focused) OutlinedCard(
                modifier = Modifier.fillMaxSize(),
                color = surface,
                radius = 10,
                outline = MD3Theme.PRIMARY
            )
            else Fill(
                modifier = Modifier.fillMaxSize(),
                color = surface
            )
            if (search) {
                val tint = if (focused) MD3Theme.PRIMARY else MD3Theme.TEXT_MUTED
                Icon(
                    modifier = Modifier
                        .width(46.dp)
                        .fillMaxHeight(),
                    glyph = IconMapping.SEARCH,
                    size = 19,
                    color = tint
                )
            }
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(if (search) 44.dp else 16.dp, 0.dp, 14.dp, 0.dp)
            ) { box ->
                val font = if (search) 15f else 17f
                val height = text.getHeight(font)
                val y = box.y + (box.height - height) / 2
                val value = control.getText()
                if (value.isEmpty() && !control.isFocused()) {
                    addText(placeholder, box.x, y, font, MD3Theme.TEXT_MUTED)
                } else {
                    val caret = text.getWidth(value.take(control.safeCursor()), font)
                    val x = box.x - (caret + 2f - box.width).coerceAtLeast(0f)
                    addText(value, x, y, font, MD3Theme.TEXT_PRIMARY)
                    if (control.isFocused()) addRect(x + caret, y, 1.5f, height, MD3Theme.PRIMARY)
                }
            }
        }
    }

    @Composable
    fun Identity(
        modifier: Modifier = Modifier,
        account: Account,
        head: Int,
        trailing: Int,
        selected: Boolean = false,
        footer: (@Composable () -> Unit)? = null
    ) {
        val title = if (selected) MD3Theme.ON_PRIMARY_CONTAINER else MD3Theme.TEXT_PRIMARY
        val subtitle = if (selected) MD3Theme.withAlpha(title, 210) else MD3Theme.TEXT_SECONDARY
        Row(
            modifier = modifier.padding(16.dp, 0.dp, trailing.dp, 0.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Image(modifier = Modifier.size(head.dp)) {
                Render2DTexture.LuminRef(account.cache.getHeadTexture())
            }
            if (footer == null) Box(
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp)
            ) {
                Label(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(26.dp),
                    value = account.username,
                    size = 18,
                    color = title
                )
                Label(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(26.dp)
                        .offset(y = 25.dp),
                    value = account.type.label(),
                    size = 14,
                    color = subtitle
                )
            }
            else Column(
                modifier = Modifier
                    .weight(1f)
                    .height(68.dp),
                verticalArrangement = Arrangement.Center
            ) {
                Label(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(24.dp),
                    value = account.username,
                    size = 18,
                    color = title
                )
                Label(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(19.dp),
                    value = account.type.label(),
                    size = 13,
                    color = subtitle
                )
                footer()
            }
        }
    }

    companion object {
        val LOGO = ResourceLocationUtils.getIdentifier("textures/accounts/epsilon.png")
        private val MICROSOFT_COLORS = arrayOf(Color(0xFF7959), Color(0xA4DA5F), Color(0x5BC8FF), Color(0xFFD050))
    }
}
