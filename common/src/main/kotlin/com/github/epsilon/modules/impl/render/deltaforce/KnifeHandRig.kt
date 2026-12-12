package com.github.epsilon.modules.impl.render.deltaforce

import com.github.epsilon.kernel.render.animation.Easing
import org.joml.Matrix4f
import org.joml.Vector3f
import kotlin.math.abs

internal object KnifeHandRig {

    data class Frame(
        val weapon: Matrix4f,
        val rightWrist: Matrix4f,
        val leftWrist: Matrix4f,
        val rightForearm: Matrix4f,
        val leftForearm: Matrix4f,
    )

    private data class ArmMatrices(
        val wrist: Matrix4f,
        val forearm: Matrix4f,
    )

    fun sample(
        data: KnifeData,
        hands: Array<KnifePose>,
        clip: String,
        time: Double,
        scale: Float,
    ): Frame {
        val rightWrist = hands[1].toMatrix()
        val leftWrist = hands[2].toMatrix()
        val rightPalm = transformPalm(data.grip, rightWrist, right = true)
        val leftPalm = transformPalm(data.grip, leftWrist, right = false)

        val weapon = Matrix4f()
            .translation(rightPalm)
            .scale(scale)
            .translate(-rightPalm.x, -rightPalm.y, -rightPalm.z)
            .mul(hands[0].toMatrix())

        leftPalm.sub(rightPalm).mul(scale).add(rightPalm)
        rightPalm.add(
            weapon.transformDirection(
                computeAdjustment(data.gripAdjustments, weapon, rightPalm, clip, time, right = true),
                Vector3f(),
            ),
        )
        leftPalm.add(
            weapon.transformDirection(
                computeAdjustment(data.gripAdjustments, weapon, leftPalm, clip, time, right = false),
                Vector3f(),
            ),
        )

        val rightArm = solveArm(rightWrist, hands[3].toMatrix(), rightPalm, data.grip.palmLength(right = true))
        val leftArm = solveArm(leftWrist, hands[4].toMatrix(), leftPalm, data.grip.palmLength(right = false))
        return Frame(weapon, rightArm.wrist, leftArm.wrist, rightArm.forearm, leftArm.forearm)
    }

    private fun transformPalm(grip: GripConfig, wrist: Matrix4f, right: Boolean): Vector3f =
        wrist.transformPosition(Vector3f(grip.palmOffset(right)))

    private fun solveArm(
        wrist: Matrix4f,
        forearm: Matrix4f,
        palmCenter: Vector3f,
        palmLength: Float,
    ): ArmMatrices {
        val elbow = forearm.getTranslation(Vector3f())
        val direction = wrist.getTranslation(Vector3f()).sub(elbow)
        val length = direction.length()
        if (length < 1e-5f) {
            return ArmMatrices(wrist, forearm)
        }
        direction.div(length)
        val correctedWrist = Vector3f(palmCenter).fma(-palmLength, direction)
        val correctedElbow = Vector3f(correctedWrist).fma(-length, direction)
        return ArmMatrices(
            wrist = Matrix4f(wrist).setTranslation(correctedWrist),
            forearm = Matrix4f(forearm).setTranslation(correctedElbow),
        )
    }

    private fun computeAdjustment(
        adjustments: GripAdjustments,
        weapon: Matrix4f,
        palm: Vector3f,
        clip: String,
        time: Double,
        right: Boolean,
    ): Vector3f {
        val result = Vector3f()
        val near = adjustments.nearGrip(right)
        if (near != null) {
            val local = Matrix4f(weapon).invert().transformPosition(Vector3f(palm))
            val distance = local.distance(near.reference)
            val span = near.releaseDistance - near.fullDistance
            val weight = if (abs(span) > 1e-9f) {
                1f - Easing.SMOOTH_STEP.function.apply(
                    ((distance - near.fullDistance) / span).toDouble().coerceIn(0.0, 1.0).toFloat()
                )
            } else if (distance <= near.fullDistance) {
                1f
            } else {
                0f
            }
            result.set(near.offset).mul(weight)
        }

        for (segment in adjustments.clipSegments(clip, right)) {
            if (time < segment.start || time > segment.end) continue
            val weight = if (segment.fade > 0.0) {
                Easing.SMOOTH_STEP.function.apply(
                    (minOf(
                        time - segment.start,
                        segment.end - time
                    ) / segment.fade).coerceIn(0.0, 1.0).toFloat()
                )
            } else {
                1f
            }
            result.fma(weight, segment.sampleOffset(time))
            break
        }
        return result
    }

}
