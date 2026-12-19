package com.github.epsilon.modules.impl.render

import com.github.epsilon.assets.resources.TextureStorage
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.*
import com.github.epsilon.graphics.render3d.MeshBuilder
import com.github.epsilon.graphics.render3d.MeshRenderer
import com.github.epsilon.graphics.render3d.Render3DPipelines
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import net.minecraft.core.BlockPos
import net.minecraft.network.protocol.game.ClientboundLevelEventPacket
import net.minecraft.util.Mth
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownSplashPotion
import net.minecraft.world.level.block.LevelEvent
import net.minecraft.world.phys.Vec3
import java.awt.Color
import java.util.concurrent.ThreadLocalRandom

object BuffEffect : Module("Buff Effect", Category.RENDER) {

    private const val WATER_BOTTLE_COLOR = -13083194 // 0xFF385DC6

    private val effects = ArrayList<Effect>()
    private val particles = ArrayList<Particle>()

    @Volatile
    private var lastColor: Int = -1

    private val mesh: MeshBuilder by lazy { MeshBuilder(Render3DPipelines.WORLD_TEXTURED_ADDITIVE_DEPTH) }

    init {
        onDisable {
            clearState()
        }

        handler<GameLeftEvent> {
            clearState()
        }

        handler<LevelUpdateEvent> {
            clearState()
        }

        handler<PacketEvent.Receive> { event ->
            val packet = event.packet as? ClientboundLevelEventPacket ?: return@handler
            if (packet.type != LevelEvent.PARTICLES_INSTANT_POTION_SPLASH &&
                packet.type != LevelEvent.PARTICLES_SPELL_POTION_SPLASH
            ) return@handler

            val rgb = (0xFF shl 24) or (packet.data and 0xFFFFFF)
            if (rgb == WATER_BOTTLE_COLOR) return@handler
            lastColor = rgb
        }

        safeEventHandler<ClientEntityEvent.Removed> { event ->
            val potion = event.entity as? ThrownSplashPotion ?: return@safeEventHandler
            val pos = Vec3.atCenterOf(BlockPos.containing(potion.position())).add(0.0, -0.5, 0.0)
            effects.add(Effect(pos, lastColor))
        }

        safeEventHandler<PlayerTickEvent.Pre> {
            particles.removeAll { it.tick() }

            val random = ThreadLocalRandom.current()
            effects.removeAll { effect ->
                if (effect.age == 3) {
                    val baseColor = Color(effect.color)
                    repeat(25) {
                        particles.add(
                            Particle(
                                position = effect.pos.add(
                                    random.nextDouble(-3.0, 3.0),
                                    0.0,
                                    random.nextDouble(-3.0, 3.0),
                                ),
                                size = 0.25f,
                                maxAge = 12,
                                velocity = Vec3(
                                    random.nextDouble() / 2.0 - 0.25,
                                    random.nextDouble() / 4.0,
                                    random.nextDouble() / 2.0 - 0.25,
                                ),
                                color = baseColor,
                            )
                        )
                    }
                    val glowColor = Color(baseColor.red, baseColor.green, baseColor.blue, 127)
                    for (i in 0 until 5) {
                        particles.add(
                            Particle(
                                position = effect.pos.add(0.0, -0.3, 0.0),
                                size = 6.0f,
                                maxAge = 4,
                                velocity = Vec3(0.0, i * 0.15, 0.0),
                                color = glowColor,
                            )
                        )
                    }
                }
                val oldAge = effect.age
                effect.age = oldAge + 1
                oldAge > 30
            }
        }

        safeEventHandler<Render3DEvent> { event ->
            if (effects.isEmpty() && particles.isEmpty()) return@safeEventHandler

            val stack = event.poseStack
            val camera = mc.gameRenderer.gameRenderState().levelRenderState.cameraRenderState
            val cameraPos = camera.pos
            val partialTick = mc.deltaTracker.getGameTimeDeltaPartialTick(true)

            if (effects.isNotEmpty()) {
                mesh.begin(worldSpace = false)
                for (effect in effects) {
                    val progress = effectProgress(effect, partialTick)
                    if (progress <= 0.0f) continue
                    val crackColor = withAlpha(effect.color, progress * 0.3f)

                    stack.pushPose()
                    stack.translate(
                        effect.pos.x - cameraPos.x,
                        effect.pos.y + 0.05 - cameraPos.y,
                        effect.pos.z - cameraPos.z,
                    )
                    stack.rotateDegrees(Axis.XP, -90.0f)
                    drawQuad(stack, mesh, 8.0f, crackColor, zOffset = 0.0)
                    stack.popPose()
                }
                MeshRenderer.begin()
                    .pipeline(Render3DPipelines.WORLD_TEXTURED_ADDITIVE_DEPTH)
                    .mesh(mesh)
                    .texture("u_Texture", TextureStorage.CRACK)
                    .end()

                mesh.begin(worldSpace = false)
                for (effect in effects) {
                    val progress = effectProgress(effect, partialTick)
                    val circleSize = 8.0f * progress
                    if (circleSize <= 0.0f) continue
                    val circleColor = withAlpha(effect.color, progress)

                    stack.pushPose()
                    stack.translate(
                        effect.pos.x - cameraPos.x,
                        effect.pos.y + 0.05 - cameraPos.y,
                        effect.pos.z - cameraPos.z,
                    )
                    stack.rotateDegrees(Axis.XP, -90.0f)
                    drawQuad(stack, mesh, circleSize, circleColor, zOffset = 0.0)
                    stack.popPose()
                }
                MeshRenderer.begin()
                    .pipeline(Render3DPipelines.WORLD_TEXTURED_ADDITIVE_DEPTH)
                    .mesh(mesh)
                    .texture("u_Texture", TextureStorage.CIRCLE)
                    .end()
            }

            if (particles.isNotEmpty()) {
                mesh.begin(worldSpace = false)
                for (particle in particles) {
                    if (!camera.cullFrustum.pointInFrustum(
                            particle.position.x,
                            particle.position.y,
                            particle.position.z,
                        )
                    ) continue

                    val pos = particle.prevPosition.lerp(particle.position, partialTick.toDouble()).subtract(cameraPos)
                    val progress =
                        (Mth.lerp(
                            partialTick,
                            particle.remaining + 1.0f,
                            particle.remaining.toFloat()
                        ) / particle.maxAge)
                            .coerceIn(0.0f, 1.0f)
                    val size = particle.size * progress
                    if (size <= 0.0f) continue
                    val argb = withAlpha(particle.color, progress)

                    stack.pushPose()
                    stack.translate(pos.x, pos.y, pos.z)
                    stack.rotateDegrees(Axis.YP, -camera.yRot)
                    stack.rotateDegrees(Axis.XP, camera.xRot)
                    drawQuad(stack, mesh, size, argb, zOffset = -0.01)
                    stack.popPose()
                }
                MeshRenderer.begin()
                    .pipeline(Render3DPipelines.WORLD_TEXTURED_ADDITIVE_DEPTH)
                    .mesh(mesh)
                    .texture("u_Texture", TextureStorage.FIREFLY)
                    .end()
            }
        }
    }

