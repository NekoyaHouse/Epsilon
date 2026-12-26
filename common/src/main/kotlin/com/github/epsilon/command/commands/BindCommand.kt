package com.github.epsilon.command.commands

import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.command.Command
import com.github.epsilon.command.CommandFeedback.findModule
import com.github.epsilon.command.CommandFeedback.toCommandName
import com.github.epsilon.command.CommandFeedback.toCompactKey
import com.github.epsilon.command.CommandKeybindParser
import com.github.epsilon.command.brigadier.CommandBuilder
import com.github.epsilon.command.brigadier.CommandResult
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
import com.github.epsilon.modules.impl.ClientSetting
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.ChatFormatting
import net.minecraft.commands.suggestions.SuggestionContext

object BindCommand : Command(
    name = "bind",
    usage = "bind <module|ClickGUI> [key | none | mode <toggle|hold>]",
    description = "Inspects or updates a module or ClickGUI keybind and bind mode",
    descriptionKey = EpsilonTranslations.Command.DESC_BIND,
    examples = listOf(
        "bind KillAura",
        "bind KillAura r",
        "bind KillAura none",
        "bind KillAura mode hold",
        "bind ClickGUI rshift",
    ),
) {
    private const val CLICK_GUI_NAME = "ClickGUI"
    private val CLICK_GUI_KEYS = setOf("clickgui", "gui")

    private sealed interface BindTarget {
        val displayName: String

        data class ModuleTarget(val module: Module) : BindTarget {
            override val displayName: String get() = module.name
        }

        data object ClickGuiTarget : BindTarget {
            override val displayName: String get() = CLICK_GUI_NAME
        }
    }

    private sealed interface TargetResolution {
        data class Resolved(val target: BindTarget) : TargetResolution
        data class Error(val result: CommandResult.Failure) : TargetResolution
    }

    override fun CommandBuilder.create() {
        required(string("module")) { moduleArg ->
            suggests { _, builder ->
                SuggestionContext.suggest(targetSuggestions(), builder)
            }

            executeWithResult {
                val target = when (val resolved = resolveTarget(moduleArg().value())) {
                    is TargetResolution.Resolved -> resolved.target
                    is TargetResolution.Error -> return@executeWithResult resolved.result
                }

                when (target) {
                    is BindTarget.ModuleTarget -> {
                        val keyLabel = formatKeyLabel(target.module.keyBind)
                        val modeLabel = formatBindMode(target.module.bindMode)
                        info(
                            EpsilonTranslations.component(
                                EpsilonTranslations.Command.BIND_CURRENT,
                                target.displayName,
                                keyLabel,
                                modeLabel,
                            ).withStyle(ChatFormatting.WHITE)
                        )
                    }

                    BindTarget.ClickGuiTarget -> {
                        val keyLabel = formatKeyLabel(ClientSetting.guiKeybind)
                        info(
                            EpsilonTranslations.component(
                                EpsilonTranslations.Command.BIND_CURRENT_KEY,
                                target.displayName,
                                keyLabel,
                            ).withStyle(ChatFormatting.WHITE)
                        )
                    }
                }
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
                        val target = when (val resolved = resolveTarget(moduleArg().value())) {
                            is TargetResolution.Resolved -> resolved.target
                            is TargetResolution.Error -> return@executeWithResult resolved.result
                        }

                        if (target !is BindTarget.ModuleTarget) {
                            return@executeWithResult failure(
                                EpsilonTranslations.component(
                                    EpsilonTranslations.Command.BIND_MODE_UNSUPPORTED,
                                    target.displayName,
                                ).withStyle(ChatFormatting.RED)
                            )
                        }

                        val modeInput = modeArg().value()
                        val mode = Module.BindMode.entries.find { it.name.equals(modeInput, ignoreCase = true) }
                            ?: return@executeWithResult failure(
                                EpsilonTranslations.component(
                                    EpsilonTranslations.Command.BIND_INVALID_MODE,
                                    modeInput,
                                ).withStyle(ChatFormatting.RED)
                            )

                        target.module.bindMode = mode
                        info(
                            EpsilonTranslations.component(
                                EpsilonTranslations.Command.BIND_MODE_UPDATED,
                                target.displayName,
                                formatBindMode(mode),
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
                    val target = when (val resolved = resolveTarget(moduleArg().value())) {
                        is TargetResolution.Resolved -> resolved.target
                        is TargetResolution.Error -> return@executeWithResult resolved.result
                    }

                    val rawKey = keyArg().value()
                    val keyCode = CommandKeybindParser.parse(rawKey)
                        ?: return@executeWithResult failure(
                            EpsilonTranslations.component(
                                EpsilonTranslations.Command.BIND_UNKNOWN_KEY,
                                rawKey,
                            ).withStyle(ChatFormatting.RED)
                        )

                    when (target) {
                        is BindTarget.ModuleTarget -> target.module.keyBind = keyCode
                        BindTarget.ClickGuiTarget -> ClientSetting.guiKeybindSetting.value = keyCode
                    }

                    if (keyCode == KeybindUtils.NONE) {
                        info(
                            EpsilonTranslations.component(
                                EpsilonTranslations.Command.BIND_CLEARED,
                                target.displayName,
                            ).withStyle(ChatFormatting.YELLOW)
                        )
                    } else {
                        val formatted = formatKeyLabel(keyCode, rawKey.uppercase())
                        info(
                            EpsilonTranslations.component(
                                EpsilonTranslations.Command.BIND_UPDATED,
                                target.displayName,
                                formatted,
                            ).withStyle(ChatFormatting.GREEN)
                        )
                    }
                    success()
                }
            }
        }
    }

    private fun isBindableModule(module: Module): Boolean =
        module !== ClientSetting && module.category != null

    private fun targetSuggestions(): List<String> = buildList {
        add(CLICK_GUI_NAME)
        for (module in ModuleManager.getModules()) {
            if (isBindableModule(module)) {
                add(module.name.toCommandName())
            }
        }
    }

    private fun resolveTarget(query: String): TargetResolution {
        val compact = query.trim().toCompactKey()
        if (compact in CLICK_GUI_KEYS) {
            return TargetResolution.Resolved(BindTarget.ClickGuiTarget)
        }

        val module = findModule(query)
            ?: return TargetResolution.Error(
                failure(
                    EpsilonTranslations.component(EpsilonTranslations.Command.MODULE_NOT_FOUND, query)
                        .withStyle(ChatFormatting.RED)
                )
            )

        if (!isBindableModule(module)) {
            return TargetResolution.Error(
                failure(
                    EpsilonTranslations.component(EpsilonTranslations.Command.BIND_NOT_BINDABLE, module.name)
                        .withStyle(ChatFormatting.RED)
                )
            )
        }

        return TargetResolution.Resolved(BindTarget.ModuleTarget(module))
    }

    private fun formatBindMode(mode: Module.BindMode): String = when (mode) {
        Module.BindMode.Toggle -> EpsilonTranslations.Keybind.TOGGLE.getTranslatedName()
        Module.BindMode.Hold -> EpsilonTranslations.Keybind.HOLD.getTranslatedName()
    }

    private fun formatKeyLabel(keyCode: Int, fallback: String? = null): String {
        return runCatching { KeybindUtils.format(keyCode) }.getOrElse {
            fallback ?: InputConstants.Type.KEYBOARD.getOrCreate(keyCode).name
        }
    }
}
