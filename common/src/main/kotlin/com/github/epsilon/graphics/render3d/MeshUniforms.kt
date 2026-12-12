package com.github.epsilon.graphics.render3d

import com.mojang.blaze3d.buffers.Std140Builder
import com.mojang.blaze3d.buffers.Std140SizeCalculator
import com.mojang.renderpearl.api.buffers.GpuBuffer
import com.mojang.renderpearl.api.buffers.GpuBufferSlice
import net.minecraft.client.renderer.DynamicGpuDataStorage
import net.minecraft.client.renderer.DynamicGpuDataStorageMapped
import org.joml.Matrix4fc
import java.nio.ByteBuffer

object MeshUniforms {

    val SIZE: Int = Std140SizeCalculator()
        .putMat4f()
        .putMat4f()
        .get()

    private val data = Data()
    private var storage: DynamicGpuDataStorage<Data>? = null

    private fun getStorage(): DynamicGpuDataStorage<Data> {
        return storage ?: DynamicGpuDataStorageMapped<Data>(
            "Epsilon - Mesh UBO",
            SIZE,
            GpuBuffer.USAGE_UNIFORM,
            16
        ).also { storage = it }
    }

    fun flipFrame() {
        storage?.endFrame()
    }

    fun close() {
        storage?.close()
        storage = null
    }

    fun write(proj: Matrix4fc, modelView: Matrix4fc): GpuBufferSlice {
        data.proj = proj
        data.modelView = modelView
        return getStorage().writeData(data)
    }

    private class Data : DynamicGpuDataStorage.DynamicGpuData {
        lateinit var proj: Matrix4fc
        lateinit var modelView: Matrix4fc

        override fun write(buffer: ByteBuffer) {
            Std140Builder.intoBuffer(buffer)
                .putMat4f(proj)
                .putMat4f(modelView)
        }

        override fun equals(other: Any?): Boolean = false
    }
}
