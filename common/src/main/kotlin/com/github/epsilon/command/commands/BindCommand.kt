package com.github.epsilon.command.commands

import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.command.Command
import com.github.epsilon.command.CommandFeedback.findModule
import com.github.epsilon.command.CommandFeedback.toCommandName
import com.github.epsilon.command.CommandKeybindParser
import com.github.epsilon.command.brigadier.CommandBuilder
import com.github.epsilon.command.brigadier.CommandResult.Companion.failure
import com.github.epsilon.command.brigadier.CommandResult.Companion.success
import com.github.epsilon.command.brigadier.argument.literal
import com.github.epsilon.command.brigadier.argument.string
import com.github.epsilon.command.brigadier.argument.value
import com.github.epsilon.command.brigadier.argument.word
import com.github.epsilon.command.brigadier.executeWithResult
import com.github.epsilon.command.brigadier.required
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.managers.ModuleManager
import com.github.epsilon.modules.Module
import net.minecraft.ChatFormatting
import net.minecraft.commands.suggestions.SuggestionContext

object BindCommand : Command(
    name = "bind",
    usage = "bind <module> [key | none | mode <toggle|hold>]",
    description = "Inspects or updates a module's keybind and bind mode",
    descriptionKey = EpsilonTranslations.Command.DESC_BIND,
    examples = listOf("bind KillAura", "bind KillAura r", "bind KillAura none", "bind KillAura mode hold"),
) {
    override fun CommandBuilder.create() {
        required(string("module")) { moduleArg ->
            suggests { _, builder ->
                SuggestionContext.suggest(
                    ModuleManager.getModules().map { it.name.toCommandName() },
                    builder,
                )
            }

            executeWithResult {
                val query = moduleArg().value()
                val module = findModule(query)
                    ?: return@executeWithResult failure(
                        EpsilonTranslations.component(EpsilonTranslations.Command.MODULE_NOT_FOUND, query)
                            .withStyle(ChatFormatting.RED)
                    )

                val keyLabel = KeybindUtils.format(module.keyBind)
                val modeLabel = when (module.bindMode) {
                    Module.BindMode.Toggle -> EpsilonTranslations.Keybind.TOGGLE.getTranslatedName()
                    Module.BindMode.Hold -> EpsilonTranslations.Keybind.HOLD.getTranslatedName()
                }
                info(
                    EpsilonTranslations.component(
                        EpsilonTranslations.Command.BIND_CURRENT,
                        module.name,
                        keyLabel,
                        modeLabel,
                    ).withStyle(ChatFormatting.WHITE)
                )
                success()
            }

            required(literal("mode")) {
                required(word("bindMode")) { modeArg ->
                    suggests { _, builder ->
                        SuggestionContext.suggest(
                            Module.BindMode.entries.map { it.name.lowercase() },
                            builder,
                        )
                    }
                    executeWithResult {
                        val query = moduleArg().value()
                        val module = findModule(query)
                            ?: return@executeWithResult failure(
                                EpsilonTranslations.component(EpsilonTranslations.Command.MODULE_NOT_FOUND, query)
                                    .withStyle(ChatFormatting.RED)
                            )

                        val modeInput = modeArg().value()
                        val mode = Module.BindMode.entries.find { it.name.equals(modeInput, ignoreCase = true) }
                            ?: return@executeWithResult failure(
                                EpsilonTranslations.component(
                                    EpsilonTranslations.Command.BIND_INVALID_MODE,
                                    modeInput,
                                ).withStyle(ChatFormatting.RED)
                            )

                        module.bindMode = mode
                        info(
                            EpsilonTranslations.component(
                                EpsilonTranslations.Command.BIND_MODE_UPDATED,
                                module.name,
                                mode.name,
                            ).withStyle(ChatFormatting.GREEN)
                        )
                        success()
                    }
                }
            }

            required(word("key")) { keyArg ->
                suggests { _, builder ->
                    SuggestionContext.suggest(CommandKeybindParser.commonSuggestions, builder)
                }
                executeWithResult {
                    val query = moduleArg().value()
                    val module = findModule(query)
                        ?: return@executeWithResult failure(
                            EpsilonTranslations.component(EpsilonTranslations.Command.MODULE_NOT_FOUND, query)
                                .withStyle(ChatFormatting.RED)
                        )

                    val rawKey = keyArg().value()
                    val keyCode = CommandKeybindParser.parse(rawKey)
                        ?: return@executeWithResult failure(
                            EpsilonTranslations.component(
                                EpsilonTranslations.Command.BIND_UNKNOWN_KEY,
                                rawKey,
                            ).withStyle(ChatFormatting.RED)
                        )

                    module.keyBind = keyCode
                    if (keyCode == KeybindUtils.NONE) {
                        info(
                            EpsilonTranslations.component(
                                EpsilonTranslations.Command.BIND_CLEARED,
                                module.name,
                            ).withStyle(ChatFormatting.YELLOW)
                        )
                    } else {
                        val formatted = runCatching { KeybindUtils.format(keyCode) }.getOrDefault(rawKey.uppercase())
                        info(
                            EpsilonTranslations.component(
                                EpsilonTranslations.Command.BIND_UPDATED,
                                module.name,
                                formatted,
                            ).withStyle(ChatFormatting.GREEN)
                        )
                    }
                    success()
                }
            }
        }
    }
}
