package com.github.epsilon.command.commands

import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.command.CommandFeedback.suggestable
import com.github.epsilon.command.CommandHandler
import com.github.epsilon.command.Command
import com.github.epsilon.command.brigadier.CommandBuilder
import com.github.epsilon.command.brigadier.CommandResult.Companion.failure
import com.github.epsilon.command.brigadier.CommandResult.Companion.success
import com.github.epsilon.command.brigadier.argument.literal
import com.github.epsilon.command.brigadier.argument.string
import com.github.epsilon.command.brigadier.argument.value
import com.github.epsilon.command.brigadier.execute
import com.github.epsilon.command.brigadier.executeWithResult
import com.github.epsilon.command.brigadier.required
import com.github.epsilon.managers.FriendManager
import net.minecraft.ChatFormatting
import net.minecraft.commands.suggestions.SuggestionContext
import net.minecraft.network.chat.Component

object FriendCommand : Command(
    name = "friend",
    aliases = setOf("friends", "f"),
    usage = "friend <list | add <name> | remove <name> | clear>",
    description = "Manage your friend list",
    descriptionKey = EpsilonTranslations.Command.DESC_FRIEND,
    examples = listOf("friend list", "friend add Notch", "friend remove Notch", "friend clear"),
) {
    override fun CommandBuilder.create() {
        execute {
            showFriendList()
        }

        required(literal("list")) {
            execute {
                showFriendList()
            }
        }

        required(literal("add")) {
            required(string("player")) { playerArg ->
                suggests { context, builder ->
                    SuggestionContext.suggest(context.source.onlinePlayerNames(), builder)
                }
                executeWithResult {
                    val playerName = playerArg().value().trim()
                    if (playerName.isEmpty()) {
                        return@executeWithResult failure(
                            EpsilonTranslations.Command.FRIEND_INVALID_NAME.getTranslatedName()
                        )
                    }
                    if (FriendManager.isFriend(playerName)) {
                        return@executeWithResult failure(
                            EpsilonTranslations.component(
                                EpsilonTranslations.Command.FRIEND_ALREADY_EXISTS,
                                playerName,
                            ).withStyle(ChatFormatting.YELLOW)
                        )
                    }

                    FriendManager.addFriend(playerName)
                    info(
                        EpsilonTranslations.component(
                            EpsilonTranslations.Command.FRIEND_ADDED,
                            playerName,
                        ).withStyle(ChatFormatting.GREEN)
                    )
                    success()
                }
            }
        }

        required(literal("remove")) {
            required(string("player")) { playerArg ->
                suggests { _, builder ->
                    SuggestionContext.suggest(FriendManager.getFriends(), builder)
                }
                executeWithResult {
                    val playerName = playerArg().value().trim()
                    if (!FriendManager.isFriend(playerName)) {
                        return@executeWithResult failure(
                            EpsilonTranslations.component(
                                EpsilonTranslations.Command.FRIEND_NOT_FOUND,
                                playerName,
                            ).withStyle(ChatFormatting.RED)
                        )
                    }

                    FriendManager.removeFriend(playerName)
                    info(
                        EpsilonTranslations.component(
                            EpsilonTranslations.Command.FRIEND_REMOVED,
                            playerName,
                        ).withStyle(ChatFormatting.YELLOW)
                    )
                    success()
                }
            }
        }

        required(literal("clear")) {
            execute {
                val count = FriendManager.getFriends().size
                FriendManager.clearFriends()
                info(
                    EpsilonTranslations.component(
                        EpsilonTranslations.Command.FRIEND_CLEARED,
                        count,
                    ).withStyle(ChatFormatting.YELLOW)
                )
            }
        }
    }

    private fun showFriendList() {
        val friends = FriendManager.getFriends()
        if (friends.isEmpty()) {
            info(EpsilonTranslations.Command.FRIEND_EMPTY.getTranslatedName())
            return
        }

        val prefix = CommandHandler.prefix
        val body = Component.empty()
            .append(
                EpsilonTranslations.component(
                    EpsilonTranslations.Command.FRIEND_LIST_HEADER,
                    friends.size,
                ).withStyle(ChatFormatting.WHITE)
            )
            .append(Component.literal("\n"))

        friends.forEachIndexed { index, friend ->
            body.append(Component.literal("  ${index + 1}. $friend ").withStyle(ChatFormatting.GRAY))
            body.append(
                suggestable(
                    text = "[x]",
                    command = "$prefix$name remove $friend",
                    color = ChatFormatting.RED,
                )
            )
            if (index != friends.lastIndex) {
                body.append(Component.literal("\n"))
            }
        }
        info(body)
    }
}
