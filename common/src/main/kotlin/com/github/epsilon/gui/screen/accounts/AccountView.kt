package com.github.epsilon.gui.screen.accounts

import androidx.compose.runtime.Composable
import com.github.epsilon.accounts.Account
import com.github.epsilon.accounts.AccountType
import com.github.epsilon.assets.i18n.EpsilonTranslations.Gui
import com.github.epsilon.assets.resources.ResourceLocationUtils
import com.github.epsilon.graphics.render2d.Render2DTexture
import com.github.epsilon.graphics.render2d.TextMetrics
import com.github.epsilon.graphics.text.IconChars
import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.gui.dropdown.dropdownOutline
import com.github.epsilon.gui.lib.UiRect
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
            DESTRUCTIVE -> MD3Theme.INVERSE_ON_SURFACE
        }
}

internal fun UiRect.bounds() = Bounds(x, y, width, height)

internal class AccountView(val layout: AccountLayout, val host: ComposeScene, val interactive: Boolean) {
    val s = layout.scale
    private val text = TextMetrics()

    fun hovered(r: UiRect) = interactive && host.pointer in r.bounds()

    fun click(action: () -> Unit) = if (interactive) Events(press = { _, _ -> action() }) else null

    @Composable
    fun fill(r: UiRect, color: Color, radius: Int = 10) {
        Element(r.bounds(), paint = { fill(it, color, radius * s) })
    }

    @Composable
    fun outlinedCard(
        r: UiRect, color: Color, radius: Int, outline: Color = MD3Theme.OUTLINE_SOFT,
        shadowBlur: Float = 0f, shadowColor: Color = MD3Theme.SHADOW,
    ) {
        // 外沿与父级裁剪使用相同的像素边界，描边沿填充轮廓向内绘制。
        val area = r.bounds().alignToPixels(layout.pixelScale)
        val corner = radius * s
        Element(area.inset(-shadowBlur), paint = {
            // Lumin 只绘制轮廓外的阴影，偏移轮廓会在下边缘留下空带。
            if (shadowBlur > 0f) {
                addShadow(area.x, area.y, area.width, area.height, corner, shadowBlur, shadowColor)
            }
            fill(area, color, corner)
            dropdownOutline(area, corner, 1.3f * s, outline)
        })
    }

    @Composable
    fun label(value: String, r: UiRect, size: Int, color: Color = MD3Theme.TEXT_PRIMARY, centered: Boolean = false) {
        val font = size * s
        val width = text.getWidth(value, font)
        val actual = if (width > r.width) font * r.width / width else font
        val x = if (centered) r.centerX() - text.getWidth(value, actual) / 2 else r.x
        Element(r.bounds(), paint = {
            addText(value, x, r.centerY() - text.getHeight(actual) / 2, actual, color)
        })
    }

    @Composable
    fun icon(glyph: String, x: Float, y: Float, size: Int, color: Color = MD3Theme.TEXT_PRIMARY) {
        val font = StaticFontLoader.ICONS
        val fontSize = size * s
        val halfWidth = text.getWidth(glyph, fontSize, font) / 2
        val halfHeight = text.getHeight(fontSize, font) / 2
        val left = x - halfWidth
        val top = y - halfHeight
        if (glyph != IconChars.MICROSOFT) {
            Element(Bounds(left - s, top - s, 2 * (halfWidth + s), 2 * (halfHeight + s)), paint = {
                addText(glyph, left, top, fontSize, color, font)
            })
            return
        }
        for ([i, tint] in MICROSOFT_COLORS.withIndex()) {
            val clipX = if (i % 2 == 0) left else x
            val clipY = if (i < 2) top else y
            Element(Bounds(clipX, clipY, halfWidth, halfHeight), paint = {
                addText(glyph, left, top, fontSize, tint, font)
            })
        }
    }

