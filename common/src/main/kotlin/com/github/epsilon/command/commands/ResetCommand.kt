package com.github.epsilon.command.commands

import com.github.epsilon.assets.i18n.EpsilonLanguageManager
import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.command.Command
import com.github.epsilon.command.CommandFeedback.allConfigurableModules
import com.github.epsilon.command.CommandFeedback.appendJoined
import com.github.epsilon.command.CommandFeedback.findModule
import com.github.epsilon.command.CommandFeedback.findSimilarStrings
import com.github.epsilon.command.CommandFeedback.suggestable
import com.github.epsilon.command.CommandFeedback.toCommandName
import com.github.epsilon.command.CommandHandler
import com.github.epsilon.command.brigadier.CommandBuilder
import com.github.epsilon.command.brigadier.CommandResult
import com.github.epsilon.command.brigadier.CommandResult.Companion.failure
import com.github.epsilon.command.brigadier.CommandResult.Companion.success
import com.github.epsilon.command.brigadier.argument.greedyString
import com.github.epsilon.command.brigadier.argument.literal
import com.github.epsilon.command.brigadier.argument.string
import com.github.epsilon.command.brigadier.argument.value
import com.github.epsilon.command.brigadier.execute
import com.github.epsilon.command.brigadier.executeWithResult
import com.github.epsilon.command.brigadier.required
import com.github.epsilon.gui.dropdown.DropdownLayoutState
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.kernel.jvm.runSafe
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.ClientSetting
import com.github.epsilon.settings.Setting
import com.mojang.brigadier.builder.ArgumentBuilder
import net.minecraft.ChatFormatting
import net.minecraft.commands.suggestions.SuggestionContext
import net.minecraft.network.chat.Component

