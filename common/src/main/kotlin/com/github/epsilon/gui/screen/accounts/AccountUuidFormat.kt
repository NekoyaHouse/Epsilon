package com.github.epsilon.gui.screen.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.accounts.Account
import com.github.epsilon.accounts.AccountType
import com.github.epsilon.assets.i18n.EpsilonTranslations.Gui
import com.github.epsilon.assets.i18n.TranslateComponent
import com.github.epsilon.graphics.text.IconMapping
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.theme.MD3Theme
import net.minecraft.core.UUIDUtil

internal enum class UuidFormat(private val label: TranslateComponent) {

    HYPHENATED(Gui.ACCOUNTS_UUID_HYPHENATED),
    HEXADECIMAL(Gui.ACCOUNTS_UUID_HEXADECIMAL),
    INT_ARRAY(Gui.ACCOUNTS_UUID_INT_ARRAY);

    fun getLabel(): String = label.getTranslatedName()

    fun format(raw: String): String {
        val hex = raw.replace("-", "").lowercase()
        if (hex.length != 32 || hex.any { it !in '0'..'9' && it !in 'a'..'f' }) return raw
        return when (this) {
            HYPHENATED -> buildString(36) {
                append(hex, 0, 8).append('-')
                append(hex, 8, 12).append('-')
                append(hex, 12, 16).append('-')
                append(hex, 16, 20).append('-')
                append(hex, 20, 32)
            }

            HEXADECIMAL -> hex

            INT_ARRAY -> "[I;" + buildList {
                for (i in 0 until 4) {
                    add(hex.substring(i * 8, i * 8 + 8).toLong(16).toInt().toString())
                }
            }.joinToString(",") + "]"
        }
    }
}

internal fun Account<*>.rawUuid(): String {
    val cached = cache.uuid
    if (cached.isNotBlank()) return cached
    if (type == AccountType.Cracked) return UUIDUtil.createOfflinePlayerUUID(username).toString()
    return ""
}

internal fun Account<*>.uuidDisplay(format: UuidFormat): String {
    val raw = rawUuid()
    return if (raw.isEmpty()) "" else format.format(raw)
}

@Composable
internal fun AccountView.DrawUuidFormatButton(
    modifier: Modifier = Modifier,
    format: UuidFormat,
    expanded: Boolean,
    open: () -> Unit
) {
    val hover = rememberHoverState()
    val color = MD3Theme.rowSurface(if (expanded || interactive && hover.hovered) 1f else 0f)
    Box(
        modifier = modifier
            .hoverable(hover)
            .background(color, 10.dp),
        events = click(open)
    ) {
        Label(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp, 0.dp, 38.dp, 0.dp),
            value = format.getLabel(),
            size = 14
        )
        val arrow = if (expanded) IconMapping.KEYBOARD_ARROW_UP else IconMapping.KEYBOARD_ARROW_DOWN
        Icon(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .width(42.dp)
                .fillMaxHeight(),
            glyph = arrow,
            size = 16,
            color = MD3Theme.TEXT_SECONDARY
        )
    }
}

@Composable
internal fun AccountView.UuidMenu(controller: AccountController) {
    val formats = UuidFormat.entries
    BelowAnchor(
        anchor = layout.uuidFormatAnchor,
        gap = 6.dp
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height((12 + 40 * formats.size).dp)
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
                    .padding(6.dp),
                verticalArrangement = Arrangement.Top
            ) {
                for (format in formats) {
                    val selected = format == controller.uuidFormat
                    val hover = rememberHoverState()
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(40.dp)
                            .hoverable(hover),
                        events = click { controller.selectUuidFormat(format) }
                    ) {
                        if (selected) Fill(
                            modifier = Modifier.fillMaxSize(),
                            color = MD3Theme.withAlpha(MD3Theme.PRIMARY, 28),
                            radius = 8
                        )
                        if (hover.hovered) Fill(
                            modifier = Modifier.fillMaxSize(),
                            color = MD3Theme.withAlpha(MD3Theme.PRIMARY, 18),
                            radius = 8
                        )
                        if (selected) Icon(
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
                            value = format.getLabel(),
                            size = 15,
                            color = if (selected) MD3Theme.PRIMARY else MD3Theme.TEXT_PRIMARY
                        )
                    }
                }
            }
        }
    }
}
