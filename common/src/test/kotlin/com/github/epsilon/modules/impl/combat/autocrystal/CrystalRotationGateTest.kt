package com.github.epsilon.modules.impl.combat.autocrystal

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertEquals

class CrystalRotationGateTest {
    @Test fun requestingRotationCannotUnlockAnActionBeforeMovementIsSent() {
        val gate = CrystalRotationGate()
        assertFalse(gate.request(90f, 30f, 1000L))
        assertEquals(CrystalRotationGate.Angles(90f, 30f), gate.pending(1000L))
        assertFalse(gate.request(90f, 30f, 1001L))
        gate.sent(90f, 30f)
        assertTrue(gate.request(90f, 30f, 1050L))
    }

    @Test fun turningToAnotherTargetRequiresAnotherMovementPhase() {
        val gate = CrystalRotationGate()
        gate.sent(90f, 30f)
        assertFalse(gate.request(180f, 30f, 1000L))
        assertFalse(gate.request(90f, -30f, 1000L))
        gate.sent(180f, 30f)
        assertTrue(gate.request(180f, 30f, 1050L))
    }

    @Test fun yawWrapAndSmallAimDifferencesDoNotStallAnAlignedAction() {
        val gate = CrystalRotationGate()
        gate.sent(179f, 30f)
        assertTrue(gate.request(-179f, 31f, 1000L))
        assertTrue(gate.request(539f, 30f, 1000L))
        assertFalse(gate.request(-177f, 30f, 1000L))
    }

    @Test fun rotationExpiresAndWorldResetDiscardsPreviouslySentAngles() {
        val gate = CrystalRotationGate()
        gate.sent(90f, 30f)
        gate.request(90f, 30f, 1000L)
        assertEquals(CrystalRotationGate.Angles(90f, 30f), gate.pending(1399L))
        assertNull(gate.pending(1400L))
        gate.clear()
        assertNull(gate.pending(1050L))
        assertFalse(gate.request(90f, 30f, 1050L))
    }
}
