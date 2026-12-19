package com.github.epsilon.modules.impl.render

import com.github.epsilon.assets.resources.TextureStorage
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.LevelUpdateEvent
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.events.impl.Render3DEvent
import com.github.epsilon.graphics.render3d.MeshBuilder
import com.github.epsilon.graphics.render3d.MeshRenderer
import com.github.epsilon.graphics.render3d.Render3DPipelines
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.mojang.math.Axis
import net.minecraft.util.Mth
import java.awt.Color
import java.util.concurrent.ThreadLocalRandom
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

object Absorption : Module("Absorption", Category.RENDER) {

    private enum class ColorMode {
        Custom,
        Sync,
        RGB,
        Sky,
        LightRGB,
    }

    private val colorMode by enumSetting("Color Mode", ColorMode.Custom)
    private val color by colorSetting("Color", Color.ORANGE, visible = { colorMode == ColorMode.Custom })

    private val spheres = ArrayList<Sphere>()
    private val mesh: MeshBuilder by lazy { MeshBuilder(Render3DPipelines.WORLD_TEXTURED_ADDITIVE_DEPTH) }

    init {
        onDisable {
            spheres.clear()
        }

        handler<GameLeftEvent> {
            spheres.clear()
        }

        handler<LevelUpdateEvent> {
            spheres.clear()
        }

        safeEventHandler<PlayerTickEvent.Pre> {
            val random = ThreadLocalRandom.current()
            for (sphere in spheres) {
                val iterator = sphere.particles.iterator()
                while (iterator.hasNext()) {
                    val particle = iterator.next()
                    particle.age++
                    particle.prevYaw = particle.yaw
                    particle.yaw += particle.spinSpeed
                    particle.prevAlpha = particle.alpha

                    if (particle.fadeIn) {
                        particle.alpha += 0.2f
                        if (particle.alpha >= 1.0f) {
                            particle.alpha = 1.0f
                            if (random.nextInt(1000) < 5) {
                                particle.fadeIn = false
                            }
                        }
                    } else {
                        particle.alpha -= 0.2f
                        if (particle.alpha <= 0.0f) {
                            iterator.remove()
                            continue
                        }
                    }

                    if (particle.age > particle.lifeTime) {
                        particle.fadeIn = false
                    }
                }
            }

            spheres.removeAll { sphere ->
                sphere.particles.isEmpty() && level.getEntity(sphere.playerId) == null
            }
        }

        safeEventHandler<Render3DEvent> { event ->
            val random = ThreadLocalRandom.current()
            for (candidate in level.players()) {
                if (candidate === player) continue

                val ratio = (candidate.absorptionAmount / 16.0f).coerceIn(0.0f, 1.0f)
                val targetCount = (60 * ratio).toInt()
                val sphere = spheres.firstOrNull { it.playerId == candidate.id }

                if (sphere == null) {
                    if (targetCount > 0) {
                        val particles = ArrayList<Particle3D>(targetCount)
                        repeat(targetCount) {
                            particles.add(createParticle(random))
                        }
                        spheres.add(Sphere(candidate.id, particles))
                    }
                    continue
                }

                val currentSize = sphere.particles.size
                if (currentSize < targetCount) {
                    sphere.particles.add(createParticle(random))
                } else if (currentSize > targetCount) {
                    val excess = currentSize - targetCount
                    var aged = 0
                    for (particle in sphere.particles) {
                        if (aged < excess) {
                            particle.age += 5
                            aged++
                        } else {
                            break
                        }
                    }
                }
            }

            if (spheres.all { it.particles.isEmpty() }) return@safeEventHandler

            val cameraPos = mc.gameRenderer.mainCamera().position()
            val partialTick = mc.deltaTracker.getGameTimeDeltaPartialTick(true)
            val stack = event.poseStack

            mesh.begin(worldSpace = false)

            for (sphere in spheres) {
                val entity = level.getEntity(sphere.playerId) ?: continue
                val entityX = Mth.lerp(partialTick.toDouble(), entity.xo, entity.x)
                val entityY = Mth.lerp(partialTick.toDouble(), entity.yo, entity.y) + 1.0
                val entityZ = Mth.lerp(partialTick.toDouble(), entity.zo, entity.z)

                for (particle in sphere.particles) {
                    val yawRad = Math.toRadians(Mth.lerp(partialTick, particle.prevYaw, particle.yaw).toDouble())
                    val pitchRad = Math.toRadians(particle.pitch.toDouble())
                    val cosPitch = cos(pitchRad)
                    val px = entityX + cos(yawRad) * particle.radius * cosPitch
                    val py = entityY + sin(pitchRad) * particle.radius
                    val pz = entityZ + sin(yawRad) * particle.radius * cosPitch

                    val dx = px - entityX
                    val dy = py - entityY
                    val dz = pz - entityZ
                    val rotY = (-Math.toDegrees(atan2(dz, dx))).toFloat() + 90.0f
                    val horizDist = sqrt(dx * dx + dz * dz)
                    val rotX = Math.toDegrees(atan2(dy, horizDist)).toFloat()

                    val alpha = Mth.lerp(partialTick, particle.prevAlpha, particle.alpha)
                    val size = 0.4f * alpha
                    if (size <= 0.0f) continue

                    val argb = withAlpha(resolveColor(particle.age), alpha)

                    stack.pushPose()
                    stack.translate(px - cameraPos.x, py - cameraPos.y, pz - cameraPos.z)
                    stack.rotateDegrees(Axis.YP, rotY)
                    stack.rotateDegrees(Axis.XP, -rotX)
                    stack.translate(-size / 2.0, -size / 2.0, 0.0)

                    val matrix = stack.last().pose()
                    mesh.quad(
                        mesh.vec3(matrix, 0.0f, size, 0.0f).vec2(1f, 0f).color(argb).next(),
                        mesh.vec3(matrix, size, size, 0.0f).vec2(0f, 0f).color(argb).next(),
                        mesh.vec3(matrix, size, 0.0f, 0.0f).vec2(0f, 1f).color(argb).next(),
                        mesh.vec3(matrix, 0.0f, 0.0f, 0.0f).vec2(1f, 1f).color(argb).next(),
                    )
                    stack.popPose()
                }
            }

            MeshRenderer.begin()
                .pipeline(Render3DPipelines.WORLD_TEXTURED_ADDITIVE_DEPTH)
                .mesh(mesh)
                .texture("u_Texture", TextureStorage.HEART)
                .end()
        }
    }

