package com.github.epsilon.command.brigadier

import com.mojang.brigadier.Command
import com.mojang.brigadier.builder.ArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import net.minecraft.ChatFormatting
import net.minecraft.network.chat.Component

typealias CommandActionWithResult<S> = CommandContext<S>.() -> CommandResult
typealias CommandAction<S> = CommandContext<S>.() -> Unit

/**
 * 表示客户端命令的执行结果。
 */
sealed class CommandResult {
    class Success(
        val result: Int = Command.SINGLE_SUCCESS,
    ) : CommandResult()

    class Failure(
        val message: Component,
    ) : CommandResult()

    companion object {
        fun success(result: Int = Command.SINGLE_SUCCESS): Success = Success(result)

        fun failure(message: String): Failure =
            Failure(Component.literal(message).withStyle(ChatFormatting.RED))

        fun failure(throwable: Throwable): Failure =
            failure(throwable.message ?: throwable.javaClass.simpleName)

        fun failure(message: Component): Failure = Failure(message)
    }
}

@BrigadierDsl
fun <S> ArgumentBuilder<S, *>.executeWithResult(command: CommandActionWithResult<S>) {
    executes { context ->
        when (val result = command(context)) {
            is CommandResult.Success -> result.result
            is CommandResult.Failure -> throw CommandException(result.message)
        }
    }
}

@BrigadierDsl
fun <S> ArgumentBuilder<S, *>.execute(command: CommandAction<S>) {
    executeWithResult {
        command(this)
        CommandResult.Success()
    }
}

class CommandException(val info: Component) : RuntimeException(info.string)
