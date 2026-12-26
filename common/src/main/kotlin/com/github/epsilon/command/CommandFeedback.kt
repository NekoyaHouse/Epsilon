package com.github.epsilon.command

import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.kernel.client.ChatUtils
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.managers.HudElementManager
import com.github.epsilon.managers.ModuleManager
import com.github.epsilon.modules.Module
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.ChatFormatting
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent
import net.minecraft.network.chat.MutableComponent
import java.util.*

object CommandFeedback {

    /**
     * 测试环境可注入输出捕获回调；默认直接发送到游戏聊天栏。
     */
    internal var outputSink: ((Component) -> Unit)? = null

    private fun dispatch(message: Component) {
        val sink = outputSink
        if (sink != null) {
            sink(message)
        } else {
            ChatUtils.sendMessage(message)
        }
    }

    fun sendInfo(command: Command?, message: Component) {
        dispatch(buildMessage(command, message))
    }

    fun sendInfo(command: Command?, message: String) {
        sendInfo(command, Component.literal(message).withStyle(ChatFormatting.WHITE))
    }

    fun sendWarn(command: Command?, message: Component) {
        dispatch(buildMessage(command, message))
    }

    fun sendWarn(command: Command?, message: String) {
        sendWarn(command, Component.literal(message).withStyle(ChatFormatting.YELLOW))
    }

    fun sendError(command: Command?, message: Component) {
        dispatch(buildMessage(command, message))
    }

    fun sendError(command: Command?, message: String) {
        sendError(command, Component.literal(message).withStyle(ChatFormatting.RED))
    }

    fun buildMessage(command: Command?, body: Component): MutableComponent {
        val root = Component.empty()
        if (command != null) {
            root.append(commandSourceTag(command))
        }
        root.append(body)
        return root
    }

    fun commandSourceTag(command: Command): MutableComponent {
        val tooltip = Component.empty()
        val description = command.resolvedDescription
        if (description.isNotBlank()) {
            tooltip.append(Component.literal(description).withStyle(ChatFormatting.WHITE))
        }
        if (command.usage.isNotBlank()) {
            if (tooltip.string.isNotEmpty()) tooltip.append(Component.literal("\n"))
            tooltip.append(
                Component.literal("${EpsilonTranslations.Command.HELP_USAGE.getTranslatedName()}: ")
                    .withStyle(ChatFormatting.GRAY)
            )
            tooltip.append(
                Component.literal("${CommandHandler.prefix}${command.usage}")
                    .withStyle(ChatFormatting.AQUA)
            )
        }
        if (command.aliases.isNotEmpty()) {
            if (tooltip.string.isNotEmpty()) tooltip.append(Component.literal("\n"))
            tooltip.append(
                Component.literal("${EpsilonTranslations.Command.HELP_ALIASES.getTranslatedName()}: ")
                    .withStyle(ChatFormatting.GRAY)
            )
            tooltip.append(
                Component.literal(command.aliases.joinToString(", "))
                    .withStyle(ChatFormatting.AQUA)
            )
        }

        val displayName = command.name.replaceFirstChar { it.titlecase(Locale.ROOT) }
        return Component.literal("$displayName ")
            .withStyle { style ->
                style.withColor(ChatFormatting.GRAY)
                    .withItalic(true)
                    .withHoverEvent(HoverEvent.ShowText(tooltip))
                    .withClickEvent(ClickEvent.SuggestCommand("${CommandHandler.prefix}${command.name} help"))
            }
    }

    fun suggestable(
        text: String,
        command: String,
        color: ChatFormatting = ChatFormatting.AQUA,
        hoverText: String? = null,
    ): MutableComponent {
        return Component.literal(text).withStyle { style ->
            var next = style.withColor(color)
                .withClickEvent(ClickEvent.SuggestCommand(command))
            if (!hoverText.isNullOrBlank()) {
                next = next.withHoverEvent(HoverEvent.ShowText(Component.literal(hoverText)))
            }
            next
        }
    }

    fun <T> MutableComponent.appendJoined(
        elements: Collection<T>,
        separator: Component = Component.literal(", ").withStyle(ChatFormatting.GRAY),
        formatter: (T) -> Component,
    ): MutableComponent {
        elements.forEachIndexed { index, element ->
            if (index != 0) {
                append(separator.copy())
            }
            append(formatter(element))
        }
        return this
    }

    /**
     * 将模块或设置名称转换为命令中无需引号即可输入的标识符（移除空白字符）。
     */
    fun String.toCommandName(): String = filterNot { it.isWhitespace() }

    /**
     * 移除空白与下划线后的规范化名称，用于宽松匹配模块和设置。
     */
    fun String.toCompactKey(): String =
        lowercase(Locale.ROOT).replace(" ", "").replace("_", "").replace("-", "")

    fun allConfigurableModules(): List<Module> {
        val result = ArrayList<Module>()
        result.addAll(ModuleManager.getModules())
        result.addAll(HudElementManager.getElements())
        return result
    }

    fun findModule(query: String, includeHud: Boolean = false): Module? {
        val candidates = if (includeHud) allConfigurableModules() else ModuleManager.getModules()
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return null
        val compact = trimmed.toCompactKey()
        return candidates.find { it.name.equals(trimmed, ignoreCase = true) }
            ?: candidates.find { it.name.toCommandName().equals(trimmed, ignoreCase = true) }
            ?: candidates.find { it.name.toCompactKey() == compact }
    }

