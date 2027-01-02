package com.github.epsilon.managers

import com.github.epsilon.Constants
import com.github.epsilon.command.Command
import com.github.epsilon.command.CommandHandler
import com.github.epsilon.command.commands.*
import com.mojang.brigadier.tree.CommandNode

object CommandManager {

    private val commands = ArrayList<Command>()

    fun initCommands() {
        commands.clear()
        CommandHandler.resetDispatcher()

        addCommand(BindCommand)
        addCommand(CalcCommand)
        addCommand(ConfigCommand)
        addCommand(DebugBridgeCommand)
        addCommand(FriendCommand)
        addCommand(HClipCommand)
        addCommand(HelpCommand)
        addCommand(ModuleCommand)
        addCommand(NotebotCommand)
        addCommand(PrefixCommand)
        addCommand(RecordCommand)
        addCommand(ResetCommand)
        addCommand(VClipCommand)

        rebuildDispatcher()
        Constants.LOGGER.info(
            "Loaded {} commands with {} possible command paths.",
            commands.size,
            commandPathCount(),
        )
    }

    fun register(command: Command) {
        if (commands.none { it === command || it.name.equals(command.name, ignoreCase = true) }) {
            commands.add(command)
        }
        command.register(CommandHandler.dispatcher)
    }

    fun rebuildDispatcher() {
        CommandHandler.resetDispatcher()
        for (command in commands) {
            command.register(CommandHandler.dispatcher)
        }
    }

    fun getCommands(): List<Command> = commands

    fun findCommand(nameOrAlias: String): Command? {
        val target = nameOrAlias.trim()
        if (target.isEmpty()) return null
        return commands.find { command ->
            command.name.equals(target, ignoreCase = true) ||
                    command.aliases.any { it.equals(target, ignoreCase = true) }
        }
    }

    fun commandPathCount(): Int = CommandHandler.dispatcher.root.countNodes()

    private fun addCommand(command: Command) {
        commands.add(command)
    }

    private fun CommandNode<*>.countNodes(): Int = children.sumOf { it.countNodes() } + 1
}
