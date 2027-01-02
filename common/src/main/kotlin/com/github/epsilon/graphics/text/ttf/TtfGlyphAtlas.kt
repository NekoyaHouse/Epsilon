package com.github.epsilon.graphics.text.ttf

import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.graphics.LuminTexture
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.GpuFormat
import com.mojang.renderpearl.api.buffers.GpuBuffer
import com.mojang.renderpearl.api.commands.CommandEncoder
import com.mojang.renderpearl.api.textures.FilterMode
import com.mojang.renderpearl.api.textures.GpuTexture
import net.minecraft.resources.Identifier
import net.minecraft.util.Mth
import org.lwjgl.system.MemoryUtil
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger

internal class TtfGlyphAtlas {

    val textureId: Identifier = Identifier.fromNamespaceAndPath("epsilon", "ttf_atlas/" + NEXT_TEXTURE_ID.andIncrement)
    val texture: LuminTexture
    val alphaTexture: LuminTexture

    private var currentX = 0
    private var currentY = 0
    private var currentRowHeight = 0
    private var destroyed = false

    init {
        val device = RenderSystem.getDevice()
        val msdfGpu = device.createTexture(
            { "Lumin-TtfGlyphAtlas" },
            GpuTexture.USAGE_TEXTURE_BINDING or GpuTexture.USAGE_COPY_DST,
            GpuFormat.RGBA8_UNORM,
            SIZE, SIZE, 1, 1
        )
        val alphaGpu = device.createTexture(
            { "Lumin-TtfGlyphAlphaAtlas" },
            GpuTexture.USAGE_TEXTURE_BINDING or GpuTexture.USAGE_COPY_DST,
            GpuFormat.R8_UNORM,
            SIZE, SIZE, 1, 1
        )
        val sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)

        texture =
            LuminTexture(msdfGpu, device.createTextureView(msdfGpu), sampler, closeTexture = true, closeSampler = false)
        alphaTexture = LuminTexture(
            alphaGpu,
            device.createTextureView(alphaGpu),
            sampler,
            closeTexture = true,
            closeSampler = false
        )
        clearTexture(msdfGpu)
        clearTexture(alphaGpu)
        // 仅 MSDF 纹理需要暴露给原版 RenderSetup("Sampler0")；alpha 纹理仅由 Canvas2D 直接绑定。
        mc.textureManager.registerProvider(textureId, texture.toProvider())
    }

    /** 尝试将字形写入图集；空间不足时返回 null。 */
    fun appendGlyph(glyph: TtfGlyph.Rasterized): GlyphUV? {
        val cellWidth = glyph.width + GLYPH_GUTTER * 2
        val cellHeight = glyph.height + GLYPH_GUTTER * 2

        if (currentX + cellWidth > SIZE) {
            currentX = 0
            currentY += currentRowHeight
            currentRowHeight = 0
        }
        if (currentY + cellHeight > SIZE) {
            return null
        }

        val glyphX = currentX + GLYPH_GUTTER
        val glyphY = currentY + GLYPH_GUTTER

        uploadToTexture(texture.texture, glyph.msdfData, glyphX, glyphY, glyph.width, glyph.height)
        uploadToTexture(alphaTexture.texture, glyph.alphaData, glyphX, glyphY, glyph.width, glyph.height)

        val uv = GlyphUV(
            glyphX.toFloat() / SIZE,
            glyphY.toFloat() / SIZE,
            (glyphX + glyph.width).toFloat() / SIZE,
            (glyphY + glyph.height).toFloat() / SIZE
        )

        currentX += cellWidth
        currentRowHeight = maxOf(currentRowHeight, cellHeight)
        return uv
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        mc.textureManager.release(textureId)
        texture.close()
        alphaTexture.close()
    }

    data class GlyphUV(val u0: Float, val v0: Float, val u1: Float, val v1: Float)

    private companion object {
        const val SIZE = 1024
        const val GLYPH_GUTTER = 2

        /** Vulkan 要求 bufferOffset 为格式 texel block size 的倍数，取 4 同时覆盖 R8（1）与 RGBA8（4）。 */
        const val STAGING_ALIGNMENT = 4L
        val NEXT_TEXTURE_ID = AtomicInteger()

        fun clearTexture(texture: GpuTexture) {
            val byteSize = SIZE * SIZE * texture.format.blockSize()
            val pixels = MemoryUtil.memCalloc(byteSize)
            try {
                uploadToTexture(texture, pixels, 0, 0, SIZE, SIZE)
            } finally {
                MemoryUtil.memFree(pixels)
            }
        }

        /**
         * 上传一段像素数据到 atlas 纹理。
         *
         * Vulkan 下 `VkBufferImageCopy.bufferOffset` 必须是目标格式 texel block size 的倍数
         * （VUID-vkCmdCopyBufferToImage-dstImage-07975），而 blaze3d 的
         * `writeToTexture(GpuTexture, ByteBuffer, ...)` 固定按 alignment = 1 申请 staging，
         * 且暂存区游标按原始长度前进。R8 字形宽高不保证 4 字节对齐，游标错位会导致后续
         * RGBA8 纹理上传拿到非法 bufferOffset。因此 Vulkan 下自行申请 4 字节对齐的暂存区。
         */
        fun uploadToTexture(
            texture: GpuTexture,
            data: ByteBuffer,
            destX: Int,
            destY: Int,
            width: Int,
            height: Int
        ) {
            val encoder: CommandEncoder = RenderSystem.getDevice().createCommandEncoder()
            if (!LuminRenderSystem.IS_VULKAN_BACKEND) {
                encoder.writeToTexture(texture, data, 0, 0, destX, destY, width, height)
                return
            }

            val stagingSize = Mth.roundToward(data.remaining().toLong(), STAGING_ALIGNMENT)
            encoder.transientMemory().allocateStaging(stagingSize, STAGING_ALIGNMENT, GpuBuffer.USAGE_COPY_SRC)
                .use { staging ->
                    MemoryUtil.memCopy(
                        MemoryUtil.memAddress(data),
                        MemoryUtil.memAddress(staging.data),
                        data.remaining().toLong()
                    )
                    encoder.copyBufferToTexture(
                        staging.slice,
                        0, 0,
                        width, height,
                        texture,
                        destX, destY,
                        width, height,
                        0, 0
                    )
                }
        }
    }
}
