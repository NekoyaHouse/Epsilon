package com.github.epsilon.graphics.render3d

import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.buffers.GpuBuffer
import com.mojang.renderpearl.api.buffers.GpuBufferSlice
import com.mojang.renderpearl.api.commands.CommandEncoder
import com.mojang.renderpearl.api.pipeline.IndexType
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology
import com.mojang.renderpearl.api.pipeline.RenderPipeline
import com.mojang.renderpearl.api.vertex.VertexFormat
import net.minecraft.SharedConstants
import org.joml.Matrix4fc
import org.joml.Vector3f
import org.lwjgl.BufferUtils
import org.lwjgl.system.MemoryUtil.*
import java.awt.Color
import java.nio.ByteBuffer

class MeshBuilder(format: VertexFormat, drawMode: PrimitiveTopology) {

    companion object {
        private val DEBUG: Boolean =
            SharedConstants.IS_RUNNING_IN_IDE || java.lang.Boolean.getBoolean("epsilon.render.debug")
        private const val INITIAL_VERTICES = 256 * 4
        private const val INITIAL_INDICES = 512 * 4
    }

    var alpha: Double = 1.0

    private val primitiveVerticesSize: Int = format.vertexSize
    private val primitiveIndicesCount: Int = drawMode.primitiveLength

    private var vertices: ByteBuffer? = null
    private var verticesPointerStart: Long = 0L
    private var verticesPointer: Long = 0L
    private var verticesPointerEnd: Long = 0L

    private var indices: ByteBuffer? = null
    private var indicesPointer: Long = 0L
    private var indicesCapacity: Int = 0
    val indexType: IndexType = IndexType.INT

    private var vertexI: Int = 0
    var indicesCount: Int = 0
        private set

    var isBuilding: Boolean = false
        private set

    private var cameraX: Double = 0.0
    private var cameraY: Double = 0.0
    private var cameraZ: Double = 0.0
    private val tmpVec = Vector3f()

    constructor(pipeline: RenderPipeline) : this(
        requireNotNull(pipeline.getVertexFormatBinding(0)) {
            "RenderPipeline ${pipeline.location} has no vertex format binding"
        },
        pipeline.primitiveTopology
    )

    constructor(format: VertexFormat, drawMode: PrimitiveTopology, vertexCount: Int, indexCount: Int) : this(
        format,
        drawMode
    ) {
        allocateBuffers(vertexCount, indexCount)
    }

    fun begin(worldSpace: Boolean = Render3DContext.rendering3D) {
        if (isBuilding) throw IllegalStateException("Mesh.begin() called while already building.")

        verticesPointer = verticesPointerStart
        vertexI = 0
        indicesCount = 0
        isBuilding = true

        if (worldSpace) {
            val camera = mc.gameRenderer.mainCamera().position()
            cameraX = camera.x
            cameraY = camera.y
            cameraZ = camera.z
        } else {
            cameraX = 0.0
            cameraY = 0.0
            cameraZ = 0.0
        }
    }

    fun vec3(x: Double, y: Double, z: Double): MeshBuilder {
        ensureVertexBytes(12)

        val p = verticesPointer
        memPutFloat(p, (x - cameraX).toFloat())
        memPutFloat(p + 4L, (y - cameraY).toFloat())
        memPutFloat(p + 8L, (z - cameraZ).toFloat())

        verticesPointer = p + 12L
        return this
    }

    fun vec3(matrix: Matrix4fc, x: Float, y: Float, z: Float): MeshBuilder {
        ensureVertexBytes(12)

        matrix.transformPosition(x, y, z, tmpVec)
        val p = verticesPointer
        memPutFloat(p, tmpVec.x)
        memPutFloat(p + 4L, tmpVec.y)
        memPutFloat(p + 8L, tmpVec.z)

        verticesPointer = p + 12L
        return this
    }

    fun vec2(x: Double, y: Double): MeshBuilder {
        ensureVertexBytes(8)

        val p = verticesPointer
        memPutFloat(p, x.toFloat())
        memPutFloat(p + 4L, y.toFloat())

        verticesPointer = p + 8L
        return this
    }

    fun vec2(x: Float, y: Float): MeshBuilder {
        ensureVertexBytes(8)

        val p = verticesPointer
        memPutFloat(p, x)
        memPutFloat(p + 4L, y)

        verticesPointer = p + 8L
        return this
    }

