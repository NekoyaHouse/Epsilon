package com.github.epsilon.graphics.render3d

import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.PoseStack
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.awt.Color
import kotlin.math.sqrt

class Renderer3D(
    private val linesPipeline: RenderPipeline,
    private val trianglesPipeline: RenderPipeline,
    private val wideLinesPipeline: RenderPipeline,
) {

    val lines: MeshBuilder = MeshBuilder(linesPipeline)
    val triangles: MeshBuilder = MeshBuilder(trianglesPipeline)
    val wideLines: MeshBuilder = MeshBuilder(wideLinesPipeline)

    fun begin() {
        lines.begin()
        triangles.begin()
        wideLines.begin()
    }

    fun isEmpty(): Boolean = lines.indicesCount == 0 && triangles.indicesCount == 0 && wideLines.indicesCount == 0

    fun render(matrices: PoseStack? = null) {
        if (triangles.indicesCount > 0) {
            val renderer = MeshRenderer.begin().pipeline(trianglesPipeline)
            if (matrices != null) renderer.mesh(triangles, matrices) else renderer.mesh(triangles)
            renderer.end()
        } else if (triangles.isBuilding) {
            triangles.end()
        }

        if (lines.indicesCount > 0) {
            val renderer = MeshRenderer.begin().pipeline(linesPipeline)
            if (matrices != null) renderer.mesh(lines, matrices) else renderer.mesh(lines)
            renderer.end()
        } else if (lines.isBuilding) {
            lines.end()
        }

        if (wideLines.indicesCount > 0) {
            val globals = RenderSystem.getGlobalSettingsUniform()
            if (globals != null) {
                val renderer = MeshRenderer.begin()
                    .pipeline(wideLinesPipeline)
                    .uniform("Globals", globals.slice())
                if (matrices != null) renderer.mesh(wideLines, matrices) else renderer.mesh(wideLines)
                renderer.end()
            } else if (wideLines.isBuilding) {
                wideLines.end()
            }
        } else if (wideLines.isBuilding) {
            wideLines.end()
        }
    }

    // Blur

    fun blurredBox(box: AABB, blurStrength: Double) {
        Render3DContext.addBlurredBox(box, blurStrength)
    }

    fun blurredBoxSide(box: AABB, direction: Direction, blurStrength: Double) {
        Render3DContext.addBlurredBoxSide(box, direction, blurStrength)
    }

    // Lines

    fun line(
        x1: Double, y1: Double, z1: Double,
        x2: Double, y2: Double, z2: Double,
        color1: Int, color2: Int,
        lineWidth: Float = 1.0f,
    ) {
        if (lineWidth == 1.0f) {
            lines.line(lines.vec3(x1, y1, z1).color(color1).next(), lines.vec3(x2, y2, z2).color(color2).next())
        } else {
            val dx = x2 - x1
            val dy = y2 - y1
            val dz = z2 - z1
            val len = sqrt(dx * dx + dy * dy + dz * dz)
            if (len <= 1.0e-6) return
            val nx = (dx / len).toFloat()
            val ny = (dy / len).toFloat()
            val nz = (dz / len).toFloat()

            val v0 = wideLines.vec3(x1, y1, z1).color(color1).normal(nx, ny, nz).lineWidth(lineWidth).next()
            val v1 = wideLines.vec3(x1, y1, z1).color(color1).normal(nx, ny, nz).lineWidth(-lineWidth).next()
            val v2 = wideLines.vec3(x2, y2, z2).color(color2).normal(nx, ny, nz).lineWidth(-lineWidth).next()
            val v3 = wideLines.vec3(x2, y2, z2).color(color2).normal(nx, ny, nz).lineWidth(lineWidth).next()
            wideLines.quad(v0, v1, v2, v3)
        }
    }

    fun line(
        x1: Double, y1: Double, z1: Double,
        x2: Double, y2: Double, z2: Double,
        color1: Color, color2: Color,
        lineWidth: Float = 1.0f,
    ) {
        line(x1, y1, z1, x2, y2, z2, color1.rgb, color2.rgb, lineWidth)
    }

    fun line(
        x1: Double, y1: Double, z1: Double,
        x2: Double, y2: Double, z2: Double,
        color: Int,
        lineWidth: Float = 1.0f,
    ) {
        line(x1, y1, z1, x2, y2, z2, color, color, lineWidth)
    }

    fun line(
        x1: Double, y1: Double, z1: Double,
        x2: Double, y2: Double, z2: Double,
        color: Color,
        lineWidth: Float = 1.0f,
    ) {
        line(x1, y1, z1, x2, y2, z2, color.rgb, color.rgb, lineWidth)
    }

    fun line(from: Vec3, to: Vec3, color: Color, lineWidth: Float = 1.0f) {
        line(from.x, from.y, from.z, to.x, to.y, to.z, color.rgb, color.rgb, lineWidth)
    }

    fun line(from: Vec3, to: Vec3, color: Int, lineWidth: Float = 1.0f) {
        line(from.x, from.y, from.z, to.x, to.y, to.z, color, color, lineWidth)
    }

    fun line(from: Vec3, to: Vec3, color1: Int, color2: Int, lineWidth: Float = 1.0f) {
        line(from.x, from.y, from.z, to.x, to.y, to.z, color1, color2, lineWidth)
    }

    fun boxLines(
        x1: Double, y1: Double, z1: Double,
        x2: Double, y2: Double, z2: Double,
        color: Color,
        lineWidth: Float = 1.0f,
        excludeDir: Int = 0,
    ) {
        boxLines(x1, y1, z1, x2, y2, z2, color.rgb, lineWidth, excludeDir)
    }

    fun boxLines(
        x1: Double, y1: Double, z1: Double,
        x2: Double, y2: Double, z2: Double,
        color: Int,
        lineWidth: Float = 1.0f,
        excludeDir: Int = 0,
    ) {
        boxLinesFade(x1, y1, z1, x2, y2, z2, color, color, lineWidth, excludeDir)
    }

    fun boxLines(box: AABB, color: Color, lineWidth: Float = 1.0f, excludeDir: Int = 0) {
        boxLines(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ, color.rgb, lineWidth, excludeDir)
    }

    fun boxLines(box: AABB, color: Int, lineWidth: Float = 1.0f, excludeDir: Int = 0) {
        boxLines(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ, color, lineWidth, excludeDir)
    }

    fun boxLinesFade(
        box: AABB,
        bottomColor: Int,
        topColor: Int,
        lineWidth: Float = 1.0f,
        excludeDir: Int = 0,
    ) {
        boxLinesFade(
            box.minX,
            box.minY,
            box.minZ,
            box.maxX,
            box.maxY,
            box.maxZ,
            bottomColor,
            topColor,
            lineWidth,
            excludeDir
        )
    }

    fun boxLinesFade(
        x1: Double, y1: Double, z1: Double,
        x2: Double, y2: Double, z2: Double,
        bottomColor: Int, topColor: Int,
        lineWidth: Float = 1.0f,
        excludeDir: Int = 0,
    ) {
        if (lineWidth == 1.0f) {
            val blb = lines.vec3(x1, y1, z1).color(bottomColor).next()
            val blf = lines.vec3(x1, y1, z2).color(bottomColor).next()
            val brb = lines.vec3(x2, y1, z1).color(bottomColor).next()
            val brf = lines.vec3(x2, y1, z2).color(bottomColor).next()
            val tlb = lines.vec3(x1, y2, z1).color(topColor).next()
            val tlf = lines.vec3(x1, y2, z2).color(topColor).next()
            val trb = lines.vec3(x2, y2, z1).color(topColor).next()
            val trf = lines.vec3(x2, y2, z2).color(topColor).next()

            if (excludeDir == 0) {
                lines.line(blb, tlb)
                lines.line(blf, tlf)
                lines.line(brb, trb)
                lines.line(brf, trf)

                lines.line(blb, blf)
                lines.line(brb, brf)
                lines.line(blb, brb)
                lines.line(blf, brf)

                lines.line(tlb, tlf)
                lines.line(trb, trf)
                lines.line(tlb, trb)
                lines.line(tlf, trf)
            } else {
                if (Dir.isNot(excludeDir, Dir.WEST) && Dir.isNot(excludeDir, Dir.NORTH)) lines.line(blb, tlb)
                if (Dir.isNot(excludeDir, Dir.WEST) && Dir.isNot(excludeDir, Dir.SOUTH)) lines.line(blf, tlf)
                if (Dir.isNot(excludeDir, Dir.EAST) && Dir.isNot(excludeDir, Dir.NORTH)) lines.line(brb, trb)
                if (Dir.isNot(excludeDir, Dir.EAST) && Dir.isNot(excludeDir, Dir.SOUTH)) lines.line(brf, trf)

                if (Dir.isNot(excludeDir, Dir.WEST) && Dir.isNot(excludeDir, Dir.DOWN)) lines.line(blb, blf)
                if (Dir.isNot(excludeDir, Dir.EAST) && Dir.isNot(excludeDir, Dir.DOWN)) lines.line(brb, brf)
                if (Dir.isNot(excludeDir, Dir.NORTH) && Dir.isNot(excludeDir, Dir.DOWN)) lines.line(blb, brb)
                if (Dir.isNot(excludeDir, Dir.SOUTH) && Dir.isNot(excludeDir, Dir.DOWN)) lines.line(blf, brf)

                if (Dir.isNot(excludeDir, Dir.WEST) && Dir.isNot(excludeDir, Dir.UP)) lines.line(tlb, tlf)
                if (Dir.isNot(excludeDir, Dir.EAST) && Dir.isNot(excludeDir, Dir.UP)) lines.line(trb, trf)
                if (Dir.isNot(excludeDir, Dir.NORTH) && Dir.isNot(excludeDir, Dir.UP)) lines.line(tlb, trb)
                if (Dir.isNot(excludeDir, Dir.SOUTH) && Dir.isNot(excludeDir, Dir.UP)) lines.line(tlf, trf)
            }
        } else {
            if (excludeDir == 0) {
                line(x1, y1, z1, x1, y2, z1, bottomColor, topColor, lineWidth)
                line(x1, y1, z2, x1, y2, z2, bottomColor, topColor, lineWidth)
                line(x2, y1, z1, x2, y2, z1, bottomColor, topColor, lineWidth)
                line(x2, y1, z2, x2, y2, z2, bottomColor, topColor, lineWidth)

                line(x1, y1, z1, x1, y1, z2, bottomColor, bottomColor, lineWidth)
                line(x2, y1, z1, x2, y1, z2, bottomColor, bottomColor, lineWidth)
                line(x1, y1, z1, x2, y1, z1, bottomColor, bottomColor, lineWidth)
                line(x1, y1, z2, x2, y1, z2, bottomColor, bottomColor, lineWidth)

                line(x1, y2, z1, x1, y2, z2, topColor, topColor, lineWidth)
                line(x2, y2, z1, x2, y2, z2, topColor, topColor, lineWidth)
                line(x1, y2, z1, x2, y2, z1, topColor, topColor, lineWidth)
                line(x1, y2, z2, x2, y2, z2, topColor, topColor, lineWidth)
            } else {
                if (Dir.isNot(excludeDir, Dir.WEST) && Dir.isNot(excludeDir, Dir.NORTH)) line(
                    x1,
                    y1,
                    z1,
                    x1,
                    y2,
                    z1,
                    bottomColor,
                    topColor,
                    lineWidth
                )
                if (Dir.isNot(excludeDir, Dir.WEST) && Dir.isNot(excludeDir, Dir.SOUTH)) line(
                    x1,
                    y1,
                    z2,
                    x1,
                    y2,
                    z2,
                    bottomColor,
                    topColor,
                    lineWidth
                )
                if (Dir.isNot(excludeDir, Dir.EAST) && Dir.isNot(excludeDir, Dir.NORTH)) line(
                    x2,
                    y1,
                    z1,
                    x2,
                    y2,
                    z1,
                    bottomColor,
                    topColor,
                    lineWidth
                )
                if (Dir.isNot(excludeDir, Dir.EAST) && Dir.isNot(excludeDir, Dir.SOUTH)) line(
                    x2,
                    y1,
                    z2,
                    x2,
                    y2,
                    z2,
                    bottomColor,
                    topColor,
                    lineWidth
                )

                if (Dir.isNot(excludeDir, Dir.WEST) && Dir.isNot(excludeDir, Dir.DOWN)) line(
                    x1,
                    y1,
                    z1,
                    x1,
                    y1,
                    z2,
                    bottomColor,
                    bottomColor,
                    lineWidth
                )
                if (Dir.isNot(excludeDir, Dir.EAST) && Dir.isNot(excludeDir, Dir.DOWN)) line(
                    x2,
                    y1,
                    z1,
                    x2,
                    y1,
                    z2,
                    bottomColor,
                    bottomColor,
                    lineWidth
                )
                if (Dir.isNot(excludeDir, Dir.NORTH) && Dir.isNot(excludeDir, Dir.DOWN)) line(
                    x1,
                    y1,
                    z1,
                    x2,
                    y1,
                    z1,
                    bottomColor,
                    bottomColor,
                    lineWidth
                )
                if (Dir.isNot(excludeDir, Dir.SOUTH) && Dir.isNot(excludeDir, Dir.DOWN)) line(
                    x1,
                    y1,
                    z2,
                    x2,
                    y1,
                    z2,
                    bottomColor,
                    bottomColor,
                    lineWidth
                )

                if (Dir.isNot(excludeDir, Dir.WEST) && Dir.isNot(excludeDir, Dir.UP)) line(
                    x1,
                    y2,
                    z1,
                    x1,
                    y2,
                    z2,
                    topColor,
                    topColor,
                    lineWidth
                )
                if (Dir.isNot(excludeDir, Dir.EAST) && Dir.isNot(excludeDir, Dir.UP)) line(
                    x2,
                    y2,
                    z1,
                    x2,
                    y2,
                    z2,
                    topColor,
                    topColor,
                    lineWidth
                )
                if (Dir.isNot(excludeDir, Dir.NORTH) && Dir.isNot(excludeDir, Dir.UP)) line(
                    x1,
                    y2,
                    z1,
                    x2,
                    y2,
                    z1,
                    topColor,
                    topColor,
                    lineWidth
                )
                if (Dir.isNot(excludeDir, Dir.SOUTH) && Dir.isNot(excludeDir, Dir.UP)) line(
                    x1,
                    y2,
                    z2,
                    x2,
                    y2,
                    z2,
                    topColor,
                    topColor,
                    lineWidth
                )
            }
        }
    }

    // Triangles & Quads

    fun triangle(
        x1: Double, y1: Double, z1: Double,
        x2: Double, y2: Double, z2: Double,
        x3: Double, y3: Double, z3: Double,
        color1: Int, color2: Int, color3: Int,
    ) {
        triangles.triangle(
            triangles.vec3(x1, y1, z1).color(color1).next(),
            triangles.vec3(x2, y2, z2).color(color2).next(),
            triangles.vec3(x3, y3, z3).color(color3).next()
        )
    }

    fun quad(
        x1: Double, y1: Double, z1: Double,
        x2: Double, y2: Double, z2: Double,
        x3: Double, y3: Double, z3: Double,
        x4: Double, y4: Double, z4: Double,
        topLeft: Int, topRight: Int, bottomRight: Int, bottomLeft: Int,
    ) {
        triangles.quad(
            triangles.vec3(x1, y1, z1).color(bottomLeft).next(),
            triangles.vec3(x2, y2, z2).color(topLeft).next(),
            triangles.vec3(x3, y3, z3).color(topRight).next(),
            triangles.vec3(x4, y4, z4).color(bottomRight).next()
        )
    }

    fun quad(
        x1: Double, y1: Double, z1: Double,
        x2: Double, y2: Double, z2: Double,
        x3: Double, y3: Double, z3: Double,
        x4: Double, y4: Double, z4: Double,
        topLeft: Color, topRight: Color, bottomRight: Color, bottomLeft: Color,
    ) {
        quad(
            x1, y1, z1, x2, y2, z2, x3, y3, z3, x4, y4, z4,
            topLeft.rgb, topRight.rgb, bottomRight.rgb, bottomLeft.rgb
        )
    }

    fun quad(
        x1: Double, y1: Double, z1: Double,
        x2: Double, y2: Double, z2: Double,
        x3: Double, y3: Double, z3: Double,
        x4: Double, y4: Double, z4: Double,
        color: Int,
    ) {
        quad(x1, y1, z1, x2, y2, z2, x3, y3, z3, x4, y4, z4, color, color, color, color)
    }

    fun quad(
        x1: Double, y1: Double, z1: Double,
        x2: Double, y2: Double, z2: Double,
        x3: Double, y3: Double, z3: Double,
        x4: Double, y4: Double, z4: Double,
        color: Color,
    ) {
        quad(x1, y1, z1, x2, y2, z2, x3, y3, z3, x4, y4, z4, color.rgb)
    }

    fun quadVertical(x1: Double, y1: Double, z1: Double, x2: Double, y2: Double, z2: Double, color: Color) {
        quad(x1, y1, z1, x1, y2, z1, x2, y2, z2, x2, y1, z2, color.rgb)
    }

    fun quadHorizontal(x1: Double, y: Double, z1: Double, x2: Double, z2: Double, color: Color) {
        quad(x1, y, z1, x1, y, z2, x2, y, z2, x2, y, z1, color.rgb)
    }

    fun gradientQuadVertical(
        x1: Double, y1: Double, z1: Double,
        x2: Double, y2: Double, z2: Double,
        topColor: Color, bottomColor: Color,
    ) {
        quad(
            x1,
            y1,
            z1,
            x1,
            y2,
            z1,
            x2,
            y2,
            z2,
            x2,
            y1,
            z2,
            topColor.rgb,
            topColor.rgb,
            bottomColor.rgb,
            bottomColor.rgb
        )
    }

    // Sides

    fun sideLines(
        x1: Double, y1: Double, z1: Double,
        x2: Double, y2: Double, z2: Double,
        x3: Double, y3: Double, z3: Double,
        x4: Double, y4: Double, z4: Double,
        color: Int,
        lineWidth: Float = 1.0f,
    ) {
        if (lineWidth <= 0.0f) return
        if (lineWidth == 1.0f) {
            val i1 = lines.vec3(x1, y1, z1).color(color).next()
            val i2 = lines.vec3(x2, y2, z2).color(color).next()
            val i3 = lines.vec3(x3, y3, z3).color(color).next()
            val i4 = lines.vec3(x4, y4, z4).color(color).next()

            lines.line(i1, i2)
            lines.line(i2, i3)
            lines.line(i3, i4)
            lines.line(i4, i1)
        } else {
            line(x1, y1, z1, x2, y2, z2, color, color, lineWidth)
            line(x2, y2, z2, x3, y3, z3, color, color, lineWidth)
            line(x3, y3, z3, x4, y4, z4, color, color, lineWidth)
            line(x4, y4, z4, x1, y1, z1, color, color, lineWidth)
        }
    }

    fun sideLines(
        x1: Double, y1: Double, z1: Double,
        x2: Double, y2: Double, z2: Double,
        x3: Double, y3: Double, z3: Double,
        x4: Double, y4: Double, z4: Double,
        color: Color,
        lineWidth: Float = 1.0f,
    ) {
        sideLines(x1, y1, z1, x2, y2, z2, x3, y3, z3, x4, y4, z4, color.rgb, lineWidth)
    }

    fun side(
        x1: Double, y1: Double, z1: Double,
        x2: Double, y2: Double, z2: Double,
        x3: Double, y3: Double, z3: Double,
        x4: Double, y4: Double, z4: Double,
        sideColor: Int, lineColor: Int,
        lineWidth: Float = 1.0f,
    ) {
        sideLines(x1, y1, z1, x2, y2, z2, x3, y3, z3, x4, y4, z4, lineColor, lineWidth)
        quad(x1, y1, z1, x2, y2, z2, x3, y3, z3, x4, y4, z4, sideColor)
    }

    fun side(
        x1: Double, y1: Double, z1: Double,
        x2: Double, y2: Double, z2: Double,
        x3: Double, y3: Double, z3: Double,
        x4: Double, y4: Double, z4: Double,
        sideColor: Color, lineColor: Color,
        lineWidth: Float = 1.0f,
    ) {
        side(x1, y1, z1, x2, y2, z2, x3, y3, z3, x4, y4, z4, sideColor.rgb, lineColor.rgb, lineWidth)
    }

    fun sideVertical(
        x1: Double, y1: Double, z1: Double,
        x2: Double, y2: Double, z2: Double,
        sideColor: Color, lineColor: Color,
        lineWidth: Float = 1.0f,
    ) {
        side(x1, y1, z1, x1, y2, z1, x2, y2, z2, x2, y1, z2, sideColor.rgb, lineColor.rgb, lineWidth)
    }

    fun sideHorizontal(
        x1: Double, y: Double, z1: Double,
        x2: Double, z2: Double,
        sideColor: Color, lineColor: Color,
        lineWidth: Float = 1.0f,
    ) {
        side(x1, y, z1, x1, y, z2, x2, y, z2, x2, y, z1, sideColor.rgb, lineColor.rgb, lineWidth)
    }

    fun boxSide(
        box: AABB,
        direction: Direction,
        sideColor: Int,
        lineColor: Int,
        lineWidth: Float = 1.0f,
    ) {
        boxSideOutline(box, direction, lineColor, lineWidth)
        boxSideFilled(box, direction, sideColor)
    }

    fun boxSideFilled(box: AABB, direction: Direction, color: Int) {
        forBoxSide(box, direction) { x1, y1, z1, x2, y2, z2, x3, y3, z3, x4, y4, z4 ->
            quad(x1, y1, z1, x2, y2, z2, x3, y3, z3, x4, y4, z4, color)
        }
    }

    fun boxSideOutline(box: AABB, direction: Direction, color: Int, lineWidth: Float = 1.0f) {
        forBoxSide(box, direction) { x1, y1, z1, x2, y2, z2, x3, y3, z3, x4, y4, z4 ->
            sideLines(x1, y1, z1, x2, y2, z2, x3, y3, z3, x4, y4, z4, color, lineWidth)
        }
    }

    private inline fun forBoxSide(
        box: AABB,
        direction: Direction,
        action: (
            Double, Double, Double,
            Double, Double, Double,
            Double, Double, Double,
            Double, Double, Double,
        ) -> Unit,
    ) {
        val x1 = box.minX
        val y1 = box.minY
        val z1 = box.minZ
        val x2 = box.maxX
        val y2 = box.maxY
        val z2 = box.maxZ

        when (direction) {
            Direction.DOWN -> action(x1, y1, z1, x2, y1, z1, x2, y1, z2, x1, y1, z2)
            Direction.UP -> action(x1, y2, z1, x1, y2, z2, x2, y2, z2, x2, y2, z1)
            Direction.NORTH -> action(x1, y1, z1, x1, y2, z1, x2, y2, z1, x2, y1, z1)
            Direction.SOUTH -> action(x1, y1, z2, x2, y1, z2, x2, y2, z2, x1, y2, z2)
            Direction.WEST -> action(x1, y1, z1, x1, y1, z2, x1, y2, z2, x1, y2, z1)
            Direction.EAST -> action(x2, y1, z1, x2, y2, z1, x2, y2, z2, x2, y1, z2)
        }
    }

    // Boxes

    fun boxSides(
        x1: Double, y1: Double, z1: Double,
        x2: Double, y2: Double, z2: Double,
        color: Color, excludeDir: Int = 0,
    ) {
        boxSides(x1, y1, z1, x2, y2, z2, color.rgb, excludeDir)
    }

    fun boxSides(
        x1: Double, y1: Double, z1: Double,
        x2: Double, y2: Double, z2: Double,
        color: Int, excludeDir: Int = 0,
    ) {
        boxSidesFade(x1, y1, z1, x2, y2, z2, color, color, excludeDir)
    }

    fun boxSides(box: AABB, color: Color, excludeDir: Int = 0) {
        boxSides(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ, color.rgb, excludeDir)
    }

    fun boxSides(box: AABB, color: Int, excludeDir: Int = 0) {
        boxSides(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ, color, excludeDir)
    }

    fun boxSidesFade(
        box: AABB,
        bottomColor: Int,
        topColor: Int,
        excludeDir: Int = 0,
    ) {
        boxSidesFade(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ, bottomColor, topColor, excludeDir)
    }

    fun boxSidesFade(
        x1: Double, y1: Double, z1: Double,
        x2: Double, y2: Double, z2: Double,
        bottomColor: Int, topColor: Int,
        excludeDir: Int = 0,
    ) {
        val blb = triangles.vec3(x1, y1, z1).color(bottomColor).next()
        val blf = triangles.vec3(x1, y1, z2).color(bottomColor).next()
        val brb = triangles.vec3(x2, y1, z1).color(bottomColor).next()
        val brf = triangles.vec3(x2, y1, z2).color(bottomColor).next()
        val tlb = triangles.vec3(x1, y2, z1).color(topColor).next()
        val tlf = triangles.vec3(x1, y2, z2).color(topColor).next()
        val trb = triangles.vec3(x2, y2, z1).color(topColor).next()
        val trf = triangles.vec3(x2, y2, z2).color(topColor).next()

        if (excludeDir == 0) {
            triangles.quad(blb, blf, tlf, tlb)
            triangles.quad(brb, trb, trf, brf)
            triangles.quad(blb, tlb, trb, brb)
            triangles.quad(blf, brf, trf, tlf)

            triangles.quad(blb, brb, brf, blf)
            triangles.quad(tlb, tlf, trf, trb)
        } else {
            if (Dir.isNot(excludeDir, Dir.WEST)) triangles.quad(blb, blf, tlf, tlb)
            if (Dir.isNot(excludeDir, Dir.EAST)) triangles.quad(brb, trb, trf, brf)
            if (Dir.isNot(excludeDir, Dir.NORTH)) triangles.quad(blb, tlb, trb, brb)
            if (Dir.isNot(excludeDir, Dir.SOUTH)) triangles.quad(blf, brf, trf, tlf)

            if (Dir.isNot(excludeDir, Dir.DOWN)) triangles.quad(blb, brb, brf, blf)
            if (Dir.isNot(excludeDir, Dir.UP)) triangles.quad(tlb, tlf, trf, trb)
        }
    }

    fun box(
        x1: Double, y1: Double, z1: Double,
        x2: Double, y2: Double, z2: Double,
        sideColor: Int, lineColor: Int,
        lineWidth: Float = 1.0f,
        excludeDir: Int = 0,
    ) {
        boxLines(x1, y1, z1, x2, y2, z2, lineColor, lineWidth, excludeDir)
        boxSides(x1, y1, z1, x2, y2, z2, sideColor, excludeDir)
    }

    fun box(
        x1: Double, y1: Double, z1: Double,
        x2: Double, y2: Double, z2: Double,
        sideColor: Color, lineColor: Color,
        lineWidth: Float = 1.0f,
        excludeDir: Int = 0,
    ) {
        box(x1, y1, z1, x2, y2, z2, sideColor.rgb, lineColor.rgb, lineWidth, excludeDir)
    }

    fun box(
        pos: BlockPos,
        sideColor: Color, lineColor: Color,
        lineWidth: Float = 1.0f,
        excludeDir: Int = 0,
    ) {
        box(
            pos.x.toDouble(), pos.y.toDouble(), pos.z.toDouble(),
            (pos.x + 1).toDouble(), (pos.y + 1).toDouble(), (pos.z + 1).toDouble(),
            sideColor.rgb, lineColor.rgb, lineWidth, excludeDir
        )
    }

    fun box(
        box: AABB,
        sideColor: Color, lineColor: Color,
        lineWidth: Float = 1.0f,
        excludeDir: Int = 0,
    ) {
        box(
            box.minX,
            box.minY,
            box.minZ,
            box.maxX,
            box.maxY,
            box.maxZ,
            sideColor.rgb,
            lineColor.rgb,
            lineWidth,
            excludeDir
        )
    }

    fun box(
        box: AABB,
        sideColor: Int, lineColor: Int,
        lineWidth: Float = 1.0f,
        excludeDir: Int = 0,
    ) {
        box(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ, sideColor, lineColor, lineWidth, excludeDir)
    }
}
