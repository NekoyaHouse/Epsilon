package com.github.epsilon.command.brigadier

import com.mojang.brigadier.arguments.ArgumentType
import com.mojang.brigadier.builder.ArgumentBuilder
import com.mojang.brigadier.builder.RequiredArgumentBuilder

typealias RequiredArgumentConstructor<S, D> =
        ArgumentConstructor<S, RequiredArgumentBuilder<S, *>, D>

typealias DefaultArgumentConstructor<S, T> =
        RequiredArgumentConstructor<S, DefaultArgumentDescriptor<T>>

/**
 * 持有构建必选或可选 Brigadier 参数节点所需的全部信息。
 */
class ArgumentConstructor<S, B : ArgumentBuilder<S, *>, D : ArgumentDescriptor<*>>(
    private val builder: B,
    val name: String,
    private val descriptor: D,
) {
    fun required(): CommandArgument.Required<S, B, D> {
        return CommandArgument.Required(builder, name, descriptor)
    }

    fun optional(): CommandArgument.Optional<S, D> {
        return CommandArgument.Optional(builder, name, descriptor)
    }
}

/**
 * 已准备好挂载到父级 [ArgumentBuilder] 上的命令参数（必选或可选）。
 */
sealed class CommandArgument<S, out B : ArgumentBuilder<S, *>, out D : ArgumentDescriptor<*>, out A>(
    val builder: B,
    val name: String,
    val descriptor: D,
) {
    abstract fun register(parentBuilder: ArgumentBuilder<S, *>, action: B.(A) -> Unit)

    class Required<S, B : ArgumentBuilder<S, *>, D : ArgumentDescriptor<*>>(
        builder: B,
        name: String,
        descriptor: D,
    ) : CommandArgument<S, B, D, ArgumentAccessor<S, D>>(builder, name, descriptor) {
        @Suppress("OVERRIDE_BY_INLINE")
        override inline fun register(
            parentBuilder: ArgumentBuilder<S, *>,
            action: B.(ArgumentAccessor<S, D>) -> Unit,
        ) {
            builder.action {
                ArgumentReader(this, name, descriptor)
            }
            parentBuilder.then(builder)
        }
    }

    class Optional<S, D : ArgumentDescriptor<*>>(
        builder: ArgumentBuilder<S, *>,
        name: String,
        descriptor: D,
    ) : CommandArgument<S, ArgumentBuilder<S, *>, D, ArgumentAccessor<S, D>?>(builder, name, descriptor) {
        @Suppress("OVERRIDE_BY_INLINE")
        override inline fun register(
            parentBuilder: ArgumentBuilder<S, *>,
            action: ArgumentBuilder<S, *>.(ArgumentAccessor<S, D>?) -> Unit,
        ) {
            builder.action {
                ArgumentReader(this, name, descriptor)
            }
            parentBuilder.then(builder)
            parentBuilder.action(null)
        }
    }
}

@BrigadierDsl
fun <S, D : ArgumentDescriptor<A>, AT, A : ArgumentType<AT>> argument(
    name: String,
    argumentType: A,
    argumentDescriptor: D,
): RequiredArgumentConstructor<S, D> {
    val builder = RequiredArgumentBuilder.argument<S, AT>(name, argumentType)
    return ArgumentConstructor(builder, name, argumentDescriptor)
}

@BrigadierDsl
fun <S, AT, A : ArgumentType<AT>> argument(
    name: String,
    argumentType: A,
): RequiredArgumentConstructor<S, DefaultArgumentDescriptor<A>> {
    return argument(name, argumentType, DefaultArgumentDescriptor())
}

@BrigadierDsl
inline fun <S, B : ArgumentBuilder<S, *>, D : ArgumentDescriptor<*>> ArgumentBuilder<S, *>.required(
    constructor: ArgumentConstructor<S, B, D>,
    action: B.(ArgumentAccessor<S, D>) -> Unit,
) {
    constructor.required().register(this, action)
}

@BrigadierDsl
inline fun <S, D1 : ArgumentDescriptor<*>, B2 : ArgumentBuilder<S, *>, D2 : ArgumentDescriptor<*>> ArgumentBuilder<S, *>.required(
    first: ArgumentConstructor<S, *, D1>,
    second: ArgumentConstructor<S, B2, D2>,
    action: B2.(ArgumentAccessor<S, D1>, ArgumentAccessor<S, D2>) -> Unit,
) {
    required(first) { a1 ->
        required(second) { a2 ->
            action(a1, a2)
        }
    }
}

@BrigadierDsl
inline fun <S, D1 : ArgumentDescriptor<*>, D2 : ArgumentDescriptor<*>, B3 : ArgumentBuilder<S, *>, D3 : ArgumentDescriptor<*>> ArgumentBuilder<S, *>.required(
    first: ArgumentConstructor<S, *, D1>,
    second: ArgumentConstructor<S, *, D2>,
    third: ArgumentConstructor<S, B3, D3>,
    action: B3.(ArgumentAccessor<S, D1>, ArgumentAccessor<S, D2>, ArgumentAccessor<S, D3>) -> Unit,
) {
    required(first) { a1 ->
        required(second) { a2 ->
            required(third) { a3 ->
                action(a1, a2, a3)
            }
        }
    }
}

@BrigadierDsl
inline fun <S, D : ArgumentDescriptor<*>> ArgumentBuilder<S, *>.optional(
    constructor: ArgumentConstructor<S, *, D>,
    action: ArgumentBuilder<S, *>.(ArgumentAccessor<S, D>?) -> Unit,
) {
    constructor.optional().register(this, action)
}
