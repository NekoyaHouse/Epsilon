package com.github.epsilon.modules.impl.render

import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.Render3DEvent
import com.github.epsilon.graphics.render3d.Renderer3D
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import net.minecraft.core.Direction
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import java.awt.Color

object BlockHighlight : Module("Block Highlight", Category.RENDER) {

    private enum class Mode {
        Both,
        BothSide,
        Fill,
        FilledSide,
        Outline,
        OutlinedSide
    }

    private val mode by enumSetting("Mode", Mode.Outline)
    private val sideColor by colorSetting(
        "Color", Color(255, 255, 255, 100),
        visible = {
            mode == Mode.Both || mode == Mode.BothSide || mode == Mode.Fill || mode == Mode.FilledSide
        }
    )
    private val lineColor by colorSetting(
        "Line Color", Color(255, 255, 255, 255),
        visible = {
            mode == Mode.Both || mode == Mode.BothSide || mode == Mode.Outline || mode == Mode.OutlinedSide
        }
    )
    private val lineWidth by doubleSetting("Line Width", 2.0, 0.0..5.0, 0.5)
    private val blur by boolSetting("Blur", true)
    private val blurStrength by doubleSetting(
        "Blur Strength", 5.0, 0.0..16.0, 0.5,
        {
            blur && (mode == Mode.Both || mode == Mode.BothSide || mode == Mode.Fill)
        }
    )

    init {
        safeEventHandler<Render3DEvent> { event ->
            val hitResult = mc.hitResult
            if (hitResult == null || hitResult.type != HitResult.Type.BLOCK || hitResult !is BlockHitResult) {
                return@safeEventHandler
            }

            val renderer = event.renderer
            val box = AABB(hitResult.blockPos)
            val fillColor = sideColor.rgb
            val outlineColor = lineColor.rgb
            val direction = hitResult.direction

            val width = lineWidth.toFloat()

            when (mode) {
                Mode.Both -> {
                    drawBlur(renderer, box)
                    renderer.box(box, fillColor, outlineColor, width)
                }

                Mode.BothSide -> {
                    drawBlur(renderer, box, direction)
                    renderer.boxSide(box, direction, fillColor, outlineColor, width)
                }

                Mode.Fill -> {
                    drawBlur(renderer, box)
                    renderer.boxSides(box, fillColor)
                }

                Mode.FilledSide -> {
                    renderer.boxSideFilled(box, direction, fillColor)
                }

                Mode.Outline -> {
                    renderer.boxLines(box, outlineColor, width)
                }

                Mode.OutlinedSide -> {
                    renderer.boxSideOutline(box, direction, outlineColor, width)
                }
            }
        }
    }

    private fun drawBlur(renderer: Renderer3D, aabb: AABB) {
        if (blur) renderer.blurredBox(aabb, blurStrength)
    }

    private fun drawBlur(renderer: Renderer3D, aabb: AABB, direction: Direction) {
        if (blur) renderer.blurredBoxSide(aabb, direction, blurStrength)
    }

}
