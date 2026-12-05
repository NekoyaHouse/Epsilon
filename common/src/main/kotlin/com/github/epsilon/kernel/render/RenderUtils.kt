package com.github.epsilon.kernel.render

import com.github.epsilon.kernel.MinecraftWrapper.mc
import net.minecraft.world.entity.Entity

object RenderUtils {

    fun isEntityInRenderView(entity: Entity): Boolean {
        val cameraState = mc.gameRenderer.gameRenderState().levelRenderState.cameraRenderState
        if (!cameraState.initialized) return true
        val cameraPos = cameraState.pos
        return entity.shouldRender(
            cameraPos.x, cameraPos.y, cameraPos.z
        ) && cameraState.cullFrustum.isVisible(
            entity.boundingBox.inflate(0.5)
        )
    }

}
