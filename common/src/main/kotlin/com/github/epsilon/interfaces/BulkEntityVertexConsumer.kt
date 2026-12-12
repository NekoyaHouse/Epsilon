package com.github.epsilon.interfaces

interface BulkEntityVertexConsumer {
    fun putPackedEntityQuads(
        packedVertices: IntArray,
        indices: IntArray,
        overlay: Int,
        light: Int,
    ): Boolean
}
