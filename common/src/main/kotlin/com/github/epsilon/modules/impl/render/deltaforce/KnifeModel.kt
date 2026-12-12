package com.github.epsilon.modules.impl.render.deltaforce

import org.joml.Matrix4f
import org.joml.Quaternionf
import org.joml.Vector3f
import java.io.IOException
import kotlin.math.abs

data class KnifePose(
    val position: Vector3f,
    val rotation: Quaternionf,
    val scale: Vector3f,
) {
    fun toMatrix(): Matrix4f = Matrix4f().translationRotateScale(position, rotation, scale)

    fun toMatrix(dest: Matrix4f): Matrix4f = dest.translationRotateScale(position, rotation, scale)

    fun setFrom(other: KnifePose) {
        position.set(other.position)
        rotation.set(other.rotation)
        scale.set(other.scale)
    }

    fun mixInPlaceFrom(from: KnifePose, weight: Float, scratchQuat: Quaternionf) {
        val inv = 1f - weight
        position.set(
            from.position.x * inv + position.x * weight,
            from.position.y * inv + position.y * weight,
            from.position.z * inv + position.z * weight,
        )
        scratchQuat.set(rotation)
        rotation.set(from.rotation).slerp(scratchQuat, weight).normalize()
        scale.set(
            from.scale.x * inv + scale.x * weight,
            from.scale.y * inv + scale.y * weight,
            from.scale.z * inv + scale.z * weight,
        )
    }

    companion object {
        fun identity(): KnifePose = KnifePose(Vector3f(), Quaternionf(), Vector3f(1f))

        fun fromMatrix(matrix: Matrix4f): KnifePose {
            val scale = matrix.getScale(Vector3f())
            if (minOf(abs(scale.x), abs(scale.y), abs(scale.z)) < 1e-9f) {
                throw IOException("Singular hand matrix")
            }
            if (matrix.determinant3x3() < 0f) {
                scale.x = -scale.x
            }
            val rotation = Matrix4f(matrix)
                .scale(1f / scale.x, 1f / scale.y, 1f / scale.z)
                .getUnnormalizedRotation(Quaternionf())
                .normalize()
            return KnifePose(matrix.getTranslation(Vector3f()), rotation, scale)
        }
    }
}

data class KnifeBone(
    val name: String,
    val parent: Int,
    val bind: KnifePose,
    val inverseBind: Matrix4f,
)

class KnifeMesh(
    val material: String,
    val positions: FloatArray,
    val normals: FloatArray,
    val uv: FloatArray,
    val joints: IntArray,
    val weights: FloatArray,
    val boneCounts: ByteArray,
    val indices: IntArray,
) {
    val vertexCount: Int = positions.size / 3
    val isScreen: Boolean = "screen" in material
    val uvBits: IntArray = IntArray(uv.size) { index -> uv[index].toRawBits() }
}

class KnifeModel(
    val bones: Array<KnifeBone>,
    val topologicalOrder: IntArray,
    val meshes: List<KnifeMesh>,
) {
    fun samplePosesInto(
        track: KnifeAnimationTrack?,
        time: Double,
        loop: Boolean,
        outPoses: Array<KnifePose>,
        scratchQuat: Quaternionf,
    ) {
        val validTrack = track != null && track.boneCount == bones.size
        for (index in bones.indices) {
            if (validTrack) {
                track.sampleInto(time, index, loop, outPoses[index], scratchQuat)
            } else {
                outPoses[index].setFrom(bones[index].bind)
            }
        }
    }

    fun computeSkinMatricesInto(
        poses: Array<KnifePose>,
        globalScratch: Array<Matrix4f>,
        outSkin: Array<Matrix4f>,
        localScratch: Matrix4f,
    ) {
        for (index in topologicalOrder) {
            val bone = bones[index]
            poses[index].toMatrix(localScratch)
            val world = globalScratch[index]
            if (bone.parent < 0) {
                world.set(localScratch)
            } else {
                world.set(globalScratch[bone.parent]).mul(localScratch)
            }
            outSkin[index].set(world).mul(bone.inverseBind)
        }
    }
}

class KnifeAnimationTrack(
    val rate: Float,
    val frameCount: Int,
    val boneCount: Int,
    private val poses: FloatArray,
) {
    val duration: Double
        get() = (frameCount - 1) / rate.toDouble()

    fun sampleInto(time: Double, bone: Int, loop: Boolean, out: KnifePose, scratchQuat: Quaternionf) {
        val clipDuration = duration
        val sampleTime = if (loop && clipDuration > 0.0) {
            maxOf(0.0, time) % clipDuration
        } else {
            time
        }
        val frame = (sampleTime * rate).coerceIn(0.0, (frameCount - 1).toDouble()).toFloat()
        val from = frame.toInt()
        val to = minOf(frameCount - 1, from + 1)
        val fraction = frame - from

        val a = (from * boneCount + bone) * FLOATS_PER_POSE
        val b = (to * boneCount + bone) * FLOATS_PER_POSE

        if (a == b || fraction <= 0f) {
            out.position.set(poses[a], poses[a + 1], poses[a + 2])
            out.rotation.set(poses[a + 3], poses[a + 4], poses[a + 5], poses[a + 6])
            out.scale.set(poses[a + 7], poses[a + 8], poses[a + 9])
            return
        }

        val inv = 1f - fraction
        out.position.set(
            poses[a] * inv + poses[b] * fraction,
            poses[a + 1] * inv + poses[b + 1] * fraction,
            poses[a + 2] * inv + poses[b + 2] * fraction,
        )
        scratchQuat.set(poses[b + 3], poses[b + 4], poses[b + 5], poses[b + 6])
        out.rotation.set(poses[a + 3], poses[a + 4], poses[a + 5], poses[a + 6])
            .slerp(scratchQuat, fraction)
            .normalize()
        out.scale.set(
            poses[a + 7] * inv + poses[b + 7] * fraction,
            poses[a + 8] * inv + poses[b + 8] * fraction,
            poses[a + 9] * inv + poses[b + 9] * fraction,
        )
    }

    companion object {
        const val FLOATS_PER_POSE = 10
    }
}

data class KnifeProp(
    val model: KnifeModel,
    val animations: Map<String, KnifeAnimationTrack>,
    val clipWindows: Map<String, TimeWindow>,
)
