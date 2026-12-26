package com.github.epsilon.command

import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.assets.i18n.TranslateComponent
import com.github.epsilon.command.brigadier.CommandBuilder
import com.github.epsilon.command.brigadier.argument.literal
import com.github.epsilon.command.brigadier.execute
import com.github.epsilon.command.brigadier.required
import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import net.minecraft.ChatFormatting
import net.minecraft.commands.suggestions.SuggestionContext
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent
import net.minecraft.network.chat.MutableComponent

abstract class Command(
    val name: String,
    val aliases: Set<String> = emptySet(),
    val usage: String = name,
    val description: String = "",
    val descriptionKey: TranslateComponent? = null,
    val examples: List<String> = emptyList(),
) {
    val resolvedDescription: String
        get() = descriptionKey?.getTranslatedName()?.takeIf { it.isNotBlank() } ?: description

    fun register(dispatcher: CommandDispatcher<SuggestionContext>) {
        val literals = linkedSetOf(name.lowercase()) + aliases.map { it.lowercase() }
        for (literalName in literals) {
            LiteralArgumentBuilder.literal<SuggestionContext>(literalName).apply {
                create()
                appendHelpSubcommand()
                dispatcher.register(this)
            }
        }
    }

    abstract fun CommandBuilder.create()

    fun buildHelpComponent(): MutableComponent {
        val prefix = CommandHandler.prefix
        val result = Component.empty()
        result.append(
            Component.literal("${EpsilonTranslations.Command.HELP_TITLE.getTranslatedName()}\n")
                .withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD)
        )
        result.append(
            Component.literal("${EpsilonTranslations.Command.HELP_USAGE.getTranslatedName()}: ")
                .withStyle(ChatFormatting.AQUA)
        )
        result.append(
            Component.literal("$prefix$usage\n")
                .withStyle(ChatFormatting.WHITE)
        )
        if (aliases.isNotEmpty()) {
            result.append(
                Component.literal("${EpsilonTranslations.Command.HELP_ALIASES.getTranslatedName()}: ")
                    .withStyle(ChatFormatting.AQUA)
            )
            result.append(
                Component.literal("${aliases.joinToString(", ")}\n")
                    .withStyle(ChatFormatting.GRAY)
            )
        }
        result.append(
            Component.literal("${EpsilonTranslations.Command.HELP_DESCRIPTION.getTranslatedName()}: ")
                .withStyle(ChatFormatting.AQUA)
        )
        result.append(
            Component.literal(resolvedDescription)
                .withStyle(ChatFormatting.WHITE)
        )

        if (examples.isNotEmpty()) {
            result.append(
                Component.literal("\n${EpsilonTranslations.Command.HELP_EXAMPLES.getTranslatedName()}:\n")
                    .withStyle(ChatFormatting.AQUA)
            )
            val hoverHint = EpsilonTranslations.Command.HELP_CLICK_EXAMPLE.getTranslatedName()
            examples.forEachIndexed { index, example ->
                val fullCommand = "$prefix$example"
                result.append(
                    Component.literal("  $fullCommand").withStyle { style ->
                        style.withColor(ChatFormatting.GRAY)
                            .withHoverEvent(HoverEvent.ShowText(Component.literal(hoverHint)))
                            .withClickEvent(ClickEvent.SuggestCommand(fullCommand))
                    }
                )
                if (index != examples.lastIndex) {
                    result.append(Component.literal("\n"))
                }
            }
        }
        return result
    }

    protected fun info(message: String) = CommandFeedback.sendInfo(this, message)

    protected fun info(message: Component) = CommandFeedback.sendInfo(this, message)

    protected fun warn(message: String) = CommandFeedback.sendWarn(this, message)

    protected fun warn(message: Component) = CommandFeedback.sendWarn(this, message)

    protected fun error(message: String) = CommandFeedback.sendError(this, message)

    protected fun error(message: Component) = CommandFeedback.sendError(this, message)

    private fun CommandBuilder.appendHelpSubcommand() {
        required(literal("help")) {
            execute {
                info(buildHelpComponent())
            }
        }
    }
}