    fun String.findSimilarStrings(words: Collection<String>, threshold: Int = 3, limit: Int = 5): List<String> {
        val target = lowercase(Locale.ROOT)
        return words
            .map { it to it.lowercase(Locale.ROOT).levenshteinDistance(target) }
            .filter { (_, distance) -> distance <= threshold }
            .sortedBy { (_, distance) -> distance }
            .take(limit)
            .map { (word, _) -> word }
    }

    fun CharSequence.levenshteinDistance(rhs: CharSequence): Int {
        if (this == rhs) return 0
        if (isEmpty()) return rhs.length
        if (rhs.isEmpty()) return length

        val len0 = length + 1
        val len1 = rhs.length + 1
        var cost = IntArray(len0) { it }
        var newCost = IntArray(len0)

        for (i in 1..<len1) {
            newCost[0] = i
            for (j in 1..<len0) {
                val match = if (this[j - 1] == rhs[i - 1]) 0 else 1
                val costReplace = cost[j - 1] + match
                val costInsert = cost[j] + 1
                val costDelete = newCost[j - 1] + 1
                newCost[j] = minOf(costInsert, costDelete, costReplace)
            }
            val swap = cost
            cost = newCost
            newCost = swap
        }
        return cost[len0 - 1]
    }
}

object CommandKeybindParser {

    private val KEY_ALIASES = mapOf(
        "lshift" to "left.shift",
        "rshift" to "right.shift",
        "lctrl" to "left.control",
        "rctrl" to "right.control",
        "lcontrol" to "left.control",
        "rcontrol" to "right.control",
        "lalt" to "left.alt",
        "ralt" to "right.alt",
        "lsuper" to "left.win",
        "rsuper" to "right.win",
        "esc" to "escape",
        "del" to "delete",
        "ins" to "insert",
        "pgup" to "page.up",
        "pgdn" to "page.down",
        "caps" to "caps.lock",
        "return" to "enter",
    )

    private val MOUSE_ALIASES = mapOf(
        "mouse1" to InputConstants.MOUSE_BUTTON_LEFT,
        "mouse.left" to InputConstants.MOUSE_BUTTON_LEFT,
        "lmb" to InputConstants.MOUSE_BUTTON_LEFT,
        "mouse2" to InputConstants.MOUSE_BUTTON_MIDDLE,
        "mouse.middle" to InputConstants.MOUSE_BUTTON_MIDDLE,
        "mmb" to InputConstants.MOUSE_BUTTON_MIDDLE,
        "mouse3" to InputConstants.MOUSE_BUTTON_RIGHT,
        "mouse.right" to InputConstants.MOUSE_BUTTON_RIGHT,
        "rmb" to InputConstants.MOUSE_BUTTON_RIGHT,
        "mouse4" to InputConstants.MOUSE_BUTTON_4,
        "mouse5" to InputConstants.MOUSE_BUTTON_5,
        "mouse6" to InputConstants.MOUSE_BUTTON_6,
        "mouse7" to InputConstants.MOUSE_BUTTON_7,
        "mouse8" to InputConstants.MOUSE_BUTTON_8,
    )

    val commonSuggestions: List<String> = listOf(
        "none",
        "a", "b", "c", "d", "e", "f", "g", "h", "i", "j", "k", "l", "m",
        "n", "o", "p", "q", "r", "s", "t", "u", "v", "w", "x", "y", "z",
        "0", "1", "2", "3", "4", "5", "6", "7", "8", "9",
        "f1", "f2", "f3", "f4", "f5", "f6", "f7", "f8", "f9", "f10", "f11", "f12",
        "lshift", "rshift", "lctrl", "rctrl", "lalt", "ralt",
        "space", "tab", "enter", "backspace", "insert", "delete", "home", "end",
        "mouse1", "mouse2", "mouse3", "mouse4", "mouse5",
    )

    /**
     * 解析键位名称为 Epsilon 键位编码；无法识别时返回 null。
     */
    fun parse(raw: String): Int? {
        val token = raw.trim().lowercase(Locale.ROOT)
        if (token.isEmpty()) return null
        if (token == "none" || token == "clear" || token == "unbind") {
            return KeybindUtils.NONE
        }

        val normalizedMouse = token.replace('_', '.').replace('-', '.')
        MOUSE_ALIASES[normalizedMouse]?.let { button ->
            return KeybindUtils.encodeMouseButton(button)
        }
        if (normalizedMouse.startsWith("key.mouse.")) {
            val suffix = normalizedMouse.removePrefix("key.mouse.")
            MOUSE_ALIASES["mouse.$suffix"]?.let { button ->
                return KeybindUtils.encodeMouseButton(button)
            }
            suffix.toIntOrNull()?.takeIf { it in InputConstants.MOUSE_BUTTON_LEFT..InputConstants.MOUSE_BUTTON_8 }
                ?.let {
                    return KeybindUtils.encodeMouseButton(it)
                }
        }

        val canonical = when {
            token.startsWith("key.keyboard.") -> token
            else -> {
                val mapped = KEY_ALIASES[token] ?: token.replace('_', '.').replace('-', '.')
                "key.keyboard.$mapped"
            }
        }

        val keySuffix = canonical.removePrefix("key.keyboard.")
        if (keySuffix.length > 1 && keySuffix.toIntOrNull() != null) {
            return null
        }

        return runCatching {
            val key = InputConstants.getKey(canonical)
            if (key == InputConstants.UNKNOWN || key.value <= 0) null else key.value
        }.getOrNull()
    }

}
