package com.github.epsilon.kernel.render

import com.github.epsilon.assets.resources.ResourceLocationUtils
import com.github.epsilon.graphics.immediate.LuminImmediateRenderer
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.kernel.jvm.runSafe
import com.github.epsilon.modules.impl.render.AntiAlias
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import com.mojang.renderpearl.api.pipeline.*
import net.minecraft.client.model.Model
import net.minecraft.client.model.`object`.crystal.EndCrystalModel
import net.minecraft.client.renderer.RenderPipelines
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
import org.joml.Matrix4f
import java.awt.Color

object WireframeEntityRenderer {

    private val modelPoseStack = PoseStack()
    private val submitNodeStorage = WireframeSubmitNodeStorage()
    private val vertexConsumer = WireframeVertexConsumer()

    private val SIDES_PIPELINE = RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
        .withLocation(ResourceLocationUtils.getIdentifier("pipeline/wireframe_entity_sides"))
        .withDepthStencilState(DepthStencilState(CompareOp.ALWAYS_PASS, false))
        .withCull(false)
        .build()

    private val LINES_PIPELINE = RenderPipeline.builder(RenderPipelines.LINES_SNIPPET)
        .withLocation(ResourceLocationUtils.getIdentifier("pipeline/wireframe_entity_lines"))
        .withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT))
        .withDepthStencilState(DepthStencilState(CompareOp.ALWAYS_PASS, false))
        .withCull(false)
        .build()

    private val SIDES_DEPTH_PIPELINE = RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
        .withLocation(ResourceLocationUtils.getIdentifier("pipeline/wireframe_entity_sides_depth"))
        .withDepthStencilState(DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
        .withCull(false)
        .build()

    private val LINES_DEPTH_PIPELINE = RenderPipeline.builder(RenderPipelines.LINES_SNIPPET)
        .withLocation(ResourceLocationUtils.getIdentifier("pipeline/wireframe_entity_lines_depth"))
        .withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT))
        .withDepthStencilState(DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
        .withCull(false)
        .build()

    private val DEBUG_LINES_PIPELINE = RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
        .withLocation(ResourceLocationUtils.getIdentifier("pipeline/wireframe_entity_debug_lines"))
        .withPrimitiveTopology(PrimitiveTopology.DEBUG_LINES)
        .withDepthStencilState(DepthStencilState(CompareOp.ALWAYS_PASS, false))
        .withCull(false)
        .build()

    private val DEBUG_LINES_DEPTH_PIPELINE = RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
        .withLocation(ResourceLocationUtils.getIdentifier("pipeline/wireframe_entity_debug_lines_depth"))
        .withPrimitiveTopology(PrimitiveTopology.DEBUG_LINES)
        .withDepthStencilState(DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
        .withCull(false)
        .build()

    private var sideColor: Color = Color.WHITE
    private var lineColor: Color = Color.WHITE
    private var lineWidth: Float = 1.0f
    private var spinSpeed: Float = 1.0f
    private var floatSpeed: Float = 1.0f

    private var sidesBuilder: LuminImmediateRenderer.PosColorQuads? = null
    private var linesBuilder: LuminImmediateRenderer.Lines? = null
    private var debugLinesBuilder: LuminImmediateRenderer.DebugLines? = null

    private var drawMatrix: Matrix4f? = null
    private var linePose: PoseStack.Pose? = null

    private var offsetX: Double = 0.0
    private var offsetY: Double = 0.0
    private var offsetZ: Double = 0.0

    fun beginBatch(renderStack: PoseStack, throughWalls: Boolean = true, useDebugLines: Boolean = false) {
        if (isBatching()) {
            throw IllegalStateException("Wireframe entity renderer is already batching")
        }
        beginDraw(renderStack, throughWalls, useDebugLines)
    }

    fun endBatch() {
        if (isBatching()) AntiAlias.render { endDraw() }
    }

    fun render(
        renderStack: PoseStack,
        entity: Entity,
        scale: Double,
        sideColor: Color,
        lineColor: Color,
        lineWidth: Float,
        spinSpeed: Float = 1.0f,
        floatSpeed: Float = 1.0f,
        useDebugLines: Boolean = false,
    ) {
        var startedBatch = false
        if (!isBatching()) {
            beginBatch(renderStack, useDebugLines = useDebugLines)
            startedBatch = true
        }

        val partialTick = runSafe {
            if (level.tickRateManager().isFrozen) 1.0f
            else mc.deltaTracker.getGameTimeDeltaPartialTick(true)
        }
        if (partialTick != null) {
            renderEntity(entity, scale, sideColor, lineColor, lineWidth, spinSpeed, floatSpeed, partialTick)
        }

        if (startedBatch) {
            endBatch()
        }
    }

    private fun renderEntity(
        entity: Entity,
        scale: Double,
        sideColor: Color,
        lineColor: Color,
        lineWidth: Float,
        spinSpeed: Float,
        floatSpeed: Float,
        partialTick: Float,
    ) {
        this.sideColor = sideColor
        this.lineColor = lineColor
        this.lineWidth = lineWidth
        this.spinSpeed = spinSpeed
        this.floatSpeed = floatSpeed

        offsetX = Mth.lerp(partialTick.toDouble(), entity.xOld, entity.x)
        offsetY = Mth.lerp(partialTick.toDouble(), entity.yOld, entity.y)
        offsetZ = Mth.lerp(partialTick.toDouble(), entity.zOld, entity.z)

        @Suppress("UNCHECKED_CAST")
        val renderer = mc.entityRenderDispatcher.getRenderer(entity) as EntityRenderer<Entity, EntityRenderState>
        val state: EntityRenderState = renderer.createRenderState(entity, partialTick)

        val renderOffset = renderer.getRenderOffset(state)
        offsetX += renderOffset.x
        offsetY += renderOffset.y
        offsetZ += renderOffset.z

        modelPoseStack.pushPose()
        modelPoseStack.scale(scale.toFloat(), scale.toFloat(), scale.toFloat())
        renderer.submit(
            state,
            modelPoseStack,
            submitNodeStorage,
            mc.gameRenderer.gameRenderState().levelRenderState.cameraRenderState
        )
        modelPoseStack.popPose()
        vertexConsumer.reset()
        submitNodeStorage.submitsPerOrder.clear()
    }

    private fun isBatching(): Boolean {
        return sidesBuilder != null && (linesBuilder != null || debugLinesBuilder != null)
    }

    private fun beginDraw(renderStack: PoseStack, throughWalls: Boolean, useDebugLines: Boolean) {
        val pose = renderStack.last()
        drawMatrix = pose.pose()
        linePose = pose
        sidesBuilder =
            LuminImmediateRenderer.beginPosColorQuads(if (throughWalls) SIDES_PIPELINE else SIDES_DEPTH_PIPELINE)
        if (useDebugLines) {
            debugLinesBuilder = LuminImmediateRenderer.beginDebugLines(
                if (throughWalls) DEBUG_LINES_PIPELINE else DEBUG_LINES_DEPTH_PIPELINE
            )
        } else {
            linesBuilder =
                LuminImmediateRenderer.beginLines(if (throughWalls) LINES_PIPELINE else LINES_DEPTH_PIPELINE)
        }
    }

    private fun endDraw() {
        sidesBuilder?.end()
        linesBuilder?.end()
        debugLinesBuilder?.end()

        sidesBuilder = null
        linesBuilder = null
        debugLinesBuilder = null
        drawMatrix = null
        linePose = null
    }

    private fun drawQuad(
        x1: Float, y1: Float, z1: Float,
        x2: Float, y2: Float, z2: Float,
        x3: Float, y3: Float, z3: Float,
        x4: Float, y4: Float, z4: Float,
    ) {
        val cameraPos = mc.entityRenderDispatcher.camera!!.position()
        val rx1 = (offsetX + x1 - cameraPos.x).toFloat()
        val ry1 = (offsetY + y1 - cameraPos.y).toFloat()
        val rz1 = (offsetZ + z1 - cameraPos.z).toFloat()
        val rx2 = (offsetX + x2 - cameraPos.x).toFloat()
        val ry2 = (offsetY + y2 - cameraPos.y).toFloat()
        val rz2 = (offsetZ + z2 - cameraPos.z).toFloat()
        val rx3 = (offsetX + x3 - cameraPos.x).toFloat()
        val ry3 = (offsetY + y3 - cameraPos.y).toFloat()
        val rz3 = (offsetZ + z3 - cameraPos.z).toFloat()
        val rx4 = (offsetX + x4 - cameraPos.x).toFloat()
        val ry4 = (offsetY + y4 - cameraPos.y).toFloat()
        val rz4 = (offsetZ + z4 - cameraPos.z).toFloat()

        val sides = sidesBuilder
        if (sides != null) {
            sides.vertex(drawMatrix!!, rx1, ry1, rz1, sideColor.rgb)
            sides.vertex(drawMatrix!!, rx2, ry2, rz2, sideColor.rgb)
            sides.vertex(drawMatrix!!, rx3, ry3, rz3, sideColor.rgb)
            sides.vertex(drawMatrix!!, rx4, ry4, rz4, sideColor.rgb)
        }

        val lines = linesBuilder
        if (lines != null) {
            lines.quadOutline(
                drawMatrix!!,
                linePose!!,
                rx1, ry1, rz1,
                rx2, ry2, rz2,
                rx3, ry3, rz3,
                rx4, ry4, rz4,
                lineColor.rgb,
                lineWidth
            )
        }
        val debugLines = debugLinesBuilder
        if (debugLines != null) {
            debugLines.quadOutline(
                drawMatrix!!,
                rx1, ry1, rz1,
                rx2, ry2, rz2,
                rx3, ry3, rz3,
                rx4, ry4, rz4,
                lineColor.rgb
            )
        }
    }

    private class WireframeSubmitNodeStorage : SubmitNodeStorage() {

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

            if (model is EndCrystalModel && state is EndCrystalRenderState) {
                val ageInTicks = state.ageInTicks
                state.ageInTicks = ageInTicks * spinSpeed
                model.setupAnim(state)
                model.outerGlass.y +=
                    (EndCrystalRenderer.getY(ageInTicks * floatSpeed) - EndCrystalRenderer.getY(state.ageInTicks)) * 8.0f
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
    }

    private class WireframeVertexConsumer : VertexConsumer {

        private val xs = FloatArray(4)
        private val ys = FloatArray(4)
        private val zs = FloatArray(4)
        private var index = 0

        override fun addVertex(x: Float, y: Float, z: Float): VertexConsumer {
            xs[index] = x
            ys[index] = y
            zs[index] = z
            index++

            if (index == 4) {
                drawQuad(
                    xs[0], ys[0], zs[0],
                    xs[1], ys[1], zs[1],
                    xs[2], ys[2], zs[2],
                    xs[3], ys[3], zs[3]
                )
                index = 0
            }

            return this
        }

        override fun setColor(red: Int, green: Int, blue: Int, alpha: Int): VertexConsumer {
            return this
        }

        override fun setColor(color: Int): VertexConsumer {
            return this
        }

        override fun setUv(u: Float, v: Float): VertexConsumer {
            return this
        }

        override fun setUv1(u: Int, v: Int): VertexConsumer {
            return this
        }

        override fun setUv2(u: Int, v: Int): VertexConsumer {
            return this
        }

        override fun setUv3(u: Float, v: Float): VertexConsumer {
            return this
        }

        override fun setNormal(x: Float, y: Float, z: Float): VertexConsumer {
            return this
        }

        override fun setLineWidth(width: Float): VertexConsumer {
            return this
        }

        fun reset() {
            index = 0
        }
    }

}
