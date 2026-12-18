package com.github.epsilon.modules.impl.render.deltaforce

import com.github.epsilon.Constants
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.mojang.blaze3d.platform.NativeImage
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.textures.FilterMode
import net.minecraft.client.renderer.pipeline.RenderPipelines
import net.minecraft.client.renderer.pipeline.variant.EntityRenderPipelineVariant
import net.minecraft.client.renderer.rendertype.RenderSetup
import net.minecraft.client.renderer.rendertype.RenderType
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.texture.ExternalTextureProvider
import net.minecraft.client.renderer.texture.TextureResources
import net.minecraft.resources.Identifier
import java.io.DataInputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger

internal class KnifeTextureLoader(
    private val data: KnifeData,
) : AutoCloseable {

    private val generation = GENERATION.incrementAndGet()
    private val pending = LinkedHashMap<Path, NativeImage>()
    private val uploaded = HashMap<Path, Identifier>()
    private val uploadedResources = ArrayList<TextureResources>()
    private val basePaths = HashMap<String, Path>()
    private val emissionPaths = HashMap<String, Path>()
    private val baseRenderTypes = HashMap<String, RenderType>()
    private val emissionRenderTypes = HashMap<String, RenderType>()
    private val outlineRenderTypes = HashMap<String, RenderType>()

    private var lastUploadNanos = 0L
    private var closed = false

    init {
        try {
            for (model in data.allModels()) {
                for (mesh in model.meshes) {
                    val base = data.resolveTexture(mesh.material)
                        ?: throw IOException("Missing knife material: ${mesh.material}")
                    val effect = data.materialEffect(mesh.material)
                    basePaths[mesh.material] = base
                    decodePng(base, forceOpaque = !effect.baseAlphaIsOpacity && !effect.translucent)

                    val emission = data.resolveEmissionTexture(mesh.material)
                    if (emission != null) {
                        decodePng(emission, forceOpaque = false)
                        emissionPaths[mesh.material] = emission
                    }
                }
            }
        } catch (error: Exception) {
            pending.values.forEach(NativeImage::close)
            pending.clear()
            if (error is IOException) throw error
            throw IOException("Cannot prepare knife textures", error)
        }
    }

    fun prepareFrame(): Boolean {
        if (closed) return false
        if (pending.isEmpty()) return true

        val now = System.nanoTime()
        if (now - lastUploadNanos < UPLOAD_INTERVAL_NANOS) return false
        lastUploadNanos = now

        val iterator = pending.entries.iterator()
        val (path, image) = iterator.next()
        iterator.remove()

        val id = Identifier.fromNamespaceAndPath(
            Constants.MOD_ID,
            "knife-cache/${data.id}/$generation/${uploaded.size}",
        )
        val resources = image.use { pixels ->
            TextureResources.from2dImage(
                { "Epsilon knife ${data.id}" },
                pixels,
                RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR),
            )
        }
        mc.textureManager.registerProvider(id, ExternalTextureProvider(resources))
        uploadedResources.add(resources)
        uploaded[path] = id
        if (pending.isEmpty()) {
            buildRenderTypeCache()
        }
        return pending.isEmpty()
    }

    fun progress(): Float {
        if (closed) return 0f
        val total = uploaded.size + pending.size
        return if (total == 0) 1f else uploaded.size.toFloat() / total.toFloat()
    }

    fun baseRenderType(material: String): RenderType? = baseRenderTypes[material]

    fun emissionRenderType(material: String): RenderType? = emissionRenderTypes[material]

    fun outlineRenderType(material: String): RenderType? = outlineRenderTypes[material]

    override fun close() {
        if (closed) return
        closed = true
        pending.values.forEach(NativeImage::close)
        pending.clear()
        baseRenderTypes.clear()
        emissionRenderTypes.clear()
        outlineRenderTypes.clear()
        uploaded.values.forEach { id -> mc.textureManager.release(id) }
        uploaded.clear()
        uploadedResources.forEach(TextureResources::close)
        uploadedResources.clear()
    }

    private fun buildRenderTypeCache() {
        baseRenderTypes.clear()
        emissionRenderTypes.clear()
        outlineRenderTypes.clear()
        for ([material, path] in basePaths) {
            val texture = uploaded[path] ?: continue
            val effect = data.materialEffect(material)
            baseRenderTypes[material] = when {
                "screen" in material -> createUnsortedEmissiveRenderType(texture)
                effect.translucent -> RenderTypes.entityTranslucent(texture)
                else -> RenderTypes.entityCutout(texture)
            }
            outlineRenderTypes[material] = RenderTypes.outline(texture)
        }
        for ([material, path] in emissionPaths) {
            val texture = uploaded[path] ?: continue
            emissionRenderTypes[material] = createUnsortedEmissiveRenderType(texture)
        }
    }

    private fun decodePng(path: Path, forceOpaque: Boolean) {
        if (pending.containsKey(path)) return
        DataInputStream(Files.newInputStream(path)).use { header ->
            if (header.readLong() != PNG_SIGNATURE) {
                throw IOException("Invalid PNG signature: ${path.fileName}")
            }
            header.skipNBytes(8)
            val width = header.readInt()
            val height = header.readInt()
            if (width !in 1..MAX_TEXTURE_SIZE || height !in 1..MAX_TEXTURE_SIZE) {
                throw IOException("Knife texture dimensions outside limits: ${width}x$height")
            }
        }
        val image = Files.newInputStream(path).use { input ->
            NativeImage.read(input)
        }
        if (forceOpaque) {
            val width = image.width
            val height = image.height
            for (y in 0 until height) {
                for (x in 0 until width) {
                    val argb = image.getPixel(x, y)
                    if ((argb ushr 24) != 0xFF) {
                        image.setPixel(x, y, argb or (0xFF shl 24))
                    }
                }
            }
        }
        pending[path] = image
    }

    companion object {
        private val GENERATION = AtomicInteger()
        private const val PNG_SIGNATURE = 0x89504e470d0a1a0aUL.toLong()
        private const val MAX_TEXTURE_SIZE = 4096
        private const val UPLOAD_INTERVAL_NANOS = 12_000_000L

        private fun createUnsortedEmissiveRenderType(texture: Identifier): RenderType = RenderType.create(
            "epsilon_knife_emissive",
            RenderSetup.builder { stage ->
                RenderPipelines.entity(
                    RenderPipelines.EntityParameters(EntityRenderPipelineVariant.TRANSLUCENT_EMISSIVE, stage)
                )
            }
                .withTexture("Sampler0", texture)
                .useOverlay()
                .setOutline(RenderSetup.OutlineProperty.NONE)
                .createRenderSetup(),
        )
    }
}