    private fun createParticle(random: ThreadLocalRandom): Particle3D {
        val yaw = random.nextFloat() * 360.0f
        return Particle3D(
            yaw = yaw,
            prevYaw = yaw,
            pitch = random.nextFloat() * 360.0f,
            radius = 1.0f + random.nextFloat() * 0.2f,
            spinSpeed = 1.5f + random.nextFloat() * 1.0f,
            lifeTime = random.nextInt(15, 35),
        )
    }

    private fun resolveColor(offset: Int): Color {
        if (colorMode == ColorMode.Custom) return color
        if (colorMode == ColorMode.Sync) return syncColor(offset)
        val hue = ((System.currentTimeMillis() / 18 + offset) % 360) / 360.0f
        val saturation = when (colorMode) {
            ColorMode.Sky -> 0.5f
            ColorMode.LightRGB -> 0.6f
            else -> 1.0f
        }
        return Color.getHSBColor(hue, saturation, 1.0f)
    }

    private fun syncColor(offset: Int): Color {
        val angle = ((System.currentTimeMillis() / 14.0 + offset) % 360).toInt()
        val progress = (if (angle < 180) angle else 360 - angle) / 360.0f
        val primary = MD3Theme.PRIMARY
        val secondary = MD3Theme.SECONDARY
        return Color(
            Mth.lerp(progress, primary.red.toFloat(), secondary.red.toFloat()).toInt(),
            Mth.lerp(progress, primary.green.toFloat(), secondary.green.toFloat()).toInt(),
            Mth.lerp(progress, primary.blue.toFloat(), secondary.blue.toFloat()).toInt(),
            Mth.lerp(progress, primary.alpha.toFloat(), secondary.alpha.toFloat()).toInt(),
        )
    }

    private fun withAlpha(color: Color, alpha: Float): Int =
        ((color.alpha * alpha.coerceIn(0.0f, 1.0f)).toInt() shl 24) or (color.rgb and 0xFFFFFF)

    private class Sphere(
        val playerId: Int,
        val particles: MutableList<Particle3D> = ArrayList(),
    )

    private class Particle3D(
        var yaw: Float,
        var prevYaw: Float = yaw,
        val pitch: Float,
        val radius: Float,
        var alpha: Float = 0.0f,
        var prevAlpha: Float = 0.0f,
        var fadeIn: Boolean = true,
        val spinSpeed: Float,
        val lifeTime: Int,
        var age: Int = 0,
    )

}