object ResetCommand : Command(
    name = "reset",
    usage = "reset <gui | all | module <all | module> [setting]>",
    description = "Resets the Dropdown GUI layout, a module, a specific setting, or everything",
    descriptionKey = EpsilonTranslations.Command.DESC_RESET,
    examples = listOf(
        "reset gui",
        "reset module KillAura",
        "reset module KillAura Range",
        "reset module all",
        "reset module ClientSetting General->Language",
        "reset all",
    ),
) {
    override fun CommandBuilder.create() {
        required(literal("gui")) {
            execute {
                resetDropdownGui()
            }
        }

        required(literal("all")) {
            execute {
                resetEverything()
            }
        }

        required(literal("module")) {
            required(literal("all")) {
                execute {
                    resetAllModules()
                }
            }
            attachModuleResetArguments()
        }
    }

    private fun ArgumentBuilder<SuggestionContext, *>.attachModuleResetArguments() {
        required(string("module")) { moduleArg ->
            suggests { _, builder ->
                SuggestionContext.suggest(
                    allConfigurableModules().map { it.name.toCommandName() },
                    builder,
                )
            }

            executeWithResult {
                val query = moduleArg().value()
                val module = findModule(query, includeHud = true)
                    ?: return@executeWithResult moduleNotFoundFailure(query, null)

                resetModule(module)
                info(
                    EpsilonTranslations.component(
                        EpsilonTranslations.Command.CONFIG_RESET_MODULE,
                        module.name,
                    ).withStyle(ChatFormatting.GREEN)
                )
                success()
            }

            required(greedyString("setting")) { settingArg ->
                suggests { context, builder ->
                    val module = findModule(moduleArg(context).value(), includeHud = true)
                        ?: return@suggests builder.buildFuture()
                    SuggestionContext.suggest(
                        module.settings.map { ConfigCommand.settingCommandPath(it) },
                        builder,
                    )
                }

                executeWithResult {
                    val moduleQuery = moduleArg().value()
                    val settingQuery = settingArg().value()
                    val module = findModule(moduleQuery, includeHud = true)
                        ?: return@executeWithResult moduleNotFoundFailure(moduleQuery, settingQuery)

                    val setting = ConfigCommand.findSetting(module, settingQuery)
                        ?: return@executeWithResult settingNotFoundFailure(module, settingQuery)

                    resetSetting(module, setting)
                    info(
                        EpsilonTranslations.component(
                            EpsilonTranslations.Command.CONFIG_RESET_SETTING,
                            module.name,
                            setting.name,
                        ).withStyle(ChatFormatting.GREEN)
                    )
                    success()
                }
            }
        }
    }

    internal fun resetDropdownGui() {
        DropdownLayoutState.reset()
        info(
            EpsilonTranslations.Command.RESET_GUI.getTranslatedName()
                .let { Component.literal(it).withStyle(ChatFormatting.GREEN) }
        )
    }

    internal fun resetAllModules() {
        val modules = allConfigurableModules()
        for (module in modules) {
            module.reset()
        }
        syncClientSettingSideEffects()
        info(
            EpsilonTranslations.component(
                EpsilonTranslations.Command.RESET_ALL_MODULES,
                modules.size,
            ).withStyle(ChatFormatting.GREEN)
        )
    }

    internal fun resetEverything() {
        val modules = allConfigurableModules()
        for (module in modules) {
            module.reset()
        }
        syncClientSettingSideEffects()
        DropdownLayoutState.reset()
        info(
            EpsilonTranslations.component(
                EpsilonTranslations.Command.RESET_ALL,
                modules.size,
            ).withStyle(ChatFormatting.GREEN)
        )
    }

    internal fun resetModule(module: Module) {
        module.reset()
        if (module === ClientSetting) {
            syncClientSettingSideEffects()
        }
    }

    internal fun resetSetting(module: Module, setting: Setting<*>) {
        setting.reset()
        if (module === ClientSetting) {
            when {
                setting === ClientSetting.themeModeSetting || setting === ClientSetting.themePresetSetting -> {
                    MD3Theme.syncFromSettings()
                }
                setting.name.equals("Language", ignoreCase = true) -> {
                    syncLanguageIfGameReady()
                }
                setting.name.equals("Font Glyphs Per Frame", ignoreCase = true) -> {
                    ClientSetting.syncFontGlyphUploadBudget()
                }
            }
        }
    }

    private fun syncClientSettingSideEffects() {
        ClientSetting.syncFontGlyphUploadBudget()
        syncLanguageIfGameReady()
    }

    private fun syncLanguageIfGameReady() {
        runSafe {
            EpsilonLanguageManager.selectLanguage(ClientSetting.language)
        }
    }

    private fun moduleNotFoundFailure(
        query: String,
        settingQuery: String?,
    ): CommandResult.Failure {
        val candidates = allConfigurableModules().map { it.name.toCommandName() }
        val similar = query.findSimilarStrings(candidates, threshold = 3)
        val errorMsg = EpsilonTranslations.component(
            EpsilonTranslations.Command.MODULE_NOT_FOUND,
            query,
        ).withStyle(ChatFormatting.RED)

        if (similar.isNotEmpty()) {
            val base = "${CommandHandler.prefix}$name module "
            val suffix = if (settingQuery != null) " $settingQuery" else ""
            errorMsg.append(
                Component.literal(" ${EpsilonTranslations.Command.DID_YOU_MEAN.getTranslatedName()} ")
                    .withStyle(ChatFormatting.GRAY)
            )
            errorMsg.appendJoined(similar) { candidate ->
                suggestable(candidate, "$base$candidate$suffix", ChatFormatting.AQUA)
            }
            errorMsg.append(Component.literal("?").withStyle(ChatFormatting.GRAY))
        }
        return failure(errorMsg)
    }

    private fun settingNotFoundFailure(
        module: Module,
        settingQuery: String,
    ): CommandResult.Failure {
        val candidates = module.settings.map { ConfigCommand.settingCommandPath(it) }
        val similar = settingQuery.findSimilarStrings(candidates, threshold = 4)
        val errorMsg = EpsilonTranslations.component(
            EpsilonTranslations.Command.CONFIG_SETTING_NOT_FOUND,
            settingQuery,
            module.name,
        ).withStyle(ChatFormatting.RED)

        if (similar.isNotEmpty()) {
            val base = "${CommandHandler.prefix}$name module ${module.name.toCommandName()} "
            errorMsg.append(
                Component.literal(" ${EpsilonTranslations.Command.DID_YOU_MEAN.getTranslatedName()} ")
                    .withStyle(ChatFormatting.GRAY)
            )
            errorMsg.appendJoined(similar) { candidate ->
                suggestable(candidate, "$base$candidate", ChatFormatting.AQUA)
            }
            errorMsg.append(Component.literal("?").withStyle(ChatFormatting.GRAY))
        }
        return failure(errorMsg)
    }
}
