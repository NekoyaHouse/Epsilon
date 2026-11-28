package com.github.epsilon.modules.impl.combat.autocrystal

import kotlin.math.abs

/** A Grim action must use a rotation already sent by the normal movement phase of a previous tick. */
internal class CrystalRotationGate {
    data class Angles(val yaw: Float, val pitch: Float)
    private var sent: Angles? = null
    private var requested: Angles? = null
    private var requestedAt = 0L

    fun request(yaw: Float, pitch: Float, now: Long): Boolean {
        requested = Angles(yaw, pitch)
        requestedAt = now
        val actual = sent ?: return false
        val difference = ((yaw - actual.yaw + 180f) % 360f + 360f) % 360f - 180f
        return abs(difference) <= 2f && abs(pitch - actual.pitch) <= 2f
    }

    fun sent(yaw: Float, pitch: Float) { sent = Angles(yaw, pitch) }
    fun pending(now: Long): Angles? = requested?.takeIf { now - requestedAt < 400L }
    fun clear() { sent = null; requested = null }
}
