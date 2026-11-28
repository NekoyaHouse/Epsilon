package com.github.epsilon.modules.impl.combat.autocrystal

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CrystalDamagePolicyTest {
    private val place = CrystalDamagePolicy(6.0, 8.0, 1.0)

    @Test fun ordinaryPlacementRespectsMinimumSelfLimitAndRatio() {
        assertTrue(place.accepts(7.0, 5.0, 20.0, 20.0, false, false))
        assertFalse(place.accepts(5.9, 1.0, 20.0, 20.0, false, false))
        assertFalse(place.accepts(10.0, 8.1, 20.0, 20.0, false, false))
        assertFalse(place.accepts(6.0, 7.0, 20.0, 20.0, false, false))
    }

    @Test fun killingBlowCanOverrideDamageLimitsButCannotSuicideWithoutTotem() {
        assertTrue(place.accepts(20.0, 12.0, 20.0, 30.0, false, false))
        assertFalse(place.accepts(20.0, 12.0, 20.0, 12.0, false, false))
        assertTrue(place.accepts(20.0, 12.0, 20.0, 12.0, false, true))
    }

    @Test fun poppingEnemyTotemDoesNotBypassSelfDamageOrSuicideChecks() {
        assertFalse(place.accepts(20.0, 12.0, 20.0, 30.0, true, false))
        assertFalse(place.accepts(20.0, 12.0, 20.0, 12.0, true, true))
    }

    @Test fun minimumIsCappedAtRemainingHealthIncludingForTotemPop() {
        assertTrue(place.accepts(4.0, 1.0, 4.0, 20.0, true, false))
        assertFalse(place.accepts(3.9, 1.0, 4.0, 20.0, true, false))
    }

    @Test fun breakAndFacePlaceCanUseTheirOwnMinimumWithoutPlacementRatio() {
        assertTrue(CrystalDamagePolicy(3.0, 8.0).accepts(3.0, 5.0, 20.0, 20.0, false, false))
        assertTrue(CrystalDamagePolicy(0.6, 8.0, 1.0).accepts(0.6, 0.0, 20.0, 20.0, false, false))
    }

    @Test fun disablingAntiSuicideStillHonorsNonlethalSelfLimit() {
        assertTrue(place.copy(antiSuicide = false).accepts(20.0, 30.0, 20.0, 10.0, false, false))
        assertFalse(place.copy(antiSuicide = false).accepts(10.0, 9.0, 20.0, 10.0, false, false))
    }

    @Test fun invalidOrZeroDamageNeverProducesAnAction() {
        for (value in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 0.0, -1.0)) {
            assertFalse(place.accepts(value, 1.0, 20.0, 20.0, false, false))
        }
        for (value in listOf(Double.NaN, Double.POSITIVE_INFINITY, -1.0)) {
            assertFalse(place.accepts(20.0, value, 20.0, 20.0, false, false))
        }
    }
}
