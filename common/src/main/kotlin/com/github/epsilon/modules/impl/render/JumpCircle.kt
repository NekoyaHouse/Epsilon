package com.github.epsilon.modules.impl.render

import com.github.epsilon.assets.resources.TextureStorage
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.events.impl.Render3DEvent
import com.github.epsilon.graphics.render3d.MeshBuilder
import com.github.epsilon.graphics.render3d.MeshRenderer
import com.github.epsilon.graphics.render3d.Render3DPipelines
import com.github.epsilon.kernel.time.TickTimer
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import net.minecraft.client.Camera
import net.minecraft.resources.Identifier
import net.minecraft.util.Mth
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.Vec3
import java.awt.Color
import java.util.*
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt

object JumpCircle : Module("Jump Circle", Category.RENDER) {

    private enum class Mode(val texture: Identifier) {
        Default(TextureStorage.CIRCLE),
        Portal(TextureStorage.HIT_BUBBLE)
    }

    private val mode by enumSetting("Mode", Mode.Default)
    private val easeOut by boolSetting("Ease Out", true)
    private val rotateSpeed by doubleSetting("Rotate Speed", 2.0, 0.5..5.0, 0.1)
    private val circleScale by doubleSetting("Circle Scale", 1.0, 0.5..5.0, 0.1)
    private val onlySelf by boolSetting("Only Self", false)

    private val circles: MutableList<Circle> = ArrayList()
    private val groundedCache: MutableList<UUID> = ArrayList()
    private val mesh: MeshBuilder by lazy { MeshBuilder(Render3DPipelines.WORLD_TEXTURED_ADDITIVE) }

    init {
        onDisable {
            circles.clear()
            groundedCache.clear()
        }

        safeEventHandler<PlayerTickEvent.Pre> {
            for (candidate in level.players()) {
                if (!shouldTrack(candidate)) {
                    groundedCache.remove(candidate.uuid)
                    continue
                }

                val id = candidate.uuid
                if (candidate.onGround()) {
                    if (!groundedCache.contains(id)) {
                        groundedCache.add(id)
                    }
                } else if (groundedCache.remove(id)) {
                    circles.add(
                        Circle(
                            Vec3(candidate.x, floor(candidate.y) + 0.001, candidate.z),
                            TickTimer()
                        )
                    )
                }
            }

            circles.removeAll { circle -> circle.timer.tick(if (easeOut) 5000L else 6000L) }
        }

        handler<Render3DEvent> { event ->
            if (circles.isEmpty()) return@handler

            mesh.begin(worldSpace = false)
            circles.reverse()

            for (circle in circles) {
                renderCircle(event.poseStack, mesh, circle)
            }

            circles.reverse()

            MeshRenderer.begin()
                .pipeline(Render3DPipelines.WORLD_TEXTURED_ADDITIVE)
                .mesh(mesh)
                .texture("u_Texture", mode.texture)
                .end()
        }
    }

    private fun shouldTrack(player: Player): Boolean = player.isAlive && (!onlySelf || player === mc.player)

    private fun renderCircle(poseStack: PoseStack, mesh: MeshBuilder, circle: Circle) {
        val elapsed = System.currentTimeMillis() - circle.timer.time
        val colorAnim = elapsed.toFloat() / 6000f
        val sizeProgress = 1f - (elapsed * (if (easeOut) 2f else 1f)) / 5000f
        val sizeAnim = circleScale.toFloat() - (sizeProgress.toDouble()).pow(4.0).toFloat()

        val camera: Camera = mc.gameRenderer.mainCamera()
        val pos = circle.pos

        poseStack.pushPose()
        poseStack.translate(pos.x - camera.position().x, pos.y - camera.position().y, pos.z - camera.position().z)
        poseStack.rotateDegrees(Axis.XP, 90.0f)
        poseStack.rotateDegrees(Axis.ZP, sizeAnim * rotateSpeed.toFloat() * 1000.0f)

        val scale = sizeAnim * 2.0f
        val matrix = poseStack.last().pose()

        mesh.ensureQuadCapacity()
        mesh.quad(
            mesh.vec3(matrix, -sizeAnim, -sizeAnim + scale, 0.0f).vec2(0f, 1f)
                .color(applyOpacity(syncColor(270), 1.0f - colorAnim)).next(),
            mesh.vec3(matrix, -sizeAnim + scale, -sizeAnim + scale, 0.0f).vec2(1f, 1f)
                .color(applyOpacity(syncColor(0), 1.0f - colorAnim)).next(),
            mesh.vec3(matrix, -sizeAnim + scale, -sizeAnim, 0.0f).vec2(1f, 0f)
                .color(applyOpacity(syncColor(180), 1.0f - colorAnim)).next(),
            mesh.vec3(matrix, -sizeAnim, -sizeAnim, 0.0f).vec2(0f, 0f)
                .color(applyOpacity(syncColor(90), 1.0f - colorAnim)).next(),
        )

        poseStack.popPose()
    }

    private fun syncColor(offset: Int): Color {
        val hue = Mth.frac((System.currentTimeMillis() + offset * 20L) / 4500.0f)
        val rainbow = Color.getHSBColor(hue, 0.65f, 1.0f)
        return Color(rainbow.red, rainbow.green, rainbow.blue, 255)
    }

    private fun applyOpacity(color: Color, opacity: Float): Color {
        val alpha = (color.alpha * opacity.coerceIn(0.0f, 1.0f)).roundToInt().coerceIn(0, 255)
        return Color(color.red, color.green, color.blue, alpha)
    }

    private data class Circle(val pos: Vec3, val timer: TickTimer)

}
