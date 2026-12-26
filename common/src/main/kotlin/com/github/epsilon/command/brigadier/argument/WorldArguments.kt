package com.github.epsilon.command.brigadier.argument

import com.github.epsilon.command.brigadier.ArgumentDescriptor
import com.github.epsilon.command.brigadier.ArgumentReader
import com.github.epsilon.command.brigadier.BrigadierDsl
import com.github.epsilon.command.brigadier.RequiredArgumentConstructor
import com.github.epsilon.command.brigadier.argument
import com.mojang.brigadier.arguments.ArgumentType
import net.minecraft.commands.arguments.blocks.BlockInput
import net.minecraft.commands.arguments.blocks.BlockStateArgument
import net.minecraft.commands.arguments.coordinates.BlockPosArgument
import net.minecraft.commands.arguments.coordinates.Coordinates
import net.minecraft.commands.arguments.coordinates.LocalCoordinates
import net.minecraft.commands.arguments.coordinates.Vec3Argument
import net.minecraft.commands.arguments.coordinates.WorldCoordinates
import net.minecraft.commands.arguments.item.ItemArgument
import net.minecraft.commands.arguments.item.ItemInput
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.Vec2
import net.minecraft.world.phys.Vec3

object BlockStateDescriptor : ArgumentDescriptor<ArgumentType<BlockInput>>
object ItemDescriptor : ArgumentDescriptor<ArgumentType<ItemInput>>
object BlockPosDescriptor : ArgumentDescriptor<ArgumentType<Coordinates>>
object Vec3Descriptor : ArgumentDescriptor<ArgumentType<Coordinates>>

@JvmName("valueBlockStateArg")
@BrigadierDsl
fun ArgumentReader<*, BlockStateDescriptor>.value(): BlockInput =
    BlockStateArgument.getBlock(context, name)

@JvmName("valueItemArg")
@BrigadierDsl
fun ArgumentReader<*, ItemDescriptor>.value(): ItemInput =
    ItemArgument.getItem(context, name)

@JvmName("valueBlockPosCoordinatesArg")
@BrigadierDsl
fun ArgumentReader<*, BlockPosDescriptor>.coordinates(): Coordinates =
    context.getArgument(name, Coordinates::class.java)

@JvmName("valueVec3CoordinatesArg")
@BrigadierDsl
fun ArgumentReader<*, Vec3Descriptor>.coordinates(): Coordinates =
    Vec3Argument.getCoordinates(context, name)

/**
 * 在客户端侧将 Brigadier [Coordinates] 解析为绝对三维坐标，无需服务端 CommandSourceStack。
 */
fun Coordinates.resolvePosition(origin: Vec3, rotation: Vec2 = Vec2.ZERO): Vec3 =
    when (this) {
        is WorldCoordinates -> Vec3(x.get(origin.x), y.get(origin.y), z.get(origin.z))
        is LocalCoordinates.XYZ -> apply(origin, rotation)
        is LocalCoordinates.XZ -> apply(origin, rotation)
        else -> origin
    }

fun Coordinates.resolveBlockPos(origin: Vec3, rotation: Vec2 = Vec2.ZERO): BlockPos =
    BlockPos.containing(resolvePosition(origin, rotation))

@BrigadierDsl
fun <S> blockState(name: String): RequiredArgumentConstructor<S, BlockStateDescriptor> =
    argument(name, BlockStateArgument.block(), BlockStateDescriptor)

@BrigadierDsl
fun <S> item(name: String): RequiredArgumentConstructor<S, ItemDescriptor> =
    argument(name, ItemArgument.item(), ItemDescriptor)

@BrigadierDsl
fun <S> blockPos(name: String): RequiredArgumentConstructor<S, BlockPosDescriptor> =
    argument(name, BlockPosArgument.blockPos(), BlockPosDescriptor)

@BrigadierDsl
fun <S> vec3(
    name: String,
    centerCorrect: Boolean = false,
): RequiredArgumentConstructor<S, Vec3Descriptor> =
    argument(name, Vec3Argument.vec3(centerCorrect), Vec3Descriptor)
