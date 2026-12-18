package com.github.epsilon.modules.impl.render.deltaforce

import com.github.epsilon.interfaces.BulkEntityVertexConsumer
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import net.minecraft.client.renderer.OrderedSubmitNodeCollector
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.state.AvatarRenderState
import net.minecraft.client.renderer.rendertype.RenderType
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.world.entity.HumanoidArm
import net.minecraft.world.entity.player.PlayerModelType
import org.joml.Matrix3f
import org.joml.Matrix4f
import org.joml.Quaternionf
import org.joml.Vector3f
import java.util.IdentityHashMap
import kotlin.collections.ArrayDeque
import kotlin.collections.indices
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.tan

class KnifeRenderer(
    private val data: KnifeData,
) : AutoCloseable {

    private class ModelScratch(boneCount: Int) {
        val poses: Array<KnifePose> = Array(boneCount) { KnifePose.identity() }
        val global: Array<Matrix4f> = Array(boneCount) { Matrix4f() }
        val skin: Array<Matrix4f> = Array(boneCount) { Matrix4f() }
        val combinedSkin: Array<Matrix4f> = Array(boneCount) { Matrix4f() }
        val combinedNormal: Array<Matrix3f> = Array(boneCount) { Matrix3f() }
    }

    private class PackedVertexLease(
        val buffer: IntArray,
        private val pool: ArrayDeque<IntArray>,
        private var remainingUses: Int,
    ) {
        fun release() {
            if (--remainingUses == 0 && pool.size < MAX_POOLED_BUFFERS_PER_MESH) {
                pool.addLast(buffer)
            }
        }
    }

    private val textures = KnifeTextureLoader(data)
    private val audio = KnifeAudioPlayer(data)
    private val animator = KnifeAnimator(data) { audio.resetClip() }

    private val firstPersonScratch = ModelScratch(data.firstPerson.bones.size)
    private val worldScratch = ModelScratch(data.world.bones.size)
    private val propScratches = Array(data.props.size) { index -> ModelScratch(data.props[index].model.bones.size) }
    private val meshPools = IdentityHashMap<KnifeMesh, ArrayDeque<IntArray>>()

    private val scratchPos = Vector3f()
    private val scratchNormal = Vector3f()
    private val scratchTempPos = Vector3f()
    private val scratchTempNormal = Vector3f()
    private val scratchLocalMatrix = Matrix4f()
    private val scratchParentNormal = Matrix3f()
    private val scratchBoneNormal = Matrix3f()
    private val scratchQuat = Quaternionf()
    private val identityPose = PoseStack()

    private var closed = false

    init {
        // 第三人称模型固定使用 idle 第 0 帧，初始化时预计算骨骼蒙皮矩阵即可。
        data.world.samplePosesInto(data.worldAnimations["idle"], 0.0, loop = false, worldScratch.poses, scratchQuat)
        data.world.computeSkinMatricesInto(
            worldScratch.poses,
            worldScratch.global,
            worldScratch.skin,
            scratchLocalMatrix
        )
    }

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
        data.firstPerson.computeSkinMatricesInto(
            frame.bones,
            firstPersonScratch.global,
            firstPersonScratch.skin,
            scratchLocalMatrix,
        )
        submitModel(
            model = data.firstPerson,
            scratch = firstPersonScratch,
            parent = weaponParent,
            queue = queue,
            light = light,
            materialEffects = config.materialEffects,
            outlineColor = config.outlineColor,
        )

        submitProps(frame, parent, queue, light, config.materialEffects, config.outlineColor)

        if (config.renderHands && avatar != null && !avatar.isInvisible) {
            renderHand(
                avatar, mainArm, true, rig.rightWrist, rig.rightForearm, parent, queue, light, config.handScale,
                config.outlineColor,
            )
            if (player.offhandItem.isEmpty) {
                val leftScale = config.handScale * data.gripAdjustments.leftHandScale
                renderHand(
                    avatar, mainArm, false, rig.leftWrist, rig.leftForearm, parent, queue, light, leftScale,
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
        submitModel(data.world, worldScratch, parent, queue, light, config.materialEffects, config.outlineColor)
    }

    override fun close() {
        if (closed) return
        closed = true
        audio.stopAll()
        textures.close()
        meshPools.clear()
    }

    private fun submitProps(
        frame: KnifeAnimator.Frame,
        parent: Matrix4f,
        queue: SubmitNodeCollector,
        light: Int,
        materialEffects: Boolean,
        outlineColor: Int,
    ) {
        for (index in data.props.indices) {
            val prop = data.props[index]
            val window = prop.clipWindows[frame.clip] ?: continue
            if (!window.contains(frame.clipTime)) continue
            val scratch = propScratches[index]
            prop.model.samplePosesInto(
                prop.animations[frame.clip],
                frame.clipTime,
                frame.loop,
                scratch.poses,
                scratchQuat
            )
            prop.model.computeSkinMatricesInto(scratch.poses, scratch.global, scratch.skin, scratchLocalMatrix)
            submitModel(prop.model, scratch, parent, queue, light, materialEffects, outlineColor)
        }
    }

    private fun submitModel(
        model: KnifeModel,
        scratch: ModelScratch,
        parent: Matrix4f,
        queue: SubmitNodeCollector,
        light: Int,
        materialEffects: Boolean,
        outlineColor: Int,
    ) {
        val skin = scratch.skin
        val combinedSkin = scratch.combinedSkin
        val combinedNormal = scratch.combinedNormal
        parent.normal(scratchParentNormal)

        // 将 parent 与每根骨骼矩阵预先相乘，避免逐顶点重复执行一次 4x4 + 3x3 变换。
        for (i in skin.indices) {
            val boneSkin = skin[i]
            combinedSkin[i].set(parent).mul(boneSkin)
            // 某些动画剪辑会将道具缩放到 0 以隐藏；奇异矩阵无法求逆转置，回退到零矩阵。
            if (abs(boneSkin.determinant3x3()) > 1e-12f) {
                boneSkin.normal(scratchBoneNormal)
                combinedNormal[i].set(scratchParentNormal).mul(scratchBoneNormal)
            } else {
                combinedNormal[i].zero()
            }
        }

        for (mesh in model.meshes) {
            val baseRenderType = textures.baseRenderType(mesh.material) ?: continue
            val emissionRenderType = if (materialEffects) textures.emissionRenderType(mesh.material) else null
            val outlineRenderType = if (outlineColor != 0) textures.outlineRenderType(mesh.material) else null
            val passCount = 1 + (if (emissionRenderType != null) 1 else 0) + (if (outlineRenderType != null) 1 else 0)

            val pool = meshPools.computeIfAbsent(mesh) { ArrayDeque() }
            val requiredInts = mesh.vertexCount * PACKED_INTS_PER_VERTEX
            val buffer = pool.removeFirstOrNull()?.takeIf { it.size == requiredInts } ?: IntArray(requiredInts)
            skinMeshInto(mesh, combinedSkin, combinedNormal, buffer)

            val lease = PackedVertexLease(buffer, pool, passCount)
            submitGeometry(queue, baseRenderType, lease, mesh.indices, if (mesh.isScreen) FULL_BRIGHT else light)
            if (emissionRenderType != null) {
                submitGeometry(queue.order(1), emissionRenderType, lease, mesh.indices, FULL_BRIGHT)
            }
            if (outlineRenderType != null) {
                submitOutlineGeometry(queue, outlineRenderType, lease, mesh.indices, outlineColor)
            }
        }
    }

    private fun skinMeshInto(
        mesh: KnifeMesh,
        combinedSkin: Array<Matrix4f>,
        combinedNormal: Array<Matrix3f>,
        out: IntArray,
    ) {
        val vertices = mesh.vertexCount
        val positions = mesh.positions
        val normals = mesh.normals
        val uvBits = mesh.uvBits
        val joints = mesh.joints
        val weights = mesh.weights
        val boneCounts = mesh.boneCounts

        for (v in 0 until vertices) {
            val posBase = v * 3
            val jointBase = v * 4
            val px = positions[posBase]
            val py = positions[posBase + 1]
            val pz = positions[posBase + 2]
            val nx = normals[posBase]
            val ny = normals[posBase + 1]
            val nz = normals[posBase + 2]

            val count = boneCounts[v].toInt()
            if (count == 1) {
                val boneIndex = joints[jointBase]
                scratchPos.set(px, py, pz)
                combinedSkin[boneIndex].transformPosition(scratchPos)
                scratchNormal.set(nx, ny, nz)
                combinedNormal[boneIndex].transform(scratchNormal)
            } else {
                scratchPos.zero()
                scratchNormal.zero()
                for (slot in 0 until count) {
                    val weight = weights[jointBase + slot]
                    val boneIndex = joints[jointBase + slot]
                    scratchTempPos.set(px, py, pz)
                    scratchPos.fma(weight, combinedSkin[boneIndex].transformPosition(scratchTempPos))
                    scratchTempNormal.set(nx, ny, nz)
                    scratchNormal.fma(weight, combinedNormal[boneIndex].transform(scratchTempNormal))
                }
            }

            if (scratchNormal.lengthSquared() > 1e-12f) {
                scratchNormal.normalize()
            } else {
                scratchNormal.set(0f, 1f, 0f)
            }

            val dst = v * PACKED_INTS_PER_VERTEX
            val uvBase = v * 2
            out[dst] = scratchPos.x.toRawBits()
            out[dst + 1] = scratchPos.y.toRawBits()
            out[dst + 2] = scratchPos.z.toRawBits()
            out[dst + 3] = uvBits[uvBase]
            out[dst + 4] = uvBits[uvBase + 1]
            out[dst + 5] = packNormal(scratchNormal.x, scratchNormal.y, scratchNormal.z)
        }
    }

    private fun submitGeometry(
        queue: OrderedSubmitNodeCollector,
        renderType: RenderType,
        lease: PackedVertexLease,
        indices: IntArray,
        light: Int,
    ) {
        queue.submitCustomGeometry(identityPose, renderType) { _, consumer ->
            try {
                if (consumer !is BulkEntityVertexConsumer ||
                    !consumer.putPackedEntityQuads(lease.buffer, indices, OverlayTexture.NO_OVERLAY, light)
                ) {
                    emitFallback(consumer, lease.buffer, indices, light)
                }
            } finally {
                lease.release()
            }
        }
    }

    private fun submitOutlineGeometry(
        queue: OrderedSubmitNodeCollector,
        renderType: RenderType,
        lease: PackedVertexLease,
        indices: IntArray,
        outlineColor: Int,
    ) {
        queue.submitCustomGeometry(identityPose, renderType) { _, consumer ->
            try {
                emitOutline(consumer, lease.buffer, indices, outlineColor)
            } finally {
                lease.release()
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
        private const val PACKED_INTS_PER_VERTEX = 6
        private const val MAX_POOLED_BUFFERS_PER_MESH = 8
        private const val VANILLA_HAND_FOV_RADIANS = 70.0 * PI / 180.0

        private fun computeProjectionScale(weaponFovDegrees: Float): Float {
            val weaponFovRadians = weaponFovDegrees.toDouble() * PI / 180.0
            return (tan(VANILLA_HAND_FOV_RADIANS / 2.0) / tan(weaponFovRadians / 2.0)).toFloat()
        }

        private fun packNormal(nx: Float, ny: Float, nz: Float): Int {
            val bx = (nx.coerceIn(-1f, 1f) * 127f).toInt() and 0xFF
            val by = (ny.coerceIn(-1f, 1f) * 127f).toInt() and 0xFF
            val bz = (nz.coerceIn(-1f, 1f) * 127f).toInt() and 0xFF
            return bx or (by shl 8) or (bz shl 16)
        }

        private fun emitOutline(consumer: VertexConsumer, packed: IntArray, indices: IntArray, outlineColor: Int) {
            var i = 0
            while (i + 2 < indices.size) {
                emitOutlineVertex(consumer, packed, indices[i] * PACKED_INTS_PER_VERTEX, outlineColor)
                emitOutlineVertex(consumer, packed, indices[i + 1] * PACKED_INTS_PER_VERTEX, outlineColor)
                val v2 = indices[i + 2] * PACKED_INTS_PER_VERTEX
                emitOutlineVertex(consumer, packed, v2, outlineColor)
                emitOutlineVertex(consumer, packed, v2, outlineColor)
                i += 3
            }
        }

        private fun emitOutlineVertex(consumer: VertexConsumer, packed: IntArray, offset: Int, outlineColor: Int) {
            consumer
                .addVertex(
                    Float.fromBits(packed[offset]),
                    Float.fromBits(packed[offset + 1]),
                    Float.fromBits(packed[offset + 2]),
                )
                .setUv(
                    Float.fromBits(packed[offset + 3]),
                    Float.fromBits(packed[offset + 4]),
                )
                .setColor(outlineColor)
        }

        private fun emitFallback(consumer: VertexConsumer, packed: IntArray, indices: IntArray, light: Int) {
            var i = 0
            while (i + 2 < indices.size) {
                emitPackedVertex(consumer, packed, indices[i] * PACKED_INTS_PER_VERTEX, light)
                emitPackedVertex(consumer, packed, indices[i + 1] * PACKED_INTS_PER_VERTEX, light)
                val v2 = indices[i + 2] * PACKED_INTS_PER_VERTEX
                emitPackedVertex(consumer, packed, v2, light)
                emitPackedVertex(consumer, packed, v2, light)
                i += 3
            }
        }

        private fun emitPackedVertex(consumer: VertexConsumer, packed: IntArray, offset: Int, light: Int) {
            val normalBits = packed[offset + 5]
            val nx = normalBits.toByte().toFloat() / 127f
            val ny = (normalBits ushr 8).toByte().toFloat() / 127f
            val nz = (normalBits ushr 16).toByte().toFloat() / 127f
            consumer.addVertex(
                Float.fromBits(packed[offset]),
                Float.fromBits(packed[offset + 1]),
                Float.fromBits(packed[offset + 2]),
                -1,
                Float.fromBits(packed[offset + 3]),
                Float.fromBits(packed[offset + 4]),
                OverlayTexture.NO_OVERLAY,
                light,
                nx,
                ny,
                nz,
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
