package com.github.epsilon.graphics.render3d

import com.github.epsilon.events.impl.Render3DEvent
import com.github.epsilon.graphics.shaders.BlurShader
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.modules.impl.render.AntiAlias
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.PoseStack
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.core.Direction
import net.minecraft.world.phys.AABB
import org.joml.Matrix4f
import org.joml.Matrix4fc

object Render3DContext {

    val projection: Matrix4f = Matrix4f()

    var rendering3D: Boolean = false
        private set

    private var renderer: Renderer3D? = null
    private var depthRenderer: Renderer3D? = null
    private val blurredBoxes: MutableList<BlurredBoxRequest> = ArrayList()

    fun setProjection(projectionMatrix: Matrix4fc) {
        projection.set(projectionMatrix)
    }

    fun addBlurredBox(box: AABB, blurStrength: Double) {
        blurredBoxes.add(BlurredBoxRequest(box, blurStrength))
    }

    fun addBlurredBoxSide(box: AABB, direction: Direction, blurStrength: Double) {
        blurredBoxes.add(BlurredBoxRequest(box, blurStrength, direction))
    }

    fun renderWorld(cameraState: CameraRenderState) {
        val activeRenderer = renderer ?: Renderer3D(
            Render3DPipelines.WORLD_COLORED_LINES,
            Render3DPipelines.WORLD_COLORED,
            Render3DPipelines.WORLD_WIDE_LINES
        ).also { renderer = it }

        val activeDepthRenderer = depthRenderer ?: Renderer3D(
            Render3DPipelines.WORLD_COLORED_LINES_DEPTH,
            Render3DPipelines.WORLD_COLORED_DEPTH,
            Render3DPipelines.WORLD_WIDE_LINES_DEPTH
        ).also { depthRenderer = it }

        val partialTicks = mc.gameRenderer.gameRenderState().levelRenderState.worldPartialTicks
        val modelViewMatrix = cameraState.viewRotationMatrix

        val modelViewStack = RenderSystem.getModelViewStack()
        modelViewStack.pushMatrix()
        modelViewStack.mul(modelViewMatrix)

        rendering3D = true
        try {
            activeRenderer.begin()
            activeDepthRenderer.begin()

            Render3DEvent(PoseStack(), activeRenderer, activeDepthRenderer).post()

            flushBlurBoxes()

            val hasDepthGeometry = !activeDepthRenderer.isEmpty()
            if (!activeRenderer.isEmpty() || hasDepthGeometry) {
                AntiAlias.render(needsDepth = hasDepthGeometry) {
                    activeDepthRenderer.render()
                    activeRenderer.render()
                }
            } else {
                activeDepthRenderer.render()
                activeRenderer.render()
            }
        } finally {
            rendering3D = false
            endIfBuilding(activeRenderer)
            endIfBuilding(activeDepthRenderer)
            blurredBoxes.clear()
            modelViewStack.popMatrix()
        }
    }

    private fun endIfBuilding(renderer: Renderer3D) {
        if (renderer.lines.isBuilding) renderer.lines.end()
        if (renderer.triangles.isBuilding) renderer.triangles.end()
        if (renderer.wideLines.isBuilding) renderer.wideLines.end()
    }

    private fun flushBlurBoxes() {
        if (blurredBoxes.isEmpty()) return
        BlurShader.render3DBoxes(blurredBoxes)
    }

    data class BlurredBoxRequest(
        val box: AABB,
        val blurStrength: Double,
        val direction: Direction? = null
    )

}
