package com.github.epsilon.command.commands

import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.command.CommandFeedback.appendJoined
import com.github.epsilon.command.CommandFeedback.findSimilarStrings
import com.github.epsilon.command.CommandFeedback.suggestable
import com.github.epsilon.command.CommandHandler
import com.github.epsilon.command.Command
import com.github.epsilon.command.brigadier.CommandBuilder
import com.github.epsilon.command.brigadier.CommandResult.Companion.failure
import com.github.epsilon.command.brigadier.CommandResult.Companion.success
import com.github.epsilon.command.brigadier.argument.value
import com.github.epsilon.command.brigadier.argument.word
import com.github.epsilon.command.brigadier.executeWithResult
import com.github.epsilon.command.brigadier.required
import com.github.epsilon.managers.CommandManager
import net.minecraft.ChatFormatting
import net.minecraft.commands.suggestions.SuggestionContext
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent

object HelpCommand : Command(
    name = "help",
    aliases = setOf("h", "?"),
    usage = "help [command]",
    description = "Lists all available commands or shows detailed help for a specific command",
    descriptionKey = EpsilonTranslations.Command.DESC_HELP,
    examples = listOf("help", "help module", "help config"),
) {
    override fun CommandBuilder.create() {
        executeWithResult {
            val prefix = CommandHandler.prefix
            val commands = CommandManager.getCommands()
            val header = EpsilonTranslations.component(
                EpsilonTranslations.Command.HELP_LIST_HEADER,
                commands.size,
                prefix.toString(),
            ).withStyle(ChatFormatting.WHITE)

            val body = Component.empty().append(header).append(Component.literal("\n"))
            commands.forEachIndexed { index, command ->
                val fullUsage = "$prefix${command.usage}"
                val hover = Component.empty()
                    .append(Component.literal(command.resolvedDescription).withStyle(ChatFormatting.WHITE))
                    .append(Component.literal("\n"))
                    .append(Component.literal(fullUsage).withStyle(ChatFormatting.AQUA))

                body.append(
                    Component.literal("  $prefix${command.name}").withStyle { style ->
                        style.withColor(ChatFormatting.AQUA)
                            .withHoverEvent(HoverEvent.ShowText(hover))
                            .withClickEvent(ClickEvent.SuggestCommand("$prefix${command.name} help"))
                    }
                )
                if (command.resolvedDescription.isNotBlank()) {
                    body.append(Component.literal(" - ").withStyle(ChatFormatting.DARK_GRAY))
                    body.append(Component.literal(command.resolvedDescription).withStyle(ChatFormatting.GRAY))
                }
                if (index != commands.lastIndex) {
                    body.append(Component.literal("\n"))
                }
            }

            info(body)
            success()
        }

        required(word("command")) { commandName ->
            suggests { _, builder ->
                SuggestionContext.suggest(CommandManager.getCommands().map { it.name }, builder)
            }
            executeWithResult {
                val query = commandName().value()
                val command = CommandManager.findCommand(query)
                if (command == null) {
                    val similar = query.findSimilarStrings(CommandManager.getCommands().map { it.name })
                    val errorMsg = EpsilonTranslations.component(
                        EpsilonTranslations.Command.HELP_UNKNOWN_COMMAND,
                        query,
                    ).withStyle(ChatFormatting.RED)
                    if (similar.isNotEmpty()) {
                        errorMsg.append(
                            Component.literal(" ${EpsilonTranslations.Command.DID_YOU_MEAN.getTranslatedName()} ")
                                .withStyle(ChatFormatting.GRAY)
                        )
                        errorMsg.appendJoined(similar) { candidate ->
                            suggestable(
                                candidate,
                                "${CommandHandler.prefix}help $candidate",
                                ChatFormatting.AQUA,
                            )
                        }
                        errorMsg.append(Component.literal("?").withStyle(ChatFormatting.GRAY))
                    }
                    return@executeWithResult failure(errorMsg)
                }

                info(command.buildHelpComponent())
                success()
            }
        }
    }
}
