package com.github.epsilon.command.commands

import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.command.Command
import com.github.epsilon.command.CommandFeedback.appendJoined
import com.github.epsilon.command.CommandFeedback.findModule
import com.github.epsilon.command.CommandFeedback.findSimilarStrings
import com.github.epsilon.command.CommandFeedback.suggestable
import com.github.epsilon.command.CommandFeedback.toCommandName
import com.github.epsilon.command.CommandHandler
import com.github.epsilon.command.brigadier.CommandBuilder
import com.github.epsilon.command.brigadier.CommandResult.Companion.failure
import com.github.epsilon.command.brigadier.CommandResult.Companion.success
import com.github.epsilon.command.brigadier.argument.boolean
import com.github.epsilon.command.brigadier.argument.string
import com.github.epsilon.command.brigadier.argument.value
import com.github.epsilon.command.brigadier.executeWithResult
import com.github.epsilon.command.brigadier.optional
import com.github.epsilon.command.brigadier.required
import com.github.epsilon.managers.ModuleManager
import net.minecraft.ChatFormatting
import net.minecraft.commands.suggestions.SuggestionContext
import net.minecraft.network.chat.Component

object ModuleCommand : Command(
    name = "module",
    aliases = setOf("mod", "toggle", "t"),
    usage = "module [module] [enable]",
    description = "Lists enabled modules or toggles/sets a module state",
    descriptionKey = EpsilonTranslations.Command.DESC_MODULE,
    examples = listOf("module", "module KillAura", "module KillAura true", "t Fullbright"),
) {
    override fun CommandBuilder.create() {
        executeWithResult {
            val enabled = ModuleManager.getModules().filter { it.isEnabled }
            if (enabled.isEmpty()) {
                info(EpsilonTranslations.Command.MODULE_NONE_ENABLED.getTranslatedName())
                return@executeWithResult success()
            }

            val prefix = CommandHandler.prefix
            val message = Component.empty()
                .append(
                    Component.literal("${EpsilonTranslations.Command.MODULE_ENABLED_LIST.getTranslatedName()}: ")
                        .withStyle(ChatFormatting.GRAY)
                )
                .appendJoined(enabled) { module ->
                    suggestable(
                        text = module.name,
                        command = "$prefix$name ${module.name.toCommandName()}",
                        color = ChatFormatting.GREEN,
                    )
                }

            info(message)
            success()
        }

        required(string("module")) { moduleArg ->
            suggests { _, builder ->
                SuggestionContext.suggest(
                    ModuleManager.getModules().map { it.name.toCommandName() },
                    builder,
                )
            }
            optional(boolean("enable")) { enableArg ->
                executeWithResult {
                    val query = moduleArg().value()
                    val module = findModule(query, includeHud = true)
                    if (module == null) {
                        val candidates = ModuleManager.getModules().map { it.name.toCommandName() }
                        val similar = query.findSimilarStrings(candidates, threshold = 3)
                        val errorMsg = EpsilonTranslations.component(
                            EpsilonTranslations.Command.MODULE_NOT_FOUND,
                            query,
                        ).withStyle(ChatFormatting.RED)

                        if (similar.isNotEmpty()) {
                            errorMsg.append(
                                Component.literal(" ${EpsilonTranslations.Command.DID_YOU_MEAN.getTranslatedName()} ")
                                    .withStyle(ChatFormatting.GRAY)
                            )
                            errorMsg.appendJoined(similar) { candidate ->
                                suggestable(
                                    text = candidate,
                                    command = "${CommandHandler.prefix}${input.replace(query, candidate)}",
                                    color = ChatFormatting.AQUA,
                                )
                            }
                            errorMsg.append(Component.literal("?").withStyle(ChatFormatting.GRAY))
                        }
                        return@executeWithResult failure(errorMsg)
                    }

                    if (enableArg == null) {
                        module.toggle()
                    } else {
                        val target = enableArg().value()
                        if (target == module.isEnabled) {
                            val stateLabel = if (module.isEnabled) {
                                EpsilonTranslations.Module.STATE_ENABLED.getTranslatedName()
                            } else {
                                EpsilonTranslations.Module.STATE_DISABLED.getTranslatedName()
                            }
                            warn(
                                EpsilonTranslations.component(
                                    EpsilonTranslations.Command.MODULE_ALREADY_STATE,
                                    module.name,
                                    stateLabel,
                                ).withStyle(ChatFormatting.YELLOW)
                            )
                            return@executeWithResult success()
                        }
                        module.isEnabled = target
                    }

                    val stateLabel = if (module.isEnabled) {
                        EpsilonTranslations.Module.STATE_ENABLED.getTranslatedName()
                    } else {
                        EpsilonTranslations.Module.STATE_DISABLED.getTranslatedName()
                    }
                    val message = Component.empty()
                        .append(Component.literal("${module.name} ").withStyle(ChatFormatting.GRAY))
                        .append(
                            Component.literal(stateLabel)
                                .withStyle(if (module.isEnabled) ChatFormatting.GREEN else ChatFormatting.RED)
                        )
                    info(message)
                    success()
                }
            }
        }
    }
}