    private fun clearState() {
        effects.clear()
        particles.clear()
        lastColor = -1
    }

    private fun effectProgress(effect: Effect, partialTick: Float): Float {
        val t = Mth.lerp(partialTick, maxOf(1, effect.age - 1).toFloat(), effect.age.toFloat())
        val raw = when {
            effect.age < 3 -> t / 3.0f
            effect.age > 25 -> 1.0f - (t - 25.0f) / 5.0f
            else -> 1.0f
        }
        return raw.coerceIn(0.0f, 1.0f)
    }

    private fun drawQuad(stack: PoseStack, mesh: MeshBuilder, size: Float, color: Int, zOffset: Double) {
        stack.translate(-size / 2.0, -size / 2.0, zOffset)
        val matrix = stack.last().pose()
        mesh.quad(
            mesh.vec3(matrix, 0.0f, size, 0.0f).vec2(1f, 0f).color(color).next(),
            mesh.vec3(matrix, size, size, 0.0f).vec2(0f, 0f).color(color).next(),
            mesh.vec3(matrix, size, 0.0f, 0.0f).vec2(0f, 1f).color(color).next(),
            mesh.vec3(matrix, 0.0f, 0.0f, 0.0f).vec2(1f, 1f).color(color).next(),
        )
    }

    private fun withAlpha(rgb: Int, alpha: Float): Int =
        ((255.0f * alpha.coerceIn(0.0f, 1.0f)).toInt() shl 24) or (rgb and 0xFFFFFF)

    private fun withAlpha(color: Color, alpha: Float): Int =
        ((color.alpha * alpha.coerceIn(0.0f, 1.0f)).toInt() shl 24) or (color.rgb and 0xFFFFFF)

    private class Effect(
        val pos: Vec3,
        val color: Int,
        var age: Int = 0,
    )

    private class Particle(
        var position: Vec3,
        val size: Float,
        val maxAge: Int,
        var velocity: Vec3,
        val color: Color,
    ) {
        var prevPosition: Vec3 = position
        var remaining: Int = maxAge

        fun tick(): Boolean {
            if (--remaining < 0) return true
            prevPosition = position
            position = position.add(velocity)
            velocity = velocity.scale(0.99).add(0.0, -0.03, 0.0)
            return false
        }
    }

}
