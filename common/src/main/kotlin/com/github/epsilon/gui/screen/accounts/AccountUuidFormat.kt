package com.github.epsilon.gui.screen.accounts

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.github.epsilon.accounts.Account
import com.github.epsilon.accounts.AccountType
import com.github.epsilon.assets.i18n.EpsilonTranslations.Gui
import com.github.epsilon.assets.i18n.TranslateComponent
import net.minecraft.core.UUIDUtil

internal enum class UuidFormat(private val label: TranslateComponent) {

    HYPHENATED(Gui.ACCOUNTS_UUID_HYPHENATED),
    HEXADECIMAL(Gui.ACCOUNTS_UUID_HEXADECIMAL),
    INT_ARRAY(Gui.ACCOUNTS_UUID_INT_ARRAY);

    fun getLabel(): String = label.getTranslatedName()

    fun format(raw: String): String {
        val hex = Account.normalizeUuid(raw)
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

            INT_ARRAY -> "[I;" + (0 until 4).joinToString(",") { i ->
                hex.substring(i * 8, i * 8 + 8).toLong(16).toInt().toString()
            } + "]"
        }
    }
}

internal fun Account.rawUuid(): String {
    val cached = cache.uuid
    if (cached.isNotBlank()) return cached
    if (type == AccountType.Cracked) return UUIDUtil.createOfflinePlayerUUID(username).toString()
    return ""
}

internal fun Account.uuidDisplay(format: UuidFormat): String {
    val raw = rawUuid()
    return if (raw.isEmpty()) "" else format.format(raw)
}

@Composable
internal fun AccountView.DrawUuidFormatButton(
    modifier: Modifier = Modifier,
    format: UuidFormat,
    expanded: Boolean,
    open: () -> Unit,
) {
    DropdownButton(
        modifier = modifier,
        label = format.getLabel(),
        expanded = expanded,
        textSize = 14,
        onClick = open,
    )
}

@Composable
internal fun AccountView.UuidMenu(controller: AccountController) {
    DropdownMenu(
        anchor = layout.uuidFormatAnchor,
        items = UuidFormat.entries,
        selected = controller.uuidFormat,
        labelOf = UuidFormat::getLabel,
        onSelect = controller::selectUuidFormat,
    )
}
