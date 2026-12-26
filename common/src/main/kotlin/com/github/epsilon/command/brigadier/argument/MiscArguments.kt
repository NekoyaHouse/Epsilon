package com.github.epsilon.command.brigadier.argument

import com.github.epsilon.command.brigadier.ArgumentConstructor
import com.github.epsilon.command.brigadier.ArgumentDescriptor
import com.github.epsilon.command.brigadier.ArgumentReader
import com.github.epsilon.command.brigadier.BrigadierDsl
import com.github.epsilon.command.brigadier.RequiredArgumentConstructor
import com.github.epsilon.command.brigadier.argument
import com.mojang.brigadier.arguments.ArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import net.minecraft.commands.arguments.HexColorArgument
import net.minecraft.commands.arguments.IdentifierArgument
import net.minecraft.commands.arguments.TimeArgument
import net.minecraft.commands.arguments.UuidArgument
import net.minecraft.resources.Identifier
import java.util.UUID

object LiteralDescriptor : ArgumentDescriptor<ArgumentType<*>>
object IdentifierDescriptor : ArgumentDescriptor<ArgumentType<Identifier>>
object UuidDescriptor : ArgumentDescriptor<ArgumentType<UUID>>
object TimeDescriptor : ArgumentDescriptor<ArgumentType<Int>>
object HexColorDescriptor : ArgumentDescriptor<ArgumentType<Int>>

@JvmName("valueIdentifierArg")
@BrigadierDsl
fun ArgumentReader<*, IdentifierDescriptor>.value(): Identifier =
    IdentifierArgument.getId(context, name)

@JvmName("valueUuidArg")
@BrigadierDsl
fun ArgumentReader<*, UuidDescriptor>.value(): UUID =
    UuidArgument.getUuid(context, name)

@JvmName("valueTimeArg")
@BrigadierDsl
fun ArgumentReader<*, TimeDescriptor>.value(): Int =
    context.getArgument(name, Int::class.javaObjectType)

@JvmName("valueHexColorArg")
@BrigadierDsl
fun ArgumentReader<*, HexColorDescriptor>.value(): Int =
    HexColorArgument.getHexColor(context, name)

@BrigadierDsl
fun <S> literal(name: String): ArgumentConstructor<S, LiteralArgumentBuilder<S>, LiteralDescriptor> =
    ArgumentConstructor(LiteralArgumentBuilder.literal(name), name, LiteralDescriptor)

@BrigadierDsl
fun <S> identifier(name: String): RequiredArgumentConstructor<S, IdentifierDescriptor> =
    argument(name, IdentifierArgument.id(), IdentifierDescriptor)

@BrigadierDsl
fun <S> uuid(name: String): RequiredArgumentConstructor<S, UuidDescriptor> =
    argument(name, UuidArgument.uuid(), UuidDescriptor)

@BrigadierDsl
fun <S> time(
    name: String,
    minimumTicks: Int = 0,
): RequiredArgumentConstructor<S, TimeDescriptor> =
    argument(name, TimeArgument.time(minimumTicks), TimeDescriptor)

@BrigadierDsl
fun <S> hexColor(name: String): RequiredArgumentConstructor<S, HexColorDescriptor> =
    argument(name, HexColorArgument.hexColor(), HexColorDescriptor)
