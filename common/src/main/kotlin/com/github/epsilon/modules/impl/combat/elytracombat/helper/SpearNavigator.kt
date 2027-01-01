package com.github.epsilon.modules.impl.combat.elytracombat.helper

import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.phys.Vec3
import java.util.PriorityQueue
import kotlin.collections.ArrayDeque
import kotlin.collections.HashMap
import kotlin.collections.firstOrNull
import kotlin.collections.getOrNull
import kotlin.collections.getValue
import kotlin.collections.indexOfLast
import kotlin.collections.isNotEmpty
import kotlin.collections.listOf
import kotlin.collections.set
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.min

/** 所有坐标均为脚底。clear 检查整个滑翔碰撞箱，而非视线。 */
internal fun interface FlightSpace {
    fun clear(from: Vec3, to: Vec3): Boolean
    fun sweep(from: Vec3, to: Vec3) = clear(from, to)
    fun nearWall(pos: Vec3) = false
}

internal class SpearNavigator {
    private val route = ArrayDeque<Vec3>()
    private var search: Search? = null
    val following get() = route.getOrNull(1)

    fun reset() {
        route.clear()
        search = null
    }

    // 直线一旦畅通就切回拦截。拐点只会向前消费，避免在树干或墙角两边反复选路。
    // 搜索中返回起点，调用方可延迟起飞或选择安全航向。预算耗尽返回 null。
    fun waypoint(space: FlightSpace, from: Vec3, goal: Vec3): Vec3? {
        val delta = goal.subtract(from)
        val length = delta.length()
        var horizon = 32.0
        var probe = if (length > horizon) from.add(delta.normalize().scale(horizon)) else goal
        if (space.clear(from, probe)) {
            reset()
            return goal
        }
        // 探测终点恰好落在墙里时，要找墙后的空位，不能把实心方块当成寻路终点。
        while (horizon < length && horizon < 64.0 && !space.clear(probe, probe)) {
            horizon = min(length, horizon + 4.0)
            probe = from.add(delta.scale(horizon / length))
        }
        while (route.isNotEmpty() && from.distanceToSqr(route.first()) < 0.04) route.removeFirst()
        if (route.isEmpty()) {
            val plan = search ?: Search(from, probe).also { search = it }
            if (!plan.advance(space, route)) return from
            search = null
            if (route.isEmpty()) return null
        }
        val index = route.indexOfLast { space.clear(from, it) }
        if (index < 0) {
            reset()
            return from
        }
        repeat(index) { route.removeFirst() }
        return route.first()
    }

    /** 分帧加权 A*。短边穿窄缝，长边跨越空地；出队时检查能否直达，省去剩余格点。 */
    private class Search(private val start: Vec3, private val goal: Vec3) {
        private class Node(val cell: BlockPos, val point: Vec3, val cost: Double, val score: Double, val parent: Node?)

        private val open = PriorityQueue(compareBy<Node> { it.score }.thenByDescending { it.cost })
        private val costs = HashMap<BlockPos, Double>()
        private var remaining = NODE_BUDGET

        private fun seed(space: FlightSpace) {
            val origin = BlockPos.containing(start.add(0.0, 0.3, 0.0))
            offer(space, start, origin, null)
            if (open.isEmpty()) {
                for (dir in Direction.entries) offer(space, start, origin.relative(dir), null)
            }
        }

        private fun offer(space: FlightSpace, from: Vec3, cell: BlockPos, parent: Node?) {
            val point = Vec3.atCenterOf(cell).add(0.0, -0.3, 0.0)
            val cost = (parent?.cost ?: 0.0) + from.distanceTo(point)
            if (cost >= (costs[cell] ?: Double.MAX_VALUE) || !space.clear(from, point)) return
            costs[cell] = cost
            val d = goal.subtract(point)
            val estimate = abs(d.x) + abs(d.y) + abs(d.z)
            open.add(Node(cell, point, cost, cost + 1.45 * estimate, parent))
        }

