package com.github.epsilon.graphics.render2d

import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.graphics.LuminTexture
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.textures.FilterMode
import com.mojang.renderpearl.api.textures.GpuTextureView
import net.minecraft.client.gui.render.GuiItemAtlas
import net.minecraft.client.gui.render.pip.OversizedItemRenderer
import net.minecraft.client.renderer.item.TrackingItemStackRenderState
import net.minecraft.client.renderer.state.gui.BlitRenderState
import net.minecraft.client.renderer.state.gui.GuiItemRenderState
import net.minecraft.client.renderer.state.gui.GuiRenderState
import net.minecraft.client.renderer.state.gui.pip.OversizedItemRenderState
import net.minecraft.world.item.ItemDisplayContext
import org.joml.Matrix3x2f
import java.awt.Color
import java.util.*
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Canvas 的原版物品模型桥接。普通模型使用 GuiItemAtlas，超大模型使用原版 PIP；
 * 图集槽位与 PIP 纹理分辨率按本批次最大的 Canvas 目标尺寸选择，避免放大物品被低分辨率纹理拉伸；
 * 这里只准备纹理，最终合成仍进入 Canvas 的有序队列。所有 GPU 操作在渲染线程执行。
 */
internal class CanvasItemAtlas(private val metrics: TextMetrics) : AutoCloseable {
    private var atlas: GuiItemAtlas? = null
    private var atlasSlotSize = 0
    private var generation = Long.MIN_VALUE
    private var frame = Long.MIN_VALUE
    private var guiScale = Double.NaN
    private val identities = HashSet<Any>()
    private val oversized = HashMap<OversizedKey, LargeItem>()

    private data class OversizedKey(
        val modelIdentity: Any,
        val resolutionScale: Int,
        val boundsWidth: Int,
        val boundsHeight: Int,
    )

    private class LargeItem(val renderer: OversizedItemRenderer, var frame: Long)

    private class StaticTrackingItemStackRenderState : TrackingItemStackRenderState() {
        override fun isAnimated(): Boolean = false
    }

    fun prepare(
        items: List<Render2DCommand.Item>,
        targetSizes: Map<Render2DCommand.Item, Float> = emptyMap(),
    ): Map<Render2DCommand.Item, List<Render2DCommand>> {
        val nextFrame = LuminRenderSystem.getRenderFrameId()
        val scale = LuminRenderSystem.getGuiScale()
        if (generation != Render2DResources.generation || guiScale != scale) {
            close()
            generation = Render2DResources.generation
            guiScale = scale
        }
        if (frame != nextFrame) {
            atlas?.endFrame()
            identities.clear()
            val iterator = oversized.values.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                if (entry.frame < frame) {
                    entry.renderer.close()
                    iterator.remove()
                }
            }
            frame = nextFrame
        }

