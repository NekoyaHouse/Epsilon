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

    fun mix(other: KnifePose, weight: Float): KnifePose = KnifePose(
        position = Vector3f(position).lerp(other.position, weight),
        rotation = Quaternionf(rotation).slerp(other.rotation, weight).normalize(),
        scale = Vector3f(scale).lerp(other.scale, weight),
    )

    companion object {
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
    val indices: IntArray,
) {
    val vertexCount: Int
        get() = positions.size / 3
}

class KnifeModel(
    val bones: Array<KnifeBone>,
    val topologicalOrder: IntArray,
    val meshes: List<KnifeMesh>,
) {
    fun samplePoses(track: KnifeAnimationTrack?, time: Double, loop: Boolean): Array<KnifePose> =
        Array(bones.size) { index ->
            if (track != null && track.boneCount == bones.size) {
                track.sample(time, index, loop)
            } else {
                bones[index].bind
            }
        }

    fun computeSkinMatrices(track: KnifeAnimationTrack?, time: Double, loop: Boolean): Array<Matrix4f> =
        computeSkinMatrices(samplePoses(track, time, loop))

    fun computeSkinMatrices(poses: Array<KnifePose>): Array<Matrix4f> {
        val global = arrayOfNulls<Matrix4f>(bones.size)
        val skin = arrayOfNulls<Matrix4f>(bones.size)
        for (index in topologicalOrder) {
            val bone = bones[index]
            val local = poses[index].toMatrix()
            val world = if (bone.parent < 0) local else Matrix4f(global[bone.parent]!!).mul(local)
            global[index] = world
            skin[index] = Matrix4f(world).mul(bone.inverseBind)
        }
        return Array(bones.size) { skin[it]!! }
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

    fun sample(time: Double, bone: Int, loop: Boolean): KnifePose {
        val clipDuration = duration
        val sampleTime = if (loop && clipDuration > 0.0) {
            maxOf(0.0, time) % clipDuration
        } else {
            time
        }
        val frame = (sampleTime * rate).coerceIn(0.0, (frameCount - 1).toDouble()).toFloat()
        val from = frame.toInt()
        val to = minOf(frameCount - 1, from + 1)
        return poseAt((from * boneCount + bone) * FLOATS_PER_POSE)
            .mix(poseAt((to * boneCount + bone) * FLOATS_PER_POSE), frame - from)
    }

    private fun poseAt(offset: Int): KnifePose = KnifePose(
        position = Vector3f(poses[offset], poses[offset + 1], poses[offset + 2]),
        rotation = Quaternionf(poses[offset + 3], poses[offset + 4], poses[offset + 5], poses[offset + 6]),
        scale = Vector3f(poses[offset + 7], poses[offset + 8], poses[offset + 9]),
    )

    companion object {
        const val FLOATS_PER_POSE = 10
    }
}

data class KnifeProp(
    val model: KnifeModel,
    val animations: Map<String, KnifeAnimationTrack>,
    val clipWindows: Map<String, TimeWindow>,
)
