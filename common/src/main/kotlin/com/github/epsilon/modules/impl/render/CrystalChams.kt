package com.github.epsilon.modules.impl.render

import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.Render3DEvent
import com.github.epsilon.kernel.render.RenderUtils
import com.github.epsilon.kernel.render.WireframeEntityRenderer
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import java.awt.Color

object CrystalChams : Module("Crystal Chams", Category.RENDER) {
    private val throughWalls by boolSetting("Through Walls", false)
    private val scale by doubleSetting("Scale", 1.0, 0.1..3.0, 0.05)
    private val spinSpeed by doubleSetting("Spin Speed", 1.0, 0.0..5.0, 0.1)
    private val floatSpeed by doubleSetting("Float Speed", 1.0, 0.0..5.0, 0.1)
    private val lineWidth by doubleSetting("Line Width", 2.0, 0.5..5.0, 0.5)
    private val sideColor by colorSetting("Side Color", Color(133, 255, 200, 63))
    private val lineColor by colorSetting("Line Color", Color(133, 255, 200, 200))

    init {
        safeEventHandler<Render3DEvent> { event ->
            for (entity in level.entitiesForRendering()) {
                if (entity !is EndCrystal || !RenderUtils.isEntityInRenderView(entity)) continue
                val targetRenderer = if (throughWalls) event.renderer else event.depthRenderer
                WireframeEntityRenderer.render(
                    event,
                    targetRenderer,
                    entity,
                    scale,
                    sideColor,
                    lineColor,
                    lineWidth.toFloat(),
                    spinSpeed = spinSpeed.toFloat(),
                    floatSpeed = floatSpeed.toFloat()
                )
            }
        }
    }
}
