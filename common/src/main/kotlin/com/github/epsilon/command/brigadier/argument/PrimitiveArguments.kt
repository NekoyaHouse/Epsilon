@file:JvmMultifileClass
@file:JvmName("ArgumentsKt")

package com.github.epsilon.command.brigadier.argument

import com.github.epsilon.command.brigadier.BrigadierDsl
import com.github.epsilon.command.brigadier.DefaultArgumentConstructor
import com.github.epsilon.command.brigadier.DefaultArgumentReader
import com.github.epsilon.command.brigadier.argument
import com.mojang.brigadier.arguments.BoolArgumentType
import com.mojang.brigadier.arguments.DoubleArgumentType
import com.mojang.brigadier.arguments.FloatArgumentType
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.LongArgumentType

@JvmName("valueBoolArg")
@BrigadierDsl
fun DefaultArgumentReader<BoolArgumentType>.value(): Boolean =
    BoolArgumentType.getBool(context, name)

@JvmName("valueDoubleArg")
@BrigadierDsl
fun DefaultArgumentReader<DoubleArgumentType>.value(): Double =
    DoubleArgumentType.getDouble(context, name)

@JvmName("valueFloatArg")
@BrigadierDsl
fun DefaultArgumentReader<FloatArgumentType>.value(): Float =
    FloatArgumentType.getFloat(context, name)

@JvmName("valueIntArg")
@BrigadierDsl
fun DefaultArgumentReader<IntegerArgumentType>.value(): Int =
    IntegerArgumentType.getInteger(context, name)

@JvmName("valueLongArg")
@BrigadierDsl
fun DefaultArgumentReader<LongArgumentType>.value(): Long =
    LongArgumentType.getLong(context, name)

@BrigadierDsl
fun <S> boolean(name: String): DefaultArgumentConstructor<S, BoolArgumentType> =
    argument(name, BoolArgumentType.bool())

@BrigadierDsl
fun <S> double(
    name: String,
    min: Double = -Double.MAX_VALUE,
    max: Double = Double.MAX_VALUE,
): DefaultArgumentConstructor<S, DoubleArgumentType> =
    argument(name, DoubleArgumentType.doubleArg(min, max))

@BrigadierDsl
fun <S> float(
    name: String,
    min: Float = -Float.MAX_VALUE,
    max: Float = Float.MAX_VALUE,
): DefaultArgumentConstructor<S, FloatArgumentType> =
    argument(name, FloatArgumentType.floatArg(min, max))

@BrigadierDsl
fun <S> integer(
    name: String,
    min: Int = Int.MIN_VALUE,
    max: Int = Int.MAX_VALUE,
): DefaultArgumentConstructor<S, IntegerArgumentType> =
    argument(name, IntegerArgumentType.integer(min, max))

@BrigadierDsl
fun <S> long(
    name: String,
    min: Long = Long.MIN_VALUE,
    max: Long = Long.MAX_VALUE,
): DefaultArgumentConstructor<S, LongArgumentType> =
    argument(name, LongArgumentType.longArg(min, max))