        val states = items.map { command ->
            val state =
                if (command.animated) TrackingItemStackRenderState() else StaticTrackingItemStackRenderState()
            val owner = command.owner ?: mc.player
            mc.itemModelResolver.updateForTopItem(
                state, command.stack, ItemDisplayContext.GUI, owner?.level() ?: mc.level, owner, command.seed
            )
            val guiItem = GuiItemRenderState(Matrix3x2f(), state, 0, 0, null)
            if (guiItem.oversizedItemBounds() == null) identities.add(state.modelIdentity)
            command to guiItem
        }
        val result = IdentityHashMap<Render2DCommand.Item, List<Render2DCommand>>()
        // 同一图集共享纹理引用，令相邻物品能够合并为一个纹理批次。
        val textures = IdentityHashMap<GpuTextureView, LuminTexture>()
        fun borrowed(view: GpuTextureView) = textures.getOrPut(view) {
            LuminTexture(
                view.texture(),
                view,
                RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST),
                false,
                false
            )
        }

        val projection = RenderSystem.getProjectionMatrixBuffer()
        val projectionType = RenderSystem.getProjectionType()
        val modelView = RenderSystem.getModelViewStack()
        modelView.pushMatrix().identity()
        try {
            // 原版按 slotTextureSize 栅格化每个图集槽位；按本批次最大的 Canvas 目标尺寸取分辨率，
            // 避免放大后的物品从固定 16px 槽位拉伸。
            val largestItem = states.asSequence()
                .filter { (_, state) -> state.oversizedItemBounds() == null }
                .maxOfOrNull { (command, _) ->
                    targetSizes[command] ?: maxOf(command.bounds.width, command.bounds.height)
                }
                ?: 16f
            val slotSize = maxOf(1, ceil(maxOf(16f, largestItem) * scale).toInt())
            if (identities.isNotEmpty()) prepareAtlas(slotSize)
            for ((command, state) in states) {
                val commands = ArrayList<Render2DCommand>()
                val bounds = state.oversizedItemBounds()
                if (bounds == null) {
                    atlas?.getOrUpdate(state.itemStackRenderState())?.let { slot ->
                        commands.add(
                            texture(
                                command,
                                borrowed(slot.textureView()),
                                command.bounds,
                                slot.u0(),
                                slot.v0(),
                                slot.u1(),
                                slot.v1()
                            )
                        )
                    }
                } else {
                    // PIP 纹理尺寸由模型边界决定，同样按 Canvas 目标尺寸提升分辨率；
                    // 不同目标尺寸使用独立渲染器，避免复用已被当前批次引用的纹理后重新调整大小。
                    val resolutionScale = maxOf(
                        1,
                        ceil(
                            scale * maxOf(
                                16f,
                                targetSizes[command] ?: maxOf(command.bounds.width, command.bounds.height)
                            ) / 16f
                        ).toInt()
                    )
                    val entry = oversized.getOrPut(
                        OversizedKey(
                            state.itemStackRenderState().modelIdentity,
                            resolutionScale,
                            bounds.right() - bounds.left(),
                            bounds.bottom() - bounds.top(),
                        )
                    ) { LargeItem(OversizedItemRenderer(), frame) }
                    entry.frame = frame
                    val gui = GuiRenderState()
                    val pip =
                        OversizedItemRenderState(state, bounds.left(), bounds.top(), bounds.right(), bounds.bottom())
                    entry.renderer.prepare(
                        pip,
                        gui,
                        mc.gameRenderer.featureRenderDispatcher(),
                        resolutionScale
                    )
                    gui.forEachElement({ element ->
                        if (element is BlitRenderState) {
                            val size = command.bounds.width / 16f
                            val area = Render2DBounds.of(
                                command.bounds.x + element.x0() * size, command.bounds.y + element.y0() * size,
                                (element.x1() - element.x0()) * size, (element.y1() - element.y0()) * size
                            )
                            commands.add(
                                texture(
                                    command, borrowed(checkNotNull(element.textureSetup().texure0())), area,
                                    element.u0(), element.v0(), element.u1(), element.v1()
                                )
                            )
                        }
                    }, GuiRenderState.TraverseRange.ALL)
                }
                if (command.decorations) decorate(command, commands)
                result[command] = commands
            }
        } finally {
            modelView.popMatrix()
            if (projection != null) RenderSystem.setProjectionMatrix(projection, projectionType)
        }
        return result
    }

    private fun prepareAtlas(slotSize: Int) {
        val existing = atlas
        val size = GuiItemAtlas.computeTextureSizeFor(slotSize, identities.size)
        if (existing != null && atlasSlotSize == slotSize) {
            if (existing.tryPrepareFor(identities) || existing.textureSize() == size) return
        }
        existing?.close()
        atlas = GuiItemAtlas(mc.gameRenderer.featureRenderDispatcher(), size, slotSize)
        atlasSlotSize = slotSize
    }

    private fun texture(
        item: Render2DCommand.Item, texture: LuminTexture, bounds: Render2DBounds,
        u0: Float, v0: Float, u1: Float, v1: Float,
    ) = Render2DCommand.Texture(
        item.layer, item.sequence, bounds, item.scissor, Render2DTexture.LuminRef(texture),
        0f, 0f, 0f, 0f, u0, v0, u1, v1, item.color, 0f, 0f, 0f, premultipliedAlpha = true
    )

    /** 与 GuiGraphicsExtractor.itemDecorations 相同的位置和顺序，数量使用 Canvas 字体。 */
    private fun decorate(item: Render2DCommand.Item, output: MutableList<Render2DCommand>) {
        val stack = item.stack
        val size = item.bounds.width / 16f
        fun rect(x: Float, y: Float, width: Float, height: Float, color: Color) {
            val tint = Color(
                color.red * item.color.red / 255, color.green * item.color.green / 255,
                color.blue * item.color.blue / 255, color.alpha * item.color.alpha / 255
            )
            output.add(
                Render2DCommand.Rect(
                    item.layer, item.sequence, Render2DBounds.of(
                        item.bounds.x + x * size, item.bounds.y + y * size, width * size, height * size
                    ), item.scissor, tint, tint, tint, tint
                )
            )
        }
        if (stack.isBarVisible) {
            rect(2f, 13f, 13f, 2f, Color.BLACK)
            rect(2f, 13f, stack.barWidth.toFloat(), 1f, Color(stack.barColor))
        }
        val cooldown =
            mc.player?.cooldowns?.getCooldownPercent(stack, mc.deltaTracker.getGameTimeDeltaPartialTick(true)) ?: 0f
        if (cooldown > 0f) {
            val top = floor(16f * (1f - cooldown))
            rect(0f, top, 16f, ceil(16f * cooldown), Color(255, 255, 255, 127))
        }
        if (stack.count != 1 || item.countText != null) {
            val text = item.countText ?: stack.count.toString()
            val fontSize = size * 6.4f
            val width = metrics.getWidth(text, fontSize)
            val x = item.bounds.x + 17f * size - width
            val y = item.bounds.y + 9f * size
            val bounds = Render2DBounds.of(x, y, width, metrics.getHeight(fontSize))
            output.add(
                Render2DCommand.Text(
                    item.layer, item.sequence, bounds.copy(x = x + size, y = y + size), item.scissor,
                    text, x + size, y + size, fontSize, Color(0, 0, 0, item.color.alpha), null, 0f, 0f, 0f
                )
            )
            output.add(
                Render2DCommand.Text(
                    item.layer, item.sequence, bounds, item.scissor,
                    text, x, y, fontSize, item.color, null, 0f, 0f, 0f
                )
            )
        }
    }

    override fun close() {
        atlas?.close()
        atlas = null
        atlasSlotSize = 0
        oversized.values.forEach { it.renderer.close() }
        oversized.clear()
        identities.clear()
        frame = Long.MIN_VALUE
    }
}
