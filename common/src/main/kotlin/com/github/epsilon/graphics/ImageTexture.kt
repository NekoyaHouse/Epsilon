package com.github.epsilon.graphics

import com.mojang.blaze3d.platform.NativeImage
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.GpuFormat
import com.mojang.renderpearl.api.textures.FilterMode
import com.mojang.renderpearl.api.textures.GpuSampler
import com.mojang.renderpearl.api.textures.GpuTexture
import com.mojang.renderpearl.api.textures.GpuTextureView
import java.io.ByteArrayInputStream

class ImageTexture private constructor(uploaded: Uploaded) :
    LuminTexture(uploaded.texture, uploaded.view, uploaded.sampler, true, false) {

    val width: Int = uploaded.width
    val height: Int = uploaded.height

    constructor(bytes: ByteArray) : this(upload(NativeImage.read(ByteArrayInputStream(bytes))))

    private data class Uploaded(
        val texture: GpuTexture,
        val view: GpuTextureView,
        val sampler: GpuSampler,
        val width: Int,
        val height: Int,
    )

    companion object {
        private fun upload(image: NativeImage): Uploaded {
            val width = image.width
            val height = image.height
            val device = RenderSystem.getDevice()
            val texture: GpuTexture = device.createTexture(
                "remote-image",
                GpuTexture.USAGE_COPY_DST or GpuTexture.USAGE_TEXTURE_BINDING,
                GpuFormat.RGBA8_UNORM,
                width, height, 1, 1
            )
            image.writeToGpuTexture(device.createCommandEncoder(), texture)
            val view: GpuTextureView = device.createTextureView(texture)
            val sampler: GpuSampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)
            image.close()
            return Uploaded(texture, view, sampler, width, height)
        }
    }
}
