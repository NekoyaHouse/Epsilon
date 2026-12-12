package com.github.epsilon.modules.impl.render.deltaforce

import org.joml.Matrix4f
import org.joml.Quaternionf
import org.joml.Vector3f
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.abs

internal object KnifeBinaryReader {

    private const val MODEL_MAGIC = 0x52424d31 // RBM1
    private const val ANIMATION_MAGIC = 0x52424131 // RBA1
    private const val HAND_MAGIC = 0x52424832 // RBH2

    private const val MAX_BINARY_BYTES = 64L shl 20
    private const val MAX_BONES = 256
    private const val MAX_MESH_GROUPS = 64
    private const val MAX_VERTICES = 500_000
    private const val MAX_INDICES = 3_000_000
    private const val MAX_CLIPS = 64
    private const val MAX_FRAMES = 36_000
    private const val MAX_ANIMATION_FLOATS = 16_000_000L
    private const val HAND_BONE_COUNT = 5

    private val VALID_NAME_REGEX = Regex("[A-Za-z0-9_. -]+")

    fun readModel(file: Path): KnifeModel {
        openStream(file).use { input ->
            expectMagic(input, MODEL_MAGIC)
            val boneCount = readBoundedCount(input, 1, MAX_BONES)
            val bones = Array(boneCount) { index ->
                val name = readName(input)
                val parent = input.readInt()
                if (parent < -1 || parent >= boneCount || parent == index) {
                    throw IOException("Invalid bone parent")
                }
                KnifeBone(name, parent, readPose(input), readAffineMatrix(input))
            }

            val order = computeTopologicalOrder(bones)
            val groupCount = readBoundedCount(input, 1, MAX_MESH_GROUPS)
            val meshes = ArrayList<KnifeMesh>(groupCount)
            repeat(groupCount) {
                meshes.add(readMesh(input, boneCount))
            }
            expectEnd(input)
            return KnifeModel(bones, order, meshes.toList())
        }
    }

    fun readBoneTracks(file: Path, expectedBoneCount: Int): Map<String, KnifeAnimationTrack> {
        openStream(file).use { input ->
            expectMagic(input, ANIMATION_MAGIC)
            if (input.readInt() != expectedBoneCount) {
                throw IOException("Animation skeleton mismatch")
            }
            val clipCount = readBoundedCount(input, 1, MAX_CLIPS)
            val clips = LinkedHashMap<String, KnifeAnimationTrack>(clipCount)
            repeat(clipCount) {
                val name = readName(input)
                val rate = readRate(input)
                val frames = readBoundedCount(input, 1, MAX_FRAMES)
                val floatCount = frames.toLong() * expectedBoneCount * KnifeAnimationTrack.FLOATS_PER_POSE
                if (floatCount * 4L > input.available() || floatCount > MAX_ANIMATION_FLOATS) {
                    throw IOException("Truncated animation")
                }
                val poses = FloatArray(floatCount.toInt()) { readFiniteFloat(input) }
                if (clips.put(name, KnifeAnimationTrack(rate, frames, expectedBoneCount, poses)) != null) {
                    throw IOException("Duplicate animation: $name")
                }
            }
            expectEnd(input)
            return clips.toMap()
        }
    }

    fun readHandTracks(file: Path): Map<String, KnifeAnimationTrack> {
        openStream(file).use { input ->
            expectMagic(input, HAND_MAGIC)
            val clipCount = readBoundedCount(input, 1, MAX_CLIPS)
            val clips = LinkedHashMap<String, KnifeAnimationTrack>(clipCount)
            repeat(clipCount) {
                val name = readName(input)
                val rate = readRate(input)
                val frames = readBoundedCount(input, 1, MAX_FRAMES)
                if (frames.toLong() * 320L > input.available()) {
                    throw IOException("Truncated hand animation")
                }
                val poses = FloatArray(frames * HAND_BONE_COUNT * KnifeAnimationTrack.FLOATS_PER_POSE)
                for (entry in 0 until frames * HAND_BONE_COUNT) {
                    writePose(
                        poses,
                        entry * KnifeAnimationTrack.FLOATS_PER_POSE,
                        KnifePose.fromMatrix(readAffineMatrix(input))
                    )
                }
                if (clips.put(name, KnifeAnimationTrack(rate, frames, HAND_BONE_COUNT, poses)) != null) {
                    throw IOException("Duplicate hand animation: $name")
                }
            }
            expectEnd(input)
            return clips.toMap()
        }
    }