    @Composable
    fun button(
        r: UiRect, style: AccountButton, title: String? = null, glyph: String? = null,
        size: Int = 16, enabled: Boolean = true, action: () -> Unit,
    ) {
        val foreground = if (enabled) style.content else MD3Theme.TEXT_MUTED
        val background = if (enabled) style.container else MD3Theme.SURFACE_CONTAINER_HIGH
        if (background != null) fill(r, background)
        if (enabled && hovered(r)) fill(r, MD3Theme.withAlpha(foreground, 24))
        if (enabled) Element(r.bounds(), click(action))
        val gap = if (glyph != null && title != null) 30 * s else 0f
        val width = if (title == null) 0f else minOf(text.getWidth(title, size * s), r.width - gap - 16 * s)
        val start = r.centerX() - (gap + width) / 2
        if (glyph != null) icon(glyph, if (title == null) r.centerX() else start + 10 * s, r.centerY(), 21, foreground)
        if (title != null) label(title, UiRect(start + gap, r.y, width, r.height), size, foreground, true)
    }

    @Composable
    fun input(control: UiTextField, r: UiRect, placeholder: String, search: Boolean) {
        val events = if (!interactive) null else Events(
            focusId = control,
            press = { _, _ -> },
            focus = { if (it) control.focus() else control.blur() },
            key = control::keyPressed,
            text = control::insertText,
        )
        val focused = observe { control.isFocused() }
        val hover = if (hovered(r)) 1f else 0f
        fill(r, MD3Theme.filledFieldSurface(focused, hover))
        if (focused) {
            Element(r.bounds().inset(-1f), paint = {
                fill(it, MD3Theme.withAlpha(MD3Theme.PRIMARY, 48), 10 * s + 1f)
            })
        }
        Element(r.bounds(), events) {
            if (search) {
                val tint = if (focused) MD3Theme.PRIMARY else MD3Theme.TEXT_MUTED
                icon(IconChars.SEARCH, r.x + 23 * s, r.centerY(), 19, tint)
            }
            val left = (if (search) 44 else 16) * s
            Element(Bounds(r.x + left, r.y, r.width - left - 14 * s, r.height), paint = { box ->
                val font = (if (search) 15 else 17) * s
                val height = text.getHeight(font)
                val y = r.centerY() - height / 2
                val value = control.getText()
                if (value.isEmpty() && !control.isFocused()) {
                    addText(placeholder, box.x, y, font, MD3Theme.TEXT_MUTED)
                } else {
                    val caret = text.getWidth(value.take(control.safeCursor()), font)
                    val x = box.x - (caret + 2 * s - box.width).coerceAtLeast(0f)
                    addText(value, x, y, font, MD3Theme.TEXT_PRIMARY)
                    if (control.isFocused()) addRect(x + caret, y, 1.5f * s, height, MD3Theme.PRIMARY)
                }
            })
        }
    }

    @Composable
    fun identity(account: Account<*>, r: UiRect, trailing: Int, selected: Boolean = false) {
        val head = r.height - 32 * s
        Element(r.bounds(), paint = {
            addTexture(
                Render2DTexture.LuminRef(account.cache.getHeadTexture()), r.x + 16 * s, r.y + 16 * s,
                head, head, 0f, 0f, 1f, 1f, Color.WHITE
            )
        })
        val x = r.x + head + 34 * s
        val name = UiRect(x, r.centerY() - 25 * s, r.right() - x - trailing * s, 26 * s)
        val title = if (selected) MD3Theme.ON_PRIMARY_CONTAINER else MD3Theme.TEXT_PRIMARY
        val subtitle = if (selected) MD3Theme.withAlpha(title, 210) else MD3Theme.TEXT_SECONDARY
        label(account.username, name, 18, title)
        label(account.type.label(), name.translate(0f, 25 * s), 14, subtitle)
    }

    companion object {
        val LOGO = ResourceLocationUtils.getIdentifier("textures/accounts/epsilon.png")
        private val MICROSOFT_COLORS = arrayOf(Color(0xFF7959), Color(0xA4DA5F), Color(0x5BC8FF), Color(0xFFD050))
    }
}
