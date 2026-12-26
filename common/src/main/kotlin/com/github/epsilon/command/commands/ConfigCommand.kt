package com.github.epsilon.command.commands

import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.command.CommandFeedback.allConfigurableModules
import com.github.epsilon.command.CommandFeedback.appendJoined
import com.github.epsilon.command.CommandFeedback.findModule
import com.github.epsilon.command.CommandFeedback.suggestable
import com.github.epsilon.command.CommandFeedback.toCommandName
import com.github.epsilon.command.CommandFeedback.toCompactKey
import com.github.epsilon.command.Command
import com.github.epsilon.command.CommandHandler
import com.github.epsilon.command.CommandKeybindParser
import com.github.epsilon.command.brigadier.CommandBuilder
import com.github.epsilon.command.brigadier.CommandResult.Companion.failure
import com.github.epsilon.command.brigadier.CommandResult.Companion.success
import com.github.epsilon.command.brigadier.argument.boolean
import com.github.epsilon.command.brigadier.argument.double
import com.github.epsilon.command.brigadier.argument.greedyString
import com.github.epsilon.command.brigadier.argument.integer
import com.github.epsilon.command.brigadier.argument.literal
import com.github.epsilon.command.brigadier.argument.string
import com.github.epsilon.command.brigadier.argument.value
import com.github.epsilon.command.brigadier.argument.word
import com.github.epsilon.command.brigadier.execute
import com.github.epsilon.command.brigadier.executeWithResult
import com.github.epsilon.command.brigadier.optional
import com.github.epsilon.command.brigadier.required
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.managers.ConfigManager
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.Setting
import com.github.epsilon.settings.SettingGroup
import com.github.epsilon.settings.impl.*
import com.mojang.brigadier.builder.ArgumentBuilder
import net.minecraft.ChatFormatting
import net.minecraft.commands.suggestions.SuggestionContext
import net.minecraft.network.chat.Component
import java.awt.Color

