package com.github.epsilon.kernel.render

import com.github.epsilon.events.impl.Render3DEvent
import com.github.epsilon.graphics.render3d.Renderer3D
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.kernel.jvm.NonNullContext
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import net.minecraft.client.model.Model
import net.minecraft.client.model.`object`.crystal.EndCrystalModel
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.SubmitNodeStorage
import net.minecraft.client.renderer.entity.EndCrystalRenderer
import net.minecraft.client.renderer.entity.EntityRenderer
import net.minecraft.client.renderer.entity.state.EndCrystalRenderState
import net.minecraft.client.renderer.entity.state.EntityRenderState
import net.minecraft.client.renderer.rendertype.RenderType
import net.minecraft.client.renderer.texture.UvMapping
import net.minecraft.util.Mth
import net.minecraft.world.entity.Entity
import java.awt.Color

object WireframeEntityRenderer {

    private val matrices = PoseStack()
    private val interceptStorage = InterceptingStorage()

    private var renderer: Renderer3D? = null
    private var sideColor: Color = Color.WHITE
    private var lineColor: Color = Color.WHITE
    private var renderSides: Boolean = true
    private var renderLines: Boolean = true
    private var lineWidth: Float = 1.0f
    private var spinSpeed: Float = 1.0f
    private var floatSpeed: Float = 1.0f
    private var offsetX: Double = 0.0
    private var offsetY: Double = 0.0
    private var offsetZ: Double = 0.0

    context(nn: NonNullContext)
    fun render(
        event: Render3DEvent,
        renderer: Renderer3D = event.renderer,
        entity: Entity,
        scale: Double,
        sideColor: Color,
        lineColor: Color,
        lineWidth: Float = 1.0f,
        renderSides: Boolean = sideColor.alpha > 0,
        renderLines: Boolean = lineColor.alpha > 0,
        spinSpeed: Float = 1.0f,
        floatSpeed: Float = 1.0f,
    ) {
        this.renderer = renderer
        this.sideColor = sideColor
        this.lineColor = lineColor
        this.renderSides = renderSides
        this.renderLines = renderLines
        this.lineWidth = lineWidth
        this.spinSpeed = spinSpeed
        this.floatSpeed = floatSpeed

        val tickDelta =
            if (nn.level.tickRateManager().isFrozen) 1.0f else mc.gameRenderer.gameRenderState().levelRenderState.worldPartialTicks

        offsetX = Mth.lerp(tickDelta.toDouble(), entity.xOld, entity.x)
        offsetY = Mth.lerp(tickDelta.toDouble(), entity.yOld, entity.y)
        offsetZ = Mth.lerp(tickDelta.toDouble(), entity.zOld, entity.z)

        @Suppress("UNCHECKED_CAST")
        val entityRenderer = mc.entityRenderDispatcher.getRenderer(entity) as EntityRenderer<Entity, EntityRenderState>
        val state = entityRenderer.createRenderState(entity, tickDelta)

        val entityOffset = entityRenderer.getRenderOffset(state)
        offsetX += entityOffset.x
        offsetY += entityOffset.y
        offsetZ += entityOffset.z

        matrices.pushPose()
        try {
            matrices.scale(scale.toFloat(), scale.toFloat(), scale.toFloat())
            entityRenderer.submit(
                state,
                matrices,
                interceptStorage,
                mc.gameRenderer.gameRenderState().levelRenderState.cameraRenderState
            )
        } finally {
            matrices.popPose()
            interceptStorage.clear()
            this.renderer = null
        }
    }

    private class InterceptingStorage : SubmitNodeStorage() {
        private val vertexConsumer = MyVertexConsumer()

        override fun <S : Any> submitModel(
            model: Model<in S>,
            state: S,
            poseStack: PoseStack,
            renderType: RenderType,
            lightCoords: Int,
            overlayCoords: Int,
            tintedColor: Int,
            uvMapping: UvMapping?,
            outlineColor: Int,
        ) {
            if (renderType.isOutline) return

            if (model is EndCrystalModel && state is EndCrystalRenderState && (spinSpeed != 1.0f || floatSpeed != 1.0f)) {
                val ageInTicks = state.ageInTicks
                state.ageInTicks = ageInTicks * spinSpeed
                model.setupAnim(state)
                model.outerGlass.y += (EndCrystalRenderer.getY(ageInTicks * floatSpeed) - EndCrystalRenderer.getY(state.ageInTicks)) * 8.0f
                state.ageInTicks = ageInTicks
            } else {
                model.setupAnim(state)
            }
            model.renderToBuffer(poseStack, vertexConsumer, lightCoords, overlayCoords, tintedColor)
        }

        override fun submitCustomGeometry(
            poseStack: PoseStack,
            renderType: RenderType,
            customGeometryRenderer: SubmitNodeCollector.CustomGeometryRenderer,
        ) {
            if (renderType.isOutline) return
            customGeometryRenderer.render(poseStack.last(), vertexConsumer)
        }

        fun clear() {
            vertexConsumer.reset()
            submitsPerOrder.clear()
        }
    }

    private class MyVertexConsumer : VertexConsumer {
        private val xs = FloatArray(4)
        private val ys = FloatArray(4)
        private val zs = FloatArray(4)
        private var i = 0

        override fun addVertex(x: Float, y: Float, z: Float): VertexConsumer {
            xs[i] = x
            ys[i] = y
            zs[i] = z
            if (++i == 4) {
                val r = renderer
                if (r != null) {
                    val x0 = offsetX + xs[0]
                    val y0 = offsetY + ys[0]
                    val z0 = offsetZ + zs[0]
                    val x1 = offsetX + xs[1]
                    val y1 = offsetY + ys[1]
                    val z1 = offsetZ + zs[1]
                    val x2 = offsetX + xs[2]
                    val y2 = offsetY + ys[2]
                    val z2 = offsetZ + zs[2]
                    val x3 = offsetX + xs[3]
                    val y3 = offsetY + ys[3]
                    val z3 = offsetZ + zs[3]
                    if (renderLines) {
                        r.sideLines(x0, y0, z0, x1, y1, z1, x2, y2, z2, x3, y3, z3, lineColor, lineWidth)
                    }
                    if (renderSides) {
                        r.quad(x0, y0, z0, x1, y1, z1, x2, y2, z2, x3, y3, z3, sideColor)
                    }
                }
                i = 0
            }
            return this
        }

        override fun setColor(r: Int, g: Int, b: Int, a: Int): VertexConsumer = this
        override fun setColor(argb: Int): VertexConsumer = this
        override fun setUv(u: Float, v: Float): VertexConsumer = this
        override fun setUv1(u: Int, v: Int): VertexConsumer = this
        override fun setUv2(u: Int, v: Int): VertexConsumer = this
        override fun setUv3(u: Float, v: Float): VertexConsumer = this
        override fun setNormal(x: Float, y: Float, z: Float): VertexConsumer = this
        override fun setLineWidth(w: Float): VertexConsumer = this

        fun reset() {
            i = 0
        }
    }
}
