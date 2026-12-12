package com.github.epsilon.graphics.render3d

import net.minecraft.core.Direction

object Dir {
    const val UP: Byte = (1 shl 1).toByte()
    const val DOWN: Byte = (1 shl 2).toByte()
    const val NORTH: Byte = (1 shl 3).toByte()
    const val SOUTH: Byte = (1 shl 4).toByte()
    const val WEST: Byte = (1 shl 5).toByte()
    const val EAST: Byte = (1 shl 6).toByte()

    fun get(dir: Direction): Byte = when (dir) {
        Direction.UP -> UP
        Direction.DOWN -> DOWN
        Direction.NORTH -> NORTH
        Direction.SOUTH -> SOUTH
        Direction.WEST -> WEST
        Direction.EAST -> EAST
    }

    fun isSet(dir: Int, flag: Byte): Boolean = (dir and flag.toInt()) == flag.toInt()

    fun isNot(dir: Int, flag: Byte): Boolean = (dir and flag.toInt()) != flag.toInt()
}