object ConfigCommand : Command(
    name = "config",
    aliases = setOf("cfg", "settings", "setting"),
    usage = "config <list | save [name] | load <name> | reload | new <name> | delete <name> | set <module> <setting> <value> | reset <module> [setting]>",
    description = "Manage configuration profiles and module settings",
    descriptionKey = EpsilonTranslations.Command.DESC_CONFIG,
    examples = listOf(
        "config list",
        "config save",
        "config load default",
        "config set ClientSetting Language Chinese",
        "config reset KillAura",
    ),
) {
    override fun CommandBuilder.create() {
        execute {
            showConfigList()
        }

        required(literal("list")) {
            execute {
                showConfigList()
            }
        }

        required(literal("save")) {
            optional(string("name")) { nameArg ->
                executeWithResult {
                    runCatching {
                        if (nameArg == null) {
                            ConfigManager.saveNow()
                            info(
                                EpsilonTranslations.component(
                                    EpsilonTranslations.Command.CONFIG_SAVED,
                                    ConfigManager.activeConfigName,
                                ).withStyle(ChatFormatting.GREEN)
                            )
                        } else {
                            val saved = ConfigManager.saveAsConfig(nameArg().value())
                            info(
                                EpsilonTranslations.component(
                                    EpsilonTranslations.Command.CONFIG_SAVED,
                                    saved,
                                ).withStyle(ChatFormatting.GREEN)
                            )
                        }
                        success()
                    }.getOrElse { failure(it) }
                }
            }
        }

        required(literal("load")) {
            required(string("name")) { nameArg ->
                suggests { _, builder ->
                    SuggestionContext.suggest(ConfigManager.listConfigs(), builder)
                }
                executeWithResult {
                    val target = nameArg().value()
                    runCatching {
                        ConfigManager.switchConfig(target)
                        info(
                            EpsilonTranslations.component(
                                EpsilonTranslations.Command.CONFIG_LOADED,
                                ConfigManager.activeConfigName,
                            ).withStyle(ChatFormatting.GREEN)
                        )
                        success()
                    }.getOrElse { failure(it) }
                }
            }
        }

        required(literal("reload")) {
            executeWithResult {
                runCatching {
                    ConfigManager.reloadOrThrow()
                    info(
                        EpsilonTranslations.component(
                            EpsilonTranslations.Command.CONFIG_RELOADED,
                            ConfigManager.activeConfigName,
                        ).withStyle(ChatFormatting.GREEN)
                    )
                    success()
                }.getOrElse { failure(it) }
            }
        }

        required(literal("new")) {
            required(string("name")) { nameArg ->
                executeWithResult {
                    val target = nameArg().value()
                    runCatching {
                        val created = ConfigManager.newDefaultConfig(target)
                        info(
                            EpsilonTranslations.component(
                                EpsilonTranslations.Command.CONFIG_CREATED,
                                created,
                            ).withStyle(ChatFormatting.GREEN)
                        )
                        success()
                    }.getOrElse { failure(it) }
                }
            }
        }

        required(literal("delete")) {
            required(string("name")) { nameArg ->
                suggests { _, builder ->
                    SuggestionContext.suggest(ConfigManager.listConfigs(), builder)
                }
                executeWithResult {
                    val target = nameArg().value()
                    runCatching {
                        val deleted = ConfigManager.deleteConfig(target)
                        if (!deleted) {
                            return@executeWithResult failure(
                                EpsilonTranslations.component(
                                    EpsilonTranslations.Command.CONFIG_DELETE_FAILED,
                                    target,
                                ).withStyle(ChatFormatting.RED)
                            )
                        }
                        info(
                            EpsilonTranslations.component(
                                EpsilonTranslations.Command.CONFIG_DELETED,
                                target,
                            ).withStyle(ChatFormatting.YELLOW)
                        )
                        success()
                    }.getOrElse { failure(it) }
                }
            }
        }

        required(literal("reset")) {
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
                        ?: return@executeWithResult failure(
                            EpsilonTranslations.component(EpsilonTranslations.Command.MODULE_NOT_FOUND, query)
                                .withStyle(ChatFormatting.RED)
                        )
                    module.reset()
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
                        SuggestionContext.suggest(module.settings.map { settingCommandPath(it) }, builder)
                    }
                    executeWithResult {
                        val moduleQuery = moduleArg().value()
                        val module = findModule(moduleQuery, includeHud = true)
                            ?: return@executeWithResult failure(
                                EpsilonTranslations.component(EpsilonTranslations.Command.MODULE_NOT_FOUND, moduleQuery)
                                    .withStyle(ChatFormatting.RED)
                            )

                        val settingQuery = settingArg().value()
                        val setting = findSetting(module, settingQuery)
                            ?: return@executeWithResult failure(
                                EpsilonTranslations.component(
                                    EpsilonTranslations.Command.CONFIG_SETTING_NOT_FOUND,
                                    settingQuery,
                                    module.name,
                                ).withStyle(ChatFormatting.RED)
                            )

                        setting.reset()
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

        required(literal("set")) {
            for (module in allConfigurableModules()) {
                val moduleLiteral = module.name.toCommandName()
                required(literal(moduleLiteral)) {
                    val registeredPaths = HashSet<String>()
                    for (setting in module.settings) {
                        val settingLiteral = settingCommandPath(setting)
                        if (!registeredPaths.add(settingLiteral.lowercase())) continue
                        required(literal(settingLiteral)) {
                            registerSettingSetter(module, setting)
                        }
                    }
                }
            }
        }
    }

    private fun showConfigList() {
        val configs = ConfigManager.listConfigs()
        val active = ConfigManager.activeConfigName
        val prefix = CommandHandler.prefix
        val body = Component.empty()
            .append(
                EpsilonTranslations.component(
                    EpsilonTranslations.Command.CONFIG_LIST_HEADER,
                    active,
                ).withStyle(ChatFormatting.GRAY)
            )
            .append(Component.literal("\n"))
            .appendJoined(configs) { cfg ->
                suggestable(
                    text = if (cfg == active) "*$cfg" else cfg,
                    command = "$prefix$name load $cfg",
                    color = if (cfg == active) ChatFormatting.GREEN else ChatFormatting.AQUA,
                )
            }
        info(body)
    }

    private fun ArgumentBuilder<SuggestionContext, *>.registerSettingSetter(
        module: Module,
        setting: Setting<*>,
    ) {
        when (setting) {
            is BoolSetting -> {
                required(boolean("value")) { valueArg ->
                    execute {
                        val next = valueArg().value()
                        setting.value = next
                        notifySettingChanged(module, setting, next.toString())
                    }
                }
            }

            is IntSetting -> {
                required(integer("value", setting.range.first, setting.range.last)) { valueArg ->
                    execute {
                        val next = valueArg().value()
                        setting.value = next
                        notifySettingChanged(module, setting, setting.value.toString())
                    }
                }
            }

            is DoubleSetting -> {
                required(double("value", setting.range.start, setting.range.endInclusive)) { valueArg ->
                    execute {
                        val next = valueArg().value()
                        setting.value = next
                        notifySettingChanged(module, setting, setting.value.toString())
                    }
                }
            }

            is StringSetting -> {
                required(greedyString("value")) { valueArg ->
                    execute {
                        val next = valueArg().value()
                        setting.value = next
                        notifySettingChanged(module, setting, next)
                    }
                }
            }

            is EnumSetting<*> -> {
                required(word("mode")) { modeArg ->
                    suggests { _, builder ->
                        SuggestionContext.suggest(setting.modes.map { it.name }, builder)
                    }
                    executeWithResult {
                        val raw = modeArg().value()
                        val matched = setting.modes.find {
                            it.name.equals(raw, ignoreCase = true) || it.toString().equals(raw, ignoreCase = true)
                        } ?: return@executeWithResult failure(
                            EpsilonTranslations.component(
                                EpsilonTranslations.Command.CONFIG_INVALID_ENUM,
                                raw,
                                setting.modes.joinToString(", ") { it.name },
                            ).withStyle(ChatFormatting.RED)
                        )
                        setting.setMode(matched.name)
                        notifySettingChanged(module, setting, matched.name)
                        success()
                    }
                }
            }

            is ColorSetting -> {
                required(literal("rainbow")) {
                    required(boolean("enabled")) { enabledArg ->
                        execute {
                            val enabled = enabledArg().value()
                            setting.rainbow = enabled
                            notifySettingChanged(module, setting, "rainbow=$enabled")
                        }
                    }
                }
                required(word("hex")) { hexArg ->
                    suggests { _, builder ->
                        SuggestionContext.suggest(listOf("#FFFFFF", "#FF0000", "#00FF00", "#0000FF"), builder)
                    }
                    executeWithResult {
                        val raw = hexArg().value()
                        val parsed = parseHexColor(raw, setting.isAllowAlpha())
                            ?: return@executeWithResult failure(
                                EpsilonTranslations.component(
                                    EpsilonTranslations.Command.CONFIG_INVALID_COLOR,
                                    raw,
                                ).withStyle(ChatFormatting.RED)
                            )
                        setting.rainbow = false
                        setting.value = parsed
                        notifySettingChanged(module, setting, raw)
                        success()
                    }
                }
            }

            is KeybindSetting -> {
                required(word("key")) { keyArg ->
                    suggests { _, builder ->
                        SuggestionContext.suggest(CommandKeybindParser.commonSuggestions, builder)
                    }
                    executeWithResult {
                        val raw = keyArg().value()
                        val code = CommandKeybindParser.parse(raw)
                            ?: return@executeWithResult failure(
                                EpsilonTranslations.component(
                                    EpsilonTranslations.Command.BIND_UNKNOWN_KEY,
                                    raw,
                                ).withStyle(ChatFormatting.RED)
                            )
                        setting.value = code
                        val label = runCatching { KeybindUtils.format(code) }.getOrDefault(raw)
                        notifySettingChanged(module, setting, label)
                        success()
                    }
                }
            }

            is StringListSetting -> {
                required(literal("add")) {
                    required(greedyString("entry")) { entryArg ->
                        execute {
                            val entry = entryArg().value()
                            setting.add(entry)
                            notifySettingChanged(module, setting, "+$entry")
                        }
                    }
                }
                required(literal("remove")) {
                    required(greedyString("entry")) { entryArg ->
                        suggests { _, builder ->
                            SuggestionContext.suggest(setting.value, builder)
                        }
                        execute {
                            val entry = entryArg().value()
                            setting.remove(entry)
                            notifySettingChanged(module, setting, "-$entry")
                        }
                    }
                }
                required(literal("clear")) {
                    execute {
                        setting.value = emptyList()
                        notifySettingChanged(module, setting, "[]")
                    }
                }
            }

            is RegistryListSetting<*> -> {
                registerRegistryListSetter(module, setting)
            }

            is ButtonSetting -> {
                execute {
                    setting.value.run()
                    info(
                        EpsilonTranslations.component(
                            EpsilonTranslations.Command.CONFIG_TRIGGERED,
                            module.name,
                            setting.name,
                        ).withStyle(ChatFormatting.GREEN)
                    )
                }
            }
        }
    }

    private fun <T : Any> ArgumentBuilder<SuggestionContext, *>.registerRegistryListSetter(
        module: Module,
        setting: RegistryListSetting<T>,
    ) {
        required(literal("add")) {
            required(greedyString("id")) { idArg ->
                suggests { _, builder ->
                    val registry = setting.getRegistry()
                    if (registry != null) {
                        SuggestionContext.suggest(registry.keySet().map { it.toString() }, builder)
                    } else {
                        builder.buildFuture()
                    }
                }
                executeWithResult {
                    val id = idArg().value().trim()
                    val entry = setting.registryType.fromId<T>(id)
                        ?: return@executeWithResult failure(
                            EpsilonTranslations.component(
                                EpsilonTranslations.Command.CONFIG_INVALID_ID,
                                id,
                            ).withStyle(ChatFormatting.RED)
                        )
                    setting.add(entry)
                    notifySettingChanged(module, setting, "+$id")
                    success()
                }
            }
        }
        required(literal("remove")) {
            required(greedyString("id")) { idArg ->
                suggests { _, builder ->
                    SuggestionContext.suggest(setting.getIds(), builder)
                }
                executeWithResult {
                    val id = idArg().value().trim()
                    val entry = setting.registryType.fromId<T>(id)
                        ?: return@executeWithResult failure(
                            EpsilonTranslations.component(
                                EpsilonTranslations.Command.CONFIG_INVALID_ID,
                                id,
                            ).withStyle(ChatFormatting.RED)
                        )
                    setting.remove(entry)
                    notifySettingChanged(module, setting, "-$id")
                    success()
                }
            }
        }
        required(literal("clear")) {
            execute {
                setting.setIds(emptyList())
                notifySettingChanged(module, setting, "[]")
            }
        }
    }

    private fun notifySettingChanged(module: Module, setting: Setting<*>, newValue: String) {
        info(
            EpsilonTranslations.component(
                EpsilonTranslations.Command.CONFIG_SETTING_UPDATED,
                module.name,
                setting.name,
                newValue,
            ).withStyle(ChatFormatting.GREEN)
        )
    }

    internal fun settingCommandPath(setting: Setting<*>): String {
        val group = setting.groupRef ?: return setting.name.toCommandName()
        val chain = ArrayList<String>()
        var current: SettingGroup? = group
        while (current != null) {
            chain.add(current.name.toCommandName())
            current = current.parent
        }
        chain.reverse()
        chain.add(setting.name.toCommandName())
        return chain.joinToString("->")
    }

    internal fun findSetting(module: Module, query: String): Setting<*>? {
        val trimmed = query.trim()
        val compact = trimmed.toCompactKey()
        return module.settings.find { settingCommandPath(it).equals(trimmed, ignoreCase = true) }
            ?: module.settings.find { it.name.equals(trimmed, ignoreCase = true) }
            ?: module.settings.find { it.name.toCommandName().equals(trimmed, ignoreCase = true) }
            ?: module.settings.find { it.name.toCompactKey() == compact }
    }

    internal fun parseHexColor(raw: String, allowAlpha: Boolean): Color? {
        val cleaned = raw.trim().removePrefix("#").removePrefix("0x").removePrefix("0X")
        return when (cleaned.length) {
            3 -> {
                val r = cleaned.substring(0, 1).toIntOrNull(16) ?: return null
                val g = cleaned.substring(1, 2).toIntOrNull(16) ?: return null
                val b = cleaned.substring(2, 3).toIntOrNull(16) ?: return null
                Color(r * 17, g * 17, b * 17)
            }

            6 -> {
                val rgb = cleaned.toIntOrNull(16) ?: return null
                Color((rgb shr 16) and 0xFF, (rgb shr 8) and 0xFF, rgb and 0xFF)
            }

            8 -> {
                val argb = cleaned.toLongOrNull(16)?.toInt() ?: return null
                if (allowAlpha) {
                    Color(argb, true)
                } else {
                    Color((argb shr 16) and 0xFF, (argb shr 8) and 0xFF, argb and 0xFF)
                }
            }

            else -> null
        }
    }
}