        // 多段遮挡（如交错树干）会要求在数格内连续急转。优先探测能否直越整片树冠。
        private fun overfly(space: FlightSpace, route: ArrayDeque<Vec3>): Boolean {
            val delta = goal.subtract(start)
            val length = delta.horizontalDistance()
            if (length < 10.0 || abs(delta.y) > length * 0.5) return false
            val count = ceil(length).toInt()
            val step = delta.scale(1.0 / count)
            var groups = 0
            var blocked = false
            var point = start
            for (i in 1..count) {
                val next = point.add(step)
                val obstacle = !space.clear(point, next)
                if (obstacle && !blocked && ++groups == 2) break
                blocked = obstacle
                point = next
            }
            if (groups < 2) return false
            for (height in 2..min(12, count / 2)) {
                val a = start.add(step.scale(2.0)).add(0.0, height.toDouble(), 0.0)
                val b = goal.subtract(step.scale(2.0)).add(0.0, height.toDouble(), 0.0)
                if (space.clear(start, a) && space.clear(b, goal) && space.clear(a, b)) {
                    route.add(a)
                    route.add(b)
                    return true
                }
            }
            return false
        }

        // 高墙前的等价格点很多。首批搜索未找到近路时，从两端找到遮挡区间，
        // 直接试探越过墙顶或绕过墙侧的两处拐点，不沿墙逐格爬行。
        private fun bypassWall(space: FlightSpace, route: ArrayDeque<Vec3>): Boolean {
            val delta = goal.subtract(start)
            val count = ceil(delta.length()).toInt().coerceAtLeast(1)
            val step = delta.scale(1.0 / count)
            fun point(i: Int) = start.add(step.scale(i.toDouble()))
            fun blocked(i: Int) = !space.clear(point(i), point(i + 1))
            val first = (0 until count).firstOrNull(::blocked) ?: return false
            val last = (count - 1 downTo (first + 1)).firstOrNull(::blocked) ?: first
            val before = point((first - 1).coerceAtLeast(0))
            val after = point((last + 2).coerceAtMost(count))
            val side = Vec3(delta.z, 0.0, -delta.x).normalize()
            val up = Vec3.Y_AXIS
            val offsets = if (side.lengthSqr() < 0.01) {
                listOf(Vec3.X_AXIS, Vec3.X_AXIS.reverse(), Vec3.Z_AXIS, Vec3.Z_AXIS.reverse())
            } else listOf(up, side, side.reverse(), up.reverse())
            for (radius in 1..32) {
                for (dir in offsets) {
                    val offset = dir.scale(radius.toDouble())
                    val a = before.add(offset)
                    val b = after.add(offset)
                    if (space.clear(a, b) && space.clear(start, a) && space.clear(b, goal)) {
                        route.add(a)
                        route.add(b)
                        return true
                    }
                }
            }
            return false
        }

        // 首刻优先尝试越过树冠，再跑一批 A*，最后探测墙的两端。后续刻只续跑 A*。
        // false 表示下一刻继续，true 时空路径表示无解。
        fun advance(space: FlightSpace, route: ArrayDeque<Vec3>): Boolean {
            val first = remaining == NODE_BUDGET
            if (first) {
                if (overfly(space, route)) return true
                seed(space)
            }
            repeat(min(NODES_PER_TICK, remaining)) {
                remaining--
                val current = open.poll() ?: return true
                if (current.cost > costs.getValue(current.cell)) return@repeat
                if (space.clear(current.point, goal)) {
                    var node: Node? = current
                    while (node != null) {
                        route.addFirst(node.point)
                        node = node.parent
                    }
                    return true
                }
                for (dir in Direction.entries) {
                    offer(space, current.point, current.cell.relative(dir), current)
                    offer(space, current.point, current.cell.relative(dir, 4), current)
                }
            }
            return remaining == 0 || first && bypassWall(space, route)
        }

        private companion object {
            const val NODE_BUDGET = 2400
            const val NODES_PER_TICK = 120
        }
    }
}
