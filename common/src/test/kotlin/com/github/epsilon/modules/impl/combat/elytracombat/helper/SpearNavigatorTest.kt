package com.github.epsilon.modules.impl.combat.elytracombat.helper

import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpearNavigatorTest {
    private val start = Vec3(0.5, 0.2, 0.5)
    private val end = Vec3(32.5, 0.2, 0.5)
    private val body = AABB(-0.3, 0.0, -0.3, 0.3, 0.6, 0.3)

    private fun terrain(vararg blocks: AABB) = FlightSpace { from, to ->
        min(from.y, to.y) >= 0 && !body.move(from).collidedAlongVector(to.subtract(from), blocks.asList())
    }

    private fun fly(space: FlightSpace, goal: Vec3 = end): List<Vec3> {
        val planner = SpearNavigator()
        val path = mutableListOf(start)
        repeat(48) {
            val from = path.last()
            val waypoint = assertNotNull(planner.waypoint(space, from, goal))
            assertTrue(space.clear(from, waypoint), "Obstructed route from $from to $waypoint")
            val delta = waypoint.subtract(from)
            val next = from.add(delta.normalize().scale(min(2.2, delta.length())))
            path.add(next)
            if (next.distanceToSqr(goal) < 0.01) return path
        }
        error("Did not reach the goal in 48 ticks: $path")
    }

    @Test
    fun clearsTallWallAndReturnsToInterceptLine() {
        val wall = AABB(14.0, 0.0, -21.0, 16.0, 16.0, 21.0)
        val path = fly(terrain(wall))
        assertTrue(path.maxOf { it.y } > wall.maxY)
        assertTrue(path.size <= 27)
    }

    @Test
    fun plansBeyondAWallAtTheLookAheadLimit() {
        val wall = AABB(31.0, 0.0, -20.0, 35.0, 9.0, 20.0)
        val path = fly(terrain(wall), Vec3(52.5, 0.2, 0.5))
        assertTrue(path.maxOf { it.y } > wall.maxY)
    }

    @Test
    fun usesOppositeGapsUnderCanopy() {
        val ceiling = AABB(-4.0, 1.0, -8.0, 40.0, 2.0, 8.0)
        val a = AABB(4.0, 0.0, -8.0, 16.0, 12.0, 1.0)
        val b = AABB(20.0, 0.0, 0.0, 30.0, 12.0, 8.0)
        val path = fly(terrain(ceiling, a, b))
        assertTrue(path.any { it.z > 1.3 } && path.any { it.z < -0.3 })
        assertTrue(path.all { it.y < 0.4 })
    }

    @Test
    fun discardsOldRouteAsSoonAsLineOpens() {
        val planner = SpearNavigator()
        val wall = terrain(AABB(7.0, 0.0, -1.0, 10.0, 5.0, 2.0))
        assertTrue(planner.waypoint(wall, start, end) != end)
        assertEquals(end, planner.waypoint(terrain(), start, end))
    }

    @Test
    fun climbsOverMultipleRowsOfTreesWhenTheCanopyIsOpen() {
        val space = terrain(
            AABB(4.0, 4.0, -10.0, 29.0, 6.0, 10.0),
            AABB(9.0, 0.0, 0.0, 10.0, 7.0, 1.0),
            AABB(20.0, 0.0, 0.0, 21.0, 7.0, 1.0)
        )
        val path = fly(space)
        assertTrue(path.maxOf { it.y } > 7.0)
        assertTrue(path.zipWithNext().all { (a, b) -> b.x >= a.x })
    }

    @Test
    fun sealedTargetTerminatesWithinBudget() {
        val space = terrain(AABB(29.0, 0.0, -4.0, 35.0, 4.0, 4.0))
        val planner = SpearNavigator()
        repeat(19) { assertEquals(start, planner.waypoint(space, start, end)) }
        assertNull(planner.waypoint(space, start, end))
    }
}
