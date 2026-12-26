package com.github.epsilon.command.brigadier

import com.mojang.brigadier.arguments.ArgumentType
import com.mojang.brigadier.context.CommandContext

typealias DefaultArgumentReader<T> = ArgumentReader<*, DefaultArgumentDescriptor<T>>

/**
 * 命令参数读取器，封装执行上下文、参数名与描述符，通过扩展函数以类型安全的方式取出参数值。
 */
class ArgumentReader<S, out D : ArgumentDescriptor<*>>(
    val context: CommandContext<S>,
    val name: String,
    val argumentDescriptor: D,
)

/**
 * 区分同一 Brigadier [ArgumentType] 下不同语义或子类型的描述符标记接口。
 */
interface ArgumentDescriptor<A : ArgumentType<*>>

/**
 * 大多数单一语义参数共用的默认描述符。
 */
class DefaultArgumentDescriptor<T : ArgumentType<*>> : ArgumentDescriptor<T>