    fun vec4(x: Float, y: Float, z: Float, w: Float): MeshBuilder {
        ensureVertexBytes(16)

        val p = verticesPointer
        memPutFloat(p, x)
        memPutFloat(p + 4L, y)
        memPutFloat(p + 8L, z)
        memPutFloat(p + 12L, w)

        verticesPointer = p + 16L
        return this
    }

    fun color(c: Color): MeshBuilder {
        return color(c.red, c.green, c.blue, c.alpha)
    }

    fun color(argb: Int): MeshBuilder {
        return color(
            (argb ushr 16) and 0xFF,
            (argb ushr 8) and 0xFF,
            argb and 0xFF,
            (argb ushr 24) and 0xFF
        )
    }

    fun color(r: Int, g: Int, b: Int, a: Int): MeshBuilder {
        ensureVertexBytes(4)

        val p = verticesPointer
        memPutByte(p, r.toByte())
        memPutByte(p + 1L, g.toByte())
        memPutByte(p + 2L, b.toByte())
        memPutByte(p + 3L, (a * alpha.toFloat()).toInt().coerceIn(0, 255).toByte())

        verticesPointer = p + 4L
        return this
    }

    fun normal(nx: Float, ny: Float, nz: Float): MeshBuilder {
        ensureVertexBytes(4)

        val p = verticesPointer
        memPutByte(p, packNormal(nx))
        memPutByte(p + 1L, packNormal(ny))
        memPutByte(p + 2L, packNormal(nz))
        memPutByte(p + 3L, 0)

        verticesPointer = p + 4L
        return this
    }

    fun lineWidth(width: Float): MeshBuilder {
        ensureVertexBytes(4)

        val p = verticesPointer
        memPutFloat(p, width)

        verticesPointer = p + 4L
        return this
    }

    private fun packNormal(value: Float): Byte {
        return (value.coerceIn(-1.0f, 1.0f) * 127.0f).toInt().toByte()
    }

    fun next(): Int = vertexI++

    fun line(i1: Int, i2: Int) {
        ensureIndexCapacity(2)

        val p = indicesPointer + indicesCount.toLong() * indexType.bytes
        putIndex(p, i1)
        putIndex(p + indexType.bytes, i2)

        indicesCount += 2
    }

    fun quad(i1: Int, i2: Int, i3: Int, i4: Int) {
        ensureIndexCapacity(6)

        val p = indicesPointer + indicesCount.toLong() * indexType.bytes
        val step = indexType.bytes.toLong()
        putIndex(p, i1)
        putIndex(p + step, i2)
        putIndex(p + step * 2L, i3)

        putIndex(p + step * 3L, i3)
        putIndex(p + step * 4L, i4)
        putIndex(p + step * 5L, i1)

        indicesCount += 6
    }

    fun triangle(i1: Int, i2: Int, i3: Int) {
        ensureIndexCapacity(3)

        val p = indicesPointer + indicesCount.toLong() * indexType.bytes
        val step = indexType.bytes.toLong()
        putIndex(p, i1)
        putIndex(p + step, i2)
        putIndex(p + step * 2L, i3)

        indicesCount += 3
    }

    fun ensureCapacity(vertexCount: Int, indexCount: Int) {
        if (vertexCount > 0) {
            val requiredBytes = (verticesPointer - verticesPointerStart) + vertexCount.toLong() * primitiveVerticesSize
            if (verticesPointerStart + requiredBytes > verticesPointerEnd) {
                growVertexBuffer(requiredBytes)
            }
        }
        if (indexCount > 0) {
            ensureIndexCapacity(indexCount)
        }
    }

    private fun ensureVertexBytes(bytes: Int) {
        if (verticesPointer + bytes > verticesPointerEnd) {
            growVertexBuffer((verticesPointer - verticesPointerStart) + bytes)
        }
    }

    private fun ensureIndexCapacity(additionalIndices: Int) {
        if (DEBUG && additionalIndices % primitiveIndicesCount != 0) {
            throw IllegalArgumentException("Unexpected amount of indices written to MeshBuilder.")
        }
        val required = indicesCount + additionalIndices
        if (required > indicesCapacity) {
            growIndexBuffer(required)
        }
    }

