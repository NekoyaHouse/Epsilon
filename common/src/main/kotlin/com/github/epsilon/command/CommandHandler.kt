package com.github.epsilon.command

import com.github.epsilon.Constants
import com.github.epsilon.command.brigadier.CommandException
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.kernel.jvm.runSafe
import com.github.epsilon.mixins.SuggestionBoxInvoker
import com.github.epsilon.modules.impl.ClientSetting
import com.mojang.blaze3d.platform.InputConstants
import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.StringReader
import com.mojang.brigadier.exceptions.CommandSyntaxException
import net.minecraft.ChatFormatting
import net.minecraft.client.input.KeyEvent
import net.minecraft.commands.SuggestionBox
import net.minecraft.commands.suggestions.SuggestionContext
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import org.lwjgl.sdl.SDLKeyboard
import org.lwjgl.sdl.SDLKeycode
import java.awt.Color
import kotlin.math.max
import kotlin.math.min

object CommandHandler {

    const val DEFAULT_PREFIX: Char = '.'
    private const val ERROR_PADDING = 10

    // 允许单个非字母数字的可打印 ASCII 符号作为命令前缀，排除 '/' 以免覆盖原版服务端命令。
    val PREFIX_PATTERN: Regex = Regex("^[!\"#$%&'()*+,\\-.:;<=>?@\\[\\\\\\]^_`{|}~]$")

    @Volatile
    var dispatcher: CommandDispatcher<SuggestionContext> = CommandDispatcher()
        private set

    @Volatile
    private var cachedSuggestionBox: SuggestionBox? = null

    @Volatile
    private var pendingPrefixChatOpen: Boolean = false

    val suggestionBox: SuggestionBox
        get() = cachedSuggestionBox ?: SuggestionBoxInvoker.create(dispatcher).also {
            cachedSuggestionBox = it
        }

    val prefix: Char
        get() = normalizePrefix(ClientSetting.commandPrefix) ?: DEFAULT_PREFIX

    /**
     * 聊天栏进入 Epsilon 命令模式时输入框描边使用的主题强调色。
     */
    val inputOutlineColor: Color
        get() = MD3Theme.PRIMARY

    val inputOutlineArgb: Int
        get() = inputOutlineColor.rgb

    fun normalizePrefix(raw: String?): Char? {
        val trimmed = raw?.trim() ?: return null
        if (!PREFIX_PATTERN.matches(trimmed)) return null
        return trimmed.first()
    }

    fun resetDispatcher() {
        dispatcher = CommandDispatcher()
        cachedSuggestionBox = null
    }

    fun isCommand(message: String): Boolean {
        val reader = StringReader(message)
        if (!reader.canRead()) return false
        val first = reader.peek()
        return first == prefix || first == '/'
    }

    fun isClientCommand(message: String): Boolean {
        val reader = StringReader(message)
        return reader.canRead() && reader.peek() == prefix
    }

    fun matchesPrefixKey(action: Int, event: KeyEvent): Boolean {
        if (action != InputConstants.PRESS || event.repeat()) return false
        if (event.hasControlDown() || event.hasAltDown() || (event.modifiers() and InputConstants.MOD_SUPER) != 0) {
            return false
        }

        val currentPrefix = prefix
        val keycode = event.keycode()
        if (keycode == currentPrefix.code) {
            return true
        }

        if (keypadSymbolFor(keycode) == currentPrefix) {
            return true
        }

        if (event.hasShiftDown() && event.key() > 0) {
            val unshifted = SDLKeyboard.SDL_GetKeyFromScancode(event.key(), 0.toShort(), false)
            if (unshifted == currentPrefix.code) {
                return true
            }
        }

        return false
    }

    fun onGameKeyPress(action: Int, event: KeyEvent): Boolean {
        if (!matchesPrefixKey(action, event)) return false
        pendingPrefixChatOpen = true
        return true
    }

    fun consumePendingPrefixChat(): String? {
        if (!pendingPrefixChatOpen) return null
        pendingPrefixChatOpen = false
        return prefix.toString()
    }

    fun clearPendingPrefixChat() {
        pendingPrefixChatOpen = false
    }

    private fun keypadSymbolFor(keycode: Int): Char? = when (keycode) {
        SDLKeycode.SDLK_KP_PERIOD, SDLKeycode.SDLK_KP_DECIMAL -> '.'
        SDLKeycode.SDLK_KP_PLUS -> '+'
        SDLKeycode.SDLK_KP_MINUS -> '-'
        SDLKeycode.SDLK_KP_MULTIPLY -> '*'
        SDLKeycode.SDLK_KP_EQUALS -> '='
        SDLKeycode.SDLK_KP_COMMA -> ','
        else -> null
    }

    /**
     * 在游戏内聊天栏拦截到客户端命令后执行，并负责写入历史与反馈错误。
     */
    fun executeCommand(command: String, addToHistory: Boolean = true): Boolean {
        if (!isClientCommand(command)) return false
        val isolated = command.drop(1)
        if (isolated.isBlank()) return false

        val executed = runSafe {
            if (addToHistory) {
                mc.gui.hud.chat.addRecentChat(command)
            }
            val reader = StringReader(isolated)
            val source = connection.getSuggestionsProvider()
            try {
                val parseResults = suggestionBox.parse(reader, source).parseResults()
                dispatcher.execute(parseResults)
                true
            } catch (syntax: CommandSyntaxException) {
                createSyntaxFeedback(syntax, reader)
                false
            } catch (e: CommandException) {
                CommandFeedback.sendError(null, e.info)
                false
            } catch (t: Throwable) {
                Constants.LOGGER.error("Failed to execute client command: {}", command, t)
                CommandFeedback.sendError(null, t.message ?: t.javaClass.simpleName)
                false
            }
        }
        return executed ?: false
    }

    /**
     * 直接通过 Brigadier [dispatcher] 解析并执行不带前缀的命令文本，便于单元测试与编程调用。
     */
    @Throws(CommandSyntaxException::class)
    fun executeRaw(inputWithoutPrefix: String, source: SuggestionContext): Int {
        return dispatcher.execute(StringReader(inputWithoutPrefix), source)
    }

    private fun createSyntaxFeedback(
        syntax: CommandSyntaxException,
        reader: StringReader,
    ) {
        val message = syntax.message ?: return
        CommandFeedback.sendError(null, message)

        val input = syntax.input
        if (input == null || syntax.cursor < 0) {
            return
        }

        val position = min(input.length, syntax.cursor)
        val contextLine = Component.empty().withStyle { style ->
            style.withClickEvent(ClickEvent.SuggestCommand("$prefix${reader.string}"))
        }

        val before = Component.empty().withStyle(ChatFormatting.GRAY)
        if (position > ERROR_PADDING) {
            before.append(Component.literal("..."))
        }
        before.append(Component.literal(input.substring(max(0, position - ERROR_PADDING), position)))
        contextLine.append(before)

        if (position < input.length) {
            contextLine.append(
                Component.literal(input.substring(position))
                    .withStyle(ChatFormatting.RED, ChatFormatting.UNDERLINE)
            )
        }
        contextLine.append(
            Component.translatable("command.context.here")
                .withStyle(ChatFormatting.RED, ChatFormatting.ITALIC)
        )

        CommandFeedback.sendError(null, contextLine)
    }

}
