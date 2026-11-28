package com.github.epsilon.modules.impl.combat.autocrystal

/** Mio's place/break damage rules, independent of world access so both action paths use the same checks. */
internal data class CrystalDamagePolicy(
    val minimum: Double,
    val maximumSelf: Double,
    val minimumRatio: Double = 0.0,
    val antiSuicide: Boolean = true,
) {
    fun accepts(
        damage: Double,
        selfDamage: Double,
        targetHealth: Double,
        selfHealth: Double,
        targetTotem: Boolean,
        selfTotem: Boolean,
    ): Boolean {
        if (!damage.isFinite() || !selfDamage.isFinite() || damage <= 0.0 || selfDamage < 0.0) return false
        val kill = damage >= targetHealth && !targetTotem
        if (antiSuicide && selfDamage >= selfHealth && !(kill && selfTotem)) return false
        if (kill) return true
        return damage >= minOf(minimum, targetHealth) && selfDamage <= maximumSelf &&
            (selfDamage == 0.0 || damage / selfDamage >= minimumRatio)
    }
}
