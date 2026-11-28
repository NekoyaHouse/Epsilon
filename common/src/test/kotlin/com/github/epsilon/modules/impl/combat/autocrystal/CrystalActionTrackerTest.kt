package com.github.epsilon.modules.impl.combat.autocrystal

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CrystalActionTrackerTest {
    @Test fun spawnAcknowledgesOnlyItsOwnBaseOnce() {
        val tracker = CrystalActionTracker()
        tracker.placed(10L, 1000L)
        tracker.placed(20L, 1000L)
        assertFalse(tracker.spawned(30L))
        assertTrue(tracker.spawned(10L))
        assertFalse(tracker.spawned(10L))
        assertTrue(tracker.awaitingSpawn())
        assertTrue(tracker.awaiting(20L))
        tracker.spawned(20L)
        assertFalse(tracker.awaitingSpawn())
    }

    @Test fun rejectedPlacementsExpireWithoutDroppingNewerRequests() {
        val tracker = CrystalActionTracker()
        tracker.placed(10L, 1000L)
        tracker.placed(20L, 1100L)
        tracker.expire(1249L, 250L)
        assertTrue(tracker.awaiting(10L))
        tracker.expire(1250L, 250L)
        assertFalse(tracker.awaiting(10L))
        assertTrue(tracker.awaiting(20L))
    }

    @Test fun attacksWaitForConfirmationOrBoundedRetryAndRemovalReleasesId() {
        val tracker = CrystalActionTracker()
        assertTrue(tracker.canAttack(1, 1000L, 250L))
        tracker.attacked(1, 1000L)
        assertTrue(tracker.wasAttacked(1))
        assertFalse(tracker.canAttack(1, 1249L, 250L))
        assertTrue(tracker.canAttack(1, 1250L, 250L))
        assertTrue(tracker.canAttack(2, 1001L, 250L))
        tracker.removed(1)
        assertFalse(tracker.wasAttacked(1))
        assertTrue(tracker.canAttack(1, 1001L, 250L))
    }

    @Test fun timeoutStopsIgnoringAStillPresentCrystal() {
        val tracker = CrystalActionTracker()
        tracker.attacked(1, 1000L)
        tracker.expire(1250L, 250L)
        assertFalse(tracker.wasAttacked(1))
    }

    @Test fun disconnectResetDropsAllConfirmationState() {
        val tracker = CrystalActionTracker()
        tracker.placed(10L, 1000L)
        tracker.attacked(1, 1000L)
        tracker.clear()
        assertFalse(tracker.awaitingSpawn())
        assertFalse(tracker.wasAttacked(1))
    }
}