    private fun growVertexBuffer(minBytes: Long) {
        val current = vertices
        val initialBytes = primitiveVerticesSize.toLong() * INITIAL_VERTICES
        val targetBytes = if (current == null) {
            maxOf(initialBytes, minBytes)
        } else {
            maxOf(current.capacity().toLong() * 2L, minBytes)
        }
        val newSize = Math.toIntExact(targetBytes)
        val newVertices = BufferUtils.createByteBuffer(newSize)
        val offset = verticesPointer - verticesPointerStart
        if (current != null && offset > 0L) {
            memCopy(verticesPointerStart, memAddress0(newVertices), offset)
        }

        vertices = newVertices
        verticesPointerStart = memAddress0(newVertices)
        verticesPointer = verticesPointerStart + offset
        verticesPointerEnd = verticesPointerStart + newSize
    }

    private fun growIndexBuffer(minIndices: Int) {
        val current = indices
        val targetIndices = if (current == null) {
            maxOf(INITIAL_INDICES, minIndices)
        } else {
            maxOf(indicesCapacity * 2, minIndices)
        }
        val newBytes = Math.multiplyExact(targetIndices, indexType.bytes)
        val newIndices = BufferUtils.createByteBuffer(newBytes)
        if (current != null && indicesCount > 0) {
            memCopy(indicesPointer, memAddress0(newIndices), indicesCount.toLong() * indexType.bytes)
        }

        indices = newIndices
        indicesPointer = memAddress0(newIndices)
        indicesCapacity = targetIndices
    }

    private fun allocateBuffers(vertexCount: Int, indexCount: Int) {
        val vertexBytes = Math.multiplyExact(primitiveVerticesSize, vertexCount)
        val vBuf = BufferUtils.createByteBuffer(vertexBytes)
        vertices = vBuf
        verticesPointerStart = memAddress0(vBuf)
        verticesPointer = verticesPointerStart
        verticesPointerEnd = verticesPointerStart + vertexBytes

        val indexBytes = Math.multiplyExact(indexCount, indexType.bytes)
        val iBuf = BufferUtils.createByteBuffer(indexBytes)
        indices = iBuf
        indicesPointer = memAddress0(iBuf)
        indicesCapacity = indexCount
    }

    fun end() {
        if (!isBuilding) throw IllegalStateException("Mesh.end() called while not building.")
        isBuilding = false
    }

    fun getVertexBuffer(): GpuBuffer {
        val vBuf = vertices!!
        vBuf.position(0)
        vBuf.limit(getVerticesOffset())
        return RenderSystem.getDevice().createBuffer({ "Epsilon Mesh vertex buffer" }, GpuBuffer.USAGE_VERTEX, vBuf)
    }

    fun uploadVertexBuffer(encoder: CommandEncoder): GpuBufferSlice {
        val vBuf = vertices!!
        vBuf.position(0)
        vBuf.limit(getVerticesOffset())
        return encoder.transientMemory().uploadGpu(vBuf, primitiveVerticesSize.toLong(), GpuBuffer.USAGE_VERTEX)
    }

    fun getIndexBuffer(): GpuBuffer {
        val iBuf = indices!!
        iBuf.position(0)
        iBuf.limit(indicesCount * indexType.bytes)
        return RenderSystem.getDevice().createBuffer({ "Epsilon Mesh index buffer" }, GpuBuffer.USAGE_INDEX, iBuf)
    }

    fun uploadIndexBuffer(encoder: CommandEncoder): GpuBufferSlice {
        val iBuf = indices!!
        iBuf.position(0)
        iBuf.limit(indicesCount * indexType.bytes)
        return encoder.transientMemory().uploadGpu(iBuf, indexType.bytes.toLong(), GpuBuffer.USAGE_INDEX)
    }

    private fun getVerticesOffset(): Int = (verticesPointer - verticesPointerStart).toInt()

    private fun putIndex(pointer: Long, index: Int) {
        when (indexType) {
            IndexType.INT -> memPutInt(pointer, index)
            IndexType.SHORT -> {
                if (DEBUG && index !in 0..0xFFFF) {
                    throw IndexOutOfBoundsException("Index $index cannot be represented by $indexType.")
                }
                memPutShort(pointer, index.toShort())
            }
        }
    }

}
