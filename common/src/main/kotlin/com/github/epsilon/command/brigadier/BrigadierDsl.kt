package com.github.epsilon.command.brigadier

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import net.minecraft.commands.suggestions.SuggestionContext

typealias CommandBuilder = LiteralArgumentBuilder<SuggestionContext>

typealias ArgumentAccessor<S, D> =
        CommandContext<S>.() -> ArgumentReader<S, D>

@DslMarker
annotation class BrigadierDsl

@BrigadierDsl
fun <S> CommandDispatcher<S>.register(
    command: String,
    action: LiteralArgumentBuilder<S>.() -> Unit,
) {
    val argument = LiteralArgumentBuilder.literal<S>(command)
    argument.apply(action)
    register(argument)
}

@JvmName("getRequired")
operator fun <S, D : ArgumentDescriptor<*>> CommandContext<S>.get(
    accessor: ArgumentAccessor<S, D>,
): ArgumentReader<S, D> {
    return accessor()
}

@JvmName("getOptional")
operator fun <S, D : ArgumentDescriptor<*>> CommandContext<S>.get(
    accessor: ArgumentAccessor<S, D>?,
): ArgumentReader<S, D>? {
    return accessor?.invoke(this)
}
