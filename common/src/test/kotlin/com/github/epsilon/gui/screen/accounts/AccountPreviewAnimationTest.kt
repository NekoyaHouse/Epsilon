package com.github.epsilon.gui.screen.accounts

import net.minecraft.util.Mth
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

class AccountPreviewAnimationTest {

    private fun rightLegXRot(walkAnimationPos: Float): Float =
        Mth.cos((walkAnimationPos * 0.6662f).toDouble()) * 1.4f * 0.34f

    private fun leftLegXRot(walkAnimationPos: Float): Float =
        Mth.cos((walkAnimationPos * 0.6662f + PI.toFloat()).toDouble()) * 1.4f * 0.34f

    @Test
    fun `walking animation stays smooth at high nanoTime values`() {
        val baseNanos = 600_000_000_000_000L // ~7 days of system uptime
        val preview = AccountPreview(baseNanos)
        val frameStepNanos = 4_166_667L // 240 FPS

        var previous = preview.sampleAnimation(baseNanos)
        var stagnantFrames = 0
        var maxLegJump = 0f
        var maxCapeJump = 0f

        for (frame in 1..240) {
            val current = preview.sampleAnimation(baseNanos + frame * frameStepNanos)
            if (current.walkAnimationPos == previous.walkAnimationPos) {
                stagnantFrames++
            }
            val legJump = abs(rightLegXRot(current.walkAnimationPos) - rightLegXRot(previous.walkAnimationPos))
            val capeJump = abs(current.capeFlap - previous.capeFlap)
            if (legJump > maxLegJump) maxLegJump = legJump
            if (capeJump > maxCapeJump) maxCapeJump = capeJump
            previous = current
        }

        // At 240 FPS, theoretical max per-frame leg delta is ~0.011 rad and cape delta is ~0.35 deg.
        assertTrue(
            stagnantFrames == 0,
            "Expected walkAnimationPos to advance every frame at 240 FPS, but $stagnantFrames/240 frames were stagnant"
        )
        assertTrue(
            maxLegJump < 0.02f,
            "Expected smooth per-frame leg rotation delta (< 0.02 rad), but max jump was $maxLegJump rad"
        )
        assertTrue(
            maxCapeJump < 0.5f,
            "Expected smooth per-frame cape flap delta (< 0.5 deg), but max jump was $maxCapeJump deg"
        )
    }

    @Test
    fun `walking animation stays smooth after long screen uptime and across cycle wrap`() {
        val startNanos = 2_000_000_000_000_000L // ~23 days of system uptime
        val preview = AccountPreview(startNanos)
        val afterOneDay = startNanos + 86_400_000_000_000L
        val frameStepNanos = 8_333_333L // 120 FPS

        var previous = preview.sampleAnimation(afterOneDay)
        var maxRightLegJump = 0f
        var maxLeftLegJump = 0f
        var maxCapeJump = 0f

        // Cover ~2 full walk cycles (period ~1.164s => ~280 frames at 120 FPS)
        for (frame in 1..300) {
            val current = preview.sampleAnimation(afterOneDay + frame * frameStepNanos)
            val rightJump = abs(rightLegXRot(current.walkAnimationPos) - rightLegXRot(previous.walkAnimationPos))
            val leftJump = abs(leftLegXRot(current.walkAnimationPos) - leftLegXRot(previous.walkAnimationPos))
            val capeJump = abs(current.capeFlap - previous.capeFlap)
            if (rightJump > maxRightLegJump) maxRightLegJump = rightJump
            if (leftJump > maxLeftLegJump) maxLeftLegJump = leftJump
            if (capeJump > maxCapeJump) maxCapeJump = capeJump
            previous = current
        }

        // At 120 FPS, theoretical max per-frame leg delta is ~0.022 rad and cape delta is ~0.70 deg.
        assertTrue(
            maxRightLegJump < 0.03f,
            "Expected smooth right leg animation across cycle wrap, max jump was $maxRightLegJump rad"
        )
        assertTrue(
            maxLeftLegJump < 0.03f,
            "Expected smooth left leg animation across cycle wrap, max jump was $maxLeftLegJump rad"
        )
        assertTrue(
            maxCapeJump < 0.85f,
            "Expected smooth cape flap animation after long uptime, max jump was $maxCapeJump deg"
        )
    }

    @Test
    fun `walking animation handles nanoTime wraparound across Long MAX_VALUE`() {
        val startNanos = Long.MAX_VALUE - 500_000_000L
        val preview = AccountPreview(startNanos)
        val frameStepNanos = 8_333_333L // 120 FPS

        var previous = preview.sampleAnimation(startNanos)
        var maxLegJump = 0f
        for (frame in 1..120) {
            val current = preview.sampleAnimation(startNanos + frame * frameStepNanos)
            assertTrue(current.walkAnimationPos.isFinite() && current.walkAnimationPos >= 0f)
            assertTrue(current.capeFlap.isFinite())
            val legJump = abs(rightLegXRot(current.walkAnimationPos) - rightLegXRot(previous.walkAnimationPos))
            if (legJump > maxLegJump) maxLegJump = legJump
            previous = current
        }

        assertTrue(
            maxLegJump < 0.03f,
            "Expected smooth animation across Long.MAX_VALUE wraparound, max jump was $maxLegJump rad"
        )
    }
}
