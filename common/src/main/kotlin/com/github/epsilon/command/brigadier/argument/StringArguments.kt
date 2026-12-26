package com.github.epsilon.command.brigadier.argument

import com.github.epsilon.command.brigadier.BrigadierDsl
import com.github.epsilon.command.brigadier.DefaultArgumentConstructor
import com.github.epsilon.command.brigadier.DefaultArgumentReader
import com.github.epsilon.command.brigadier.argument
import com.mojang.brigadier.arguments.StringArgumentType

@BrigadierDsl
fun DefaultArgumentReader<StringArgumentType>.value(): String =
    StringArgumentType.getString(context, name)

@BrigadierDsl
fun <S> string(name: String): DefaultArgumentConstructor<S, StringArgumentType> =
    argument(name, StringArgumentType.string())

@BrigadierDsl
fun <S> greedyString(name: String): DefaultArgumentConstructor<S, StringArgumentType> =
    argument(name, StringArgumentType.greedyString())

@BrigadierDsl
fun <S> word(name: String): DefaultArgumentConstructor<S, StringArgumentType> =
    argument(name, StringArgumentType.word())
