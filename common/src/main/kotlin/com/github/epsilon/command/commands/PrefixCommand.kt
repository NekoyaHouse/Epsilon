package com.github.epsilon.command.commands

import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.command.Command
import com.github.epsilon.command.CommandHandler
import com.github.epsilon.command.brigadier.CommandBuilder
import com.github.epsilon.command.brigadier.CommandResult.Companion.failure
import com.github.epsilon.command.brigadier.CommandResult.Companion.success
import com.github.epsilon.command.brigadier.argument.greedyString
import com.github.epsilon.command.brigadier.argument.value
import com.github.epsilon.command.brigadier.execute
import com.github.epsilon.command.brigadier.executeWithResult
import com.github.epsilon.command.brigadier.required
import com.github.epsilon.modules.impl.ClientSetting
import net.minecraft.ChatFormatting

object PrefixCommand : Command(
    name = "prefix",
    usage = "prefix [prefix]",
    description = "Shows or changes the command prefix",
    descriptionKey = EpsilonTranslations.Command.DESC_PREFIX,
    examples = listOf("prefix", "prefix .", "prefix ;"),
) {
    override fun CommandBuilder.create() {
        required(greedyString("prefix")) { prefixArg ->
            executeWithResult {
                val raw = prefixArg().value().trim()
                val parsed = CommandHandler.normalizePrefix(raw)
                    ?: return@executeWithResult failure(
                        EpsilonTranslations.Command.PREFIX_INVALID.getTranslatedName()
                    )

                ClientSetting.commandPrefixSetting.value = parsed.toString()
                info(
                    EpsilonTranslations.component(
                        EpsilonTranslations.Command.PREFIX_CHANGED,
                        parsed.toString(),
                    ).withStyle(ChatFormatting.GREEN)
                )
                success()
            }
        }

        execute {
            info(
                EpsilonTranslations.component(
                    EpsilonTranslations.Command.PREFIX_CURRENT,
                    CommandHandler.prefix.toString(),
                ).withStyle(ChatFormatting.WHITE)
            )
        }
    }
}
