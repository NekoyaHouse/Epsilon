package com.github.epsilon.graphics

import com.github.epsilon.assets.resources.ResourceLocationUtils
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.kernel.network.Http
import com.mojang.blaze3d.platform.NativeImage
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.GpuFormat
import com.mojang.renderpearl.api.textures.FilterMode
import com.mojang.renderpearl.api.textures.GpuSampler
import com.mojang.renderpearl.api.textures.GpuTexture
import com.mojang.renderpearl.api.textures.GpuTextureView
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite
import java.awt.image.BufferedImage
import java.io.IOException
import javax.imageio.ImageIO

open class PlayerHeadTexture private constructor(uploaded: Uploaded) :
    LuminTexture(uploaded.texture, uploaded.view, uploaded.sampler, true, false) {

    constructor(head: ByteArray) : this(upload(toNativeImage(head)))

    constructor() : this(upload(loadSteveHead()))

    private data class Uploaded(val texture: GpuTexture, val view: GpuTextureView, val sampler: GpuSampler)

    companion object {
        private fun toNativeImage(head: ByteArray): NativeImage {
            val image = NativeImage(8, 8, false)
            image.pixelBytes.put(head).rewind()
            return image
        }

        private fun loadSteveHead(): NativeImage {
            return try {
                mc.resourceManager
                    .getResourceOrThrow(ResourceLocationUtils.getIdentifier("textures/gui/steve.png"))
                    .open()
                    .use { stream -> NativeImage.read(stream) }
            } catch (_: IOException) {
                MissingTextureAtlasSprite.generateMissingImage()
            }
        }

        private fun upload(image: NativeImage): Uploaded {
            val device = RenderSystem.getDevice()
            val texture: GpuTexture = device.createTexture(
                "player-head",
                GpuTexture.USAGE_COPY_DST or GpuTexture.USAGE_TEXTURE_BINDING,
                GpuFormat.RGBA8_UNORM,
                image.width, image.height, 1, 1
            )
            image.writeToGpuTexture(device.createCommandEncoder(), texture)
            val view: GpuTextureView = device.createTextureView(texture)
            val sampler: GpuSampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)
            image.close()
            return Uploaded(texture, view, sampler)
        }

        fun downloadHead(url: String): ByteArray {
            val stream = Http.get(url).sendInputStream() ?: throw IOException("Failed to download skin image.")
            val skin: BufferedImage? = stream.use { input ->
                ImageIO.read(input)
            }

            if (skin == null) throw IOException("Failed to decode skin image.")

            return extractHead(skin)
        }

        fun decodeHead(png: ByteArray): ByteArray {
            val skin = ImageIO.read(png.inputStream()) ?: throw IOException("Failed to decode skin image.")
            return extractHead(skin)
        }

        private fun extractHead(skin: BufferedImage): ByteArray {
            val scale = (skin.width / 64).coerceAtLeast(1)
            val face = ByteArray(8 * 8 * 4)

            var i = 0
            for (y in 0 until 8) {
                for (x in 0 until 8) {
                    writeRgba(face, i, skin.getRGB((8 + x) * scale, (8 + y) * scale))
                    i += 4
                }
            }

            i = 0
            for (y in 0 until 8) {
                for (x in 0 until 8) {
                    val hx = (40 + x) * scale
                    val hy = (8 + y) * scale
                    if (hx < skin.width && hy < skin.height) {
                        val argb = skin.getRGB(hx, hy)
                        if ((argb ushr 24) != 0) writeRgba(face, i, argb)
                    }
                    i += 4
                }
            }

            return face
        }

        private fun writeRgba(target: ByteArray, offset: Int, argb: Int) {
            target[offset] = (argb ushr 16).toByte()
            target[offset + 1] = (argb ushr 8).toByte()
            target[offset + 2] = argb.toByte()
            target[offset + 3] = (argb ushr 24).toByte()
        }
    }
}
