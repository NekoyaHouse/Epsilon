package com.github.epsilon.modules.impl.render.deltaforce

import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.state.AvatarRenderState
import net.minecraft.client.renderer.rendertype.RenderType
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.world.entity.HumanoidArm
import net.minecraft.world.entity.player.PlayerModelType
import org.joml.Matrix3f
import org.joml.Matrix4f
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.tan

class KnifeRenderer(
    private val data: KnifeData,
) : AutoCloseable {

    private val textures = KnifeTextureLoader(data)
    private val audio = KnifeAudioPlayer(data)
    private val animator = KnifeAnimator(data) { audio.resetClip() }

    private val scratchPos = Vector3f()
    private val scratchNormal = Vector3f()
    private val scratchTempPos = Vector3f()
    private val scratchTempNormal = Vector3f()
    private val identityPose = PoseStack()

    private var closed = false

    fun prepareFrame(): Boolean = !closed && textures.prepareFrame()

    fun preparationProgress(): Float = if (closed) 0f else textures.progress()

    fun equip(sheathed: Boolean, special: Boolean) {
        animator.equip(sheathed, special)
    }

    fun inspect(sheathed: Boolean, special: Boolean) {
        animator.inspect(sheathed, special)
    }

    fun attack(sheathed: Boolean) {
        animator.attack(sheathed)
    }

    fun stopSounds() {
        audio.stopAll()
    }

    fun renderFirstPerson(
        avatar: AvatarRenderState?,
        stack: PoseStack,
        queue: SubmitNodeCollector,
        light: Int,
        config: FirstPersonRenderConfig,
    ) {
        if (!prepareFrame()) return
        val player = mc.player ?: return

        val isMoving = player.deltaMovement.horizontalDistanceSqr() > 0.001
        val frame = animator.advance(
            paused = mc.isPaused,
            isMoving = isMoving,
            isSprinting = player.isSprinting,
            smooth = config.smoothMovement,
            sprintAnimation = config.sprintAnimation,
            sheathed = config.sheathed,
        ) ?: return

        if (config.playSounds && frame.isActionActive) {
            audio.update(frame.clip, frame.clipTime, config.soundVolume)
        } else if (!config.playSounds) {
            audio.stopAll()
        }

        val projectionScale = computeProjectionScale(data.playback.weaponFov)
        val mainArm = player.mainArm
        val parent = Matrix4f(stack.last().pose())
            .scale(projectionScale, projectionScale, 1f)
            .scale(-1f, 1f, -1f)
        if (mainArm == HumanoidArm.LEFT) {
            parent.scale(-1f, 1f, 1f)
        }

        val rig = KnifeHandRig.sample(data, frame.hands, frame.clip, frame.clipTime, config.weaponScale)
        val weaponParent = Matrix4f(parent).mul(rig.weapon)
        submitModel(
            model = data.firstPerson,
            skin = data.firstPerson.computeSkinMatrices(frame.bones),
            parent = weaponParent,
            queue = queue,
            light = light,
            materialEffects = config.materialEffects,
            outlineColor = config.outlineColor,
        )

        submitProps(frame, parent, queue, light, config.materialEffects, config.outlineColor)

        if (config.renderHands && avatar != null && !avatar.isInvisible) {
            renderHand(
                avatar,
                mainArm,
                true,
                rig.rightWrist,
                rig.rightForearm,
                parent,
                queue,
                light,
                config.handScale,
                config.outlineColor,
            )
            if (player.offhandItem.isEmpty) {
                val leftScale = config.handScale * data.gripAdjustments.leftHandScale
                renderHand(
                    avatar,
                    mainArm,
                    false,
                    rig.leftWrist,
                    rig.leftForearm,
                    parent,
                    queue,
                    light,
                    leftScale,
                    config.outlineColor,
                )
            }
        }
    }

    fun renderThirdPerson(
        arm: HumanoidArm,
        stack: PoseStack,
        queue: SubmitNodeCollector,
        light: Int,
        config: ThirdPersonRenderConfig,
    ) {
        if (!prepareFrame()) return
        val parent = Matrix4f(stack.last().pose())
            .rotateX((PI / 2.0).toFloat())
            .scale(if (arm == HumanoidArm.LEFT) -config.scale else config.scale, config.scale, config.scale)
            .translate(0f, -0.06f, 0f)
        val skin = data.world.computeSkinMatrices(data.worldAnimations["idle"], 0.0, loop = false)
        submitModel(data.world, skin, parent, queue, light, config.materialEffects, config.outlineColor)
    }

    override fun close() {
        if (closed) return
        closed = true
        audio.stopAll()
        textures.close()
    }

    private fun submitProps(
        frame: KnifeAnimator.Frame,
        parent: Matrix4f,
        queue: SubmitNodeCollector,
        light: Int,
        materialEffects: Boolean,
        outlineColor: Int,
    ) {
        for ((val model, val animations, val clipWindows) in data.props) {
            val window = clipWindows[frame.clip] ?: continue
            if (!window.contains(frame.clipTime)) continue
            val skin = model.computeSkinMatrices(animations[frame.clip], frame.clipTime, frame.loop)
            submitModel(model, skin, parent, queue, light, materialEffects, outlineColor)
        }
    }

    private fun submitModel(
        model: KnifeModel,
        skin: Array<Matrix4f>,
        parent: Matrix4f,
        queue: SubmitNodeCollector,
        light: Int,
        materialEffects: Boolean,
        outlineColor: Int,
    ) {
        val parentNormal = parent.normal(Matrix3f())
        val normalMatrices = Array(skin.size) { index ->
            // 某些动画剪辑会将道具缩放到 0 以隐藏；奇异矩阵无法求逆转置，回退到零矩阵。
            if (abs(skin[index].determinant3x3()) > 1e-12f) {
                skin[index].normal(Matrix3f())
            } else {
                Matrix3f()
            }
        }

        for (mesh in model.meshes) {
            val baseTexture = textures.baseTexture(mesh.material) ?: continue
            val snapshot = skinMesh(mesh, skin, normalMatrices, parent, parentNormal)
            val isScreen = "screen" in mesh.material
            val renderType = if (isScreen) {
                RenderTypes.entityTranslucentEmissive(baseTexture)
            } else {
                RenderTypes.entityCutout(baseTexture)
            }
            val meshLight = if (isScreen) FULL_BRIGHT else light
            submitGeometry(queue, renderType, snapshot, mesh.indices, meshLight)
            if (outlineColor != 0) {
                submitGeometry(
                    queue,
                    RenderTypes.outline(baseTexture),
                    snapshot,
                    mesh.indices,
                    FULL_BRIGHT,
                    outlineColor,
                )
            }

            if (materialEffects) {
                val emissionTexture = textures.emissionTexture(mesh.material)
                if (emissionTexture != null) {
                    submitGeometry(
                        queue,
                        RenderTypes.entityTranslucentEmissive(emissionTexture),
                        snapshot,
                        mesh.indices,
                        FULL_BRIGHT,
                    )
                }
            }
        }
    }

    private fun skinMesh(
        mesh: KnifeMesh,
        skin: Array<Matrix4f>,
        normalMatrices: Array<Matrix3f>,
        parent: Matrix4f,
        parentNormal: Matrix3f,
    ): FloatArray {
        val vertices = mesh.vertexCount
        val snapshot = FloatArray(vertices * FLOATS_PER_VERTEX)
        val positions = mesh.positions
        val normals = mesh.normals
        val uv = mesh.uv
        val joints = mesh.joints
        val weights = mesh.weights

        for (v in 0 until vertices) {
            scratchPos.zero()
            scratchNormal.zero()
            val posBase = v * 3
            val jointBase = v * 4
            val px = positions[posBase]
            val py = positions[posBase + 1]
            val pz = positions[posBase + 2]
            val nx = normals[posBase]
            val ny = normals[posBase + 1]
            val nz = normals[posBase + 2]

            for (slot in 0 until 4) {
                val weight = weights[jointBase + slot]
                if (weight <= 0f) continue
                val boneIndex = joints[jointBase + slot]
                scratchTempPos.set(px, py, pz)
                scratchPos.fma(weight, skin[boneIndex].transformPosition(scratchTempPos))
                scratchTempNormal.set(nx, ny, nz)
                scratchNormal.fma(weight, normalMatrices[boneIndex].transform(scratchTempNormal))
            }

            parent.transformPosition(scratchPos)
            parentNormal.transform(scratchNormal)
            if (scratchNormal.lengthSquared() > 1e-12f) {
                scratchNormal.normalize()
            } else {
                scratchNormal.set(0f, 1f, 0f)
            }

            val out = v * FLOATS_PER_VERTEX
            val uvBase = v * 2
            snapshot[out] = scratchPos.x
            snapshot[out + 1] = scratchPos.y
            snapshot[out + 2] = scratchPos.z
            snapshot[out + 3] = scratchNormal.x
            snapshot[out + 4] = scratchNormal.y
            snapshot[out + 5] = scratchNormal.z
            snapshot[out + 6] = uv[uvBase]
            snapshot[out + 7] = uv[uvBase + 1]
        }
        return snapshot
    }

    private fun submitGeometry(
        queue: SubmitNodeCollector,
        renderType: RenderType,
        vertices: FloatArray,
        indices: IntArray,
        light: Int,
        color: Int = -1,
    ) {
        queue.submitCustomGeometry(identityPose, renderType) { _, consumer ->
            var i = 0
            while (i < indices.size) {
                emitVertex(consumer, vertices, indices[i] * FLOATS_PER_VERTEX, light, color)
                emitVertex(consumer, vertices, indices[i + 1] * FLOATS_PER_VERTEX, light, color)
                emitVertex(consumer, vertices, indices[i + 2] * FLOATS_PER_VERTEX, light, color)
                emitVertex(consumer, vertices, indices[i + 2] * FLOATS_PER_VERTEX, light, color)
                i += 3
            }
        }
    }

    private fun renderHand(
        state: AvatarRenderState,
        mainArm: HumanoidArm,
        sourceRight: Boolean,
        wrist: Matrix4f,
        forearm: Matrix4f,
        parent: Matrix4f,
        queue: SubmitNodeCollector,
        light: Int,
        width: Float,
        outlineColor: Int,
    ) {
        val renderer = mc.entityRenderDispatcher.getRenderer(state)
        val model = renderer.model
        val bodySkin = state.skin.body()

        val right = sourceRight == (mainArm == HumanoidArm.RIGHT)
        val palmLength = data.grip.palmLength(sourceRight)
        val fit = computeArmTransform(
            wrist = wrist,
            forearm = forearm,
            right = sourceRight,
            slim = state.skin.model() == PlayerModelType.SLIM,
            palmLength = palmLength,
            width = width,
        )
        val transform = Matrix4f(parent).mul(fit)
        val poseStack = PoseStack().apply {
            last().pose().set(transform)
            last().normal().set(transform.normal(Matrix3f()))
        }

        val armPart = if (right) model.rightArm else model.leftArm
        val sleevePart = if (right) model.rightSleeve else model.leftSleeve
        armPart.resetPose()
        armPart.visible = true
        armPart.zRot = if (right) 0.1f else -0.1f
        sleevePart.resetPose()
        sleevePart.visible = if (right) state.showRightSleeve else state.showLeftSleeve

        val renderType = RenderTypes.entityTranslucent(bodySkin.texturePath())
        queue.submitModelPart(armPart, poseStack, renderType, light, OverlayTexture.NO_OVERLAY, null, -1, outlineColor)
    }

    companion object {
        private const val FULL_BRIGHT = 0x00f000f0
        private const val FLOATS_PER_VERTEX = 8
        private const val VANILLA_HAND_FOV_RADIANS = 70.0 * PI / 180.0

        private fun computeProjectionScale(weaponFovDegrees: Float): Float {
            val weaponFovRadians = weaponFovDegrees.toDouble() * PI / 180.0
            return (tan(VANILLA_HAND_FOV_RADIANS / 2.0) / tan(weaponFovRadians / 2.0)).toFloat()
        }

        private fun emitVertex(consumer: VertexConsumer, data: FloatArray, offset: Int, light: Int, color: Int) {
            consumer.addVertex(
                data[offset],
                data[offset + 1],
                data[offset + 2],
                color,
                data[offset + 6],
                data[offset + 7],
                OverlayTexture.NO_OVERLAY,
                light,
                data[offset + 3],
                data[offset + 4],
                data[offset + 5],
            )
        }

        private fun computeArmTransform(
            wrist: Matrix4f,
            forearm: Matrix4f,
            right: Boolean,
            slim: Boolean,
            palmLength: Float,
            width: Float,
        ): Matrix4f {
            val hand = wrist.getTranslation(Vector3f())
            val elbow = forearm.getTranslation(Vector3f())
            val length = hand.distance(elbow)
            if (length < 1e-5f) return wrist

            val up = Vector3f(hand).sub(elbow).normalize()
            val forward = wrist.transformDirection(0f, 0f, 1f, Vector3f())
            forward.fma(-forward.dot(up), up)
            if (forward.lengthSquared() < 1e-10f) {
                forward.set(wrist.transformDirection(1f, 0f, 0f, Vector3f())).cross(up)
            }
            forward.normalize()
            val side = Vector3f(up).cross(forward).normalize()
            forward.set(side).cross(up).normalize()

            val orientation = Matrix4f()
                .m00(side.x).m01(side.y).m02(side.z)
                .m10(up.x).m11(up.y).m12(up.z)
                .m20(forward.x).m21(forward.y).m22(forward.z)

            val scale = (length + palmLength) / 0.75f
            val direction = if (right) -1f else 1f
            val angle = -direction * 0.1f
            val pivot = Vector3f(direction * (if (slim) 0.5f else 1f) / 16f, -0.125f + length / scale, 0f)
                .rotateZ(angle)
                .add(direction * 5f / 16f, 0.125f, 0f)

            return Matrix4f()
                .translation(hand)
                .mul(orientation)
                .scale(width, 1f, width)
                .rotateZ(-angle)
                .scale(scale)
                .translate(-pivot.x, -pivot.y, -pivot.z)
        }
    }
}
