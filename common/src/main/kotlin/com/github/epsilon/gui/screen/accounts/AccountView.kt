package com.github.epsilon.gui.screen.accounts

import com.github.epsilon.accounts.Account
import com.github.epsilon.accounts.AccountType
import com.github.epsilon.assets.i18n.EpsilonTranslations.Gui
import com.github.epsilon.assets.resources.ResourceLocationUtils
import com.github.epsilon.graphics.renderers.TextRenderer
import com.github.epsilon.graphics.text.IconChars
import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.gui.lib.*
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

internal class AccountView(
    val tree: UiTree.Scope, val layout: AccountLayout, val text: TextRenderer,
    val mouseX: Double, val mouseY: Double, val interactive: Boolean,
) {
    val s = layout.scale
    val ui = tree.asUiScope(text)

    fun hovered(r: UiRect) = interactive && r.contains(mouseX, mouseY)

    fun fill(r: UiRect, color: Color, radius: Int = 10) {
        tree.roundRect(r.x, r.y, r.width, r.height, radius * s, color)
    }

    fun outline(r: UiRect, color: Color, radius: Int = 10) {
        tree.outline(r.x, r.y, r.width, r.height, radius * s, 1.3f * s, color)
    }

    fun label(value: String, r: UiRect, size: Int, color: Color = MD3Theme.TEXT_PRIMARY, centered: Boolean = false) {
        val font = size * s
        val width = text.getWidth(value, font)
        val actual = if (width > r.width) font * r.width / width else font
        val x = if (centered) r.centerX() - text.getWidth(value, actual) / 2 else r.x
        tree.text(value, x, r.centerY() - text.getHeight(actual) / 2, actual, color)
    }

    fun icon(glyph: String, x: Float, y: Float, size: Int, color: Color = MD3Theme.TEXT_PRIMARY) {
        val font = StaticFontLoader.ICONS
        val fontSize = size * s
        val halfWidth = text.getWidth(glyph, fontSize, font) / 2
        val halfHeight = text.getHeight(fontSize, font) / 2
        val left = x - halfWidth
        val top = y - halfHeight
        if (glyph != IconChars.MICROSOFT) {
            tree.text(glyph, left, top, fontSize, color, font)
            return
        }
        for ([i, tint] in MICROSOFT_COLORS.withIndex()) {
            val clipX = if (i % 2 == 0) left else x
            val clipY = if (i < 2) top else y
            tree.scissor(clipX, clipY, halfWidth, halfHeight) {
                it.text(glyph, left, top, fontSize, tint, font)
            }
        }
    }

    fun button(
        key: Any, r: UiRect, style: AccountButton, title: String? = null, glyph: String? = null,
        size: Int = 16, enabled: Boolean = true, action: () -> Unit,
    ) {
        val foreground = if (enabled) style.content else MD3Theme.TEXT_MUTED
        val background = if (enabled) style.container else MD3Theme.SURFACE_CONTAINER_HIGH
        if (background != null) fill(r, background)
        if (enabled && hovered(r)) fill(r, MD3Theme.withAlpha(foreground, 24))
        ui.Interaction(key, r, interactive && enabled) {
            onClick { action(); true }
        }
        val gap = if (glyph != null && title != null) 30 * s else 0f
        val width = if (title == null) 0f else minOf(text.getWidth(title, size * s), r.width - gap - 16 * s)
        val start = r.centerX() - (gap + width) / 2
        if (glyph != null) icon(glyph, if (title == null) r.centerX() else start + 10 * s, r.centerY(), 21, foreground)
        if (title != null) label(title, UiRect(start + gap, r.y, width, r.height), size, foreground, true)
    }

    fun input(control: UiTextField, r: UiRect, placeholder: String, search: Boolean) {
        if (interactive) {
            ui.InputRegion(
                control, r, onPress = { _, _ -> control.focus(); true },
                onKey = control::keyPressed, onText = control::charTyped, onBlur = control::blur, autoFocus = !search,
            )
        }
        if (search) control.leadingIcon(IconChars.SEARCH, 19 * s)
        control.buildUi(ui, r, mouseX, mouseY, text, placeholder, (if (search) 15 else 17) * s)
    }

    fun identity(account: Account<*>, r: UiRect, trailing: Int, selected: Boolean = false) {
        val head = r.height - 32 * s
        tree.texture(
            account.cache.getHeadTexture(),
            r.x + 16 * s,
            r.y + 16 * s,
            head,
            head,
            0f,
            0f,
            1f,
            1f,
            Color.WHITE
        )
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