    private fun readMesh(input: DataInputStream, boneCount: Int): KnifeMesh {
        val material = readName(input)
        val vertices = readBoundedCount(input, 1, MAX_VERTICES)
        val indexCount = readBoundedCount(input, 3, MAX_INDICES)
        if (indexCount % 3 != 0) {
            throw IOException("Invalid triangle count")
        }
        val expectedBytes = vertices.toLong() * 56L + indexCount.toLong() * 4L
        if (expectedBytes > input.available()) {
            throw IOException("Truncated mesh")
        }

        val positions = FloatArray(vertices * 3)
        val normals = FloatArray(vertices * 3)
        val uv = FloatArray(vertices * 2)
        val joints = IntArray(vertices * 4)
        val weights = FloatArray(vertices * 4)
        val boneCounts = ByteArray(vertices)

        val rawJoints = IntArray(4)
        val rawWeights = FloatArray(4)

        for (v in 0 until vertices) {
            val pBase = v * 3
            for (k in 0 until 3) positions[pBase + k] = readFiniteFloat(input)
            for (k in 0 until 3) normals[pBase + k] = readFiniteFloat(input)
            val uvBase = v * 2
            for (k in 0 until 2) uv[uvBase + k] = readFiniteFloat(input)

            for (k in 0 until 4) {
                val joint = input.readUnsignedShort()
                if (joint >= boneCount) {
                    throw IOException("Invalid skin joint")
                }
                rawJoints[k] = joint
            }

            var totalWeight = 0f
            for (k in 0 until 4) {
                val weight = readFiniteFloat(input)
                if (weight < 0f || weight > 1.001f) {
                    throw IOException("Invalid skin weight")
                }
                rawWeights[k] = weight
                totalWeight += weight
            }
            if (abs(totalWeight - 1f) > 0.01f) {
                throw IOException("Skin weights are not normalized")
            }

            // 将有效权重压缩到槽位头部并记录实际骨骼数量，便于蒙皮热路径走单骨骼快路径。
            val jBase = v * 4
            var activeCount = 0
            for (k in 0 until 4) {
                val normalized = rawWeights[k] / totalWeight
                if (normalized > 0f) {
                    joints[jBase + activeCount] = rawJoints[k]
                    weights[jBase + activeCount] = normalized
                    activeCount++
                }
            }
            boneCounts[v] = activeCount.toByte()
        }

        val indices = IntArray(indexCount) {
            val vertexIndex = input.readInt()
            if (vertexIndex < 0 || vertexIndex >= vertices) {
                throw IOException("Invalid triangle vertex")
            }
            vertexIndex
        }
        return KnifeMesh(material, positions, normals, uv, joints, weights, boneCounts, indices)
    }

    private fun computeTopologicalOrder(bones: Array<KnifeBone>): IntArray {
        val order = IntArray(bones.size)
        val marks = IntArray(bones.size)
        var cursor = 0

        fun visit(index: Int) {
            when (marks[index]) {
                2 -> return
                1 -> throw IOException("Cyclic bone hierarchy")
            }
            marks[index] = 1
            val parent = bones[index].parent
            if (parent >= 0) {
                visit(parent)
            }
            marks[index] = 2
            order[cursor++] = index
        }

        for (index in bones.indices) {
            visit(index)
        }
        return order
    }

    private fun openStream(path: Path): DataInputStream {
        if (Files.size(path) > MAX_BINARY_BYTES) {
            throw IOException("Binary asset too large")
        }
        return DataInputStream(ByteArrayInputStream(Files.readAllBytes(path)))
    }

    private fun expectMagic(input: DataInputStream, expected: Int) {
        if (input.readInt() != expected) {
            throw IOException("Unsupported knife binary format")
        }
    }

    private fun expectEnd(input: DataInputStream) {
        if (input.available() != 0) {
            throw IOException("Unexpected binary tail")
        }
    }

    private fun readBoundedCount(input: DataInputStream, min: Int, max: Int): Int {
        val value = input.readInt()
        if (value < min || value > max) {
            throw IOException("Binary count outside limits: $value")
        }
        return value
    }

    private fun readName(input: DataInputStream): String {
        val value = input.readUTF()
        if (value.isEmpty() || value.length > 128 || !VALID_NAME_REGEX.matches(value)) {
            throw IOException("Invalid binary name")
        }
        return value
    }

    private fun readFiniteFloat(input: DataInputStream): Float {
        val value = input.readFloat()
        if (!value.isFinite() || abs(value) > 1_000_000f) {
            throw IOException("Invalid binary number")
        }
        return value
    }

    private fun readRate(input: DataInputStream): Float {
        val value = readFiniteFloat(input)
        if (value <= 0f || value > 2000f) {
            throw IOException("Invalid animation rate")
        }
        return value
    }

    private fun readVector(input: DataInputStream): Vector3f =
        Vector3f(readFiniteFloat(input), readFiniteFloat(input), readFiniteFloat(input))

    private fun readPose(input: DataInputStream): KnifePose {
        val position = readVector(input)
        val rotation = Quaternionf(
            readFiniteFloat(input),
            readFiniteFloat(input),
            readFiniteFloat(input),
            readFiniteFloat(input),
        )
        if (rotation.lengthSquared() < 1e-12f) {
            throw IOException("Zero bone rotation")
        }
        return KnifePose(position, rotation.normalize(), readVector(input))
    }

    private fun readAffineMatrix(input: DataInputStream): Matrix4f {
        val values = FloatArray(16) { readFiniteFloat(input) }
        val result = Matrix4f().set(values)
        if (abs(values[3]) > 1e-4f ||
            abs(values[7]) > 1e-4f ||
            abs(values[11]) > 1e-4f ||
            abs(values[15] - 1f) > 1e-4f
        ) {
            throw IOException("Non-affine matrix")
        }
        return result
    }

    private fun writePose(target: FloatArray, offset: Int, pose: KnifePose) {
        target[offset] = pose.position.x
        target[offset + 1] = pose.position.y
        target[offset + 2] = pose.position.z
        target[offset + 3] = pose.rotation.x
        target[offset + 4] = pose.rotation.y
        target[offset + 5] = pose.rotation.z
        target[offset + 6] = pose.rotation.w
        target[offset + 7] = pose.scale.x
        target[offset + 8] = pose.scale.y
        target[offset + 9] = pose.scale.z
    }
}
