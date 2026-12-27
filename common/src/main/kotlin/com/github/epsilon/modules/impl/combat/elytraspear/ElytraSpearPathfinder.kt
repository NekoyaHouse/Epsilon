package com.github.epsilon.modules.impl.combat.elytraspear

import com.github.epsilon.kernel.gameplay.player.PlayerUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.tags.BlockTags
import net.minecraft.util.Mth
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.Pose
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.BooleanOp
import net.minecraft.world.phys.shapes.CollisionContext
import net.minecraft.world.phys.shapes.Shapes
import net.minecraft.world.phys.shapes.VoxelShape
import java.util.*
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import kotlin.math.*

internal class ElytraSpearPathfinder {

    enum class Phase { Climb, Approach }

    data class Config(
        val nodeSpacing: Double,
        val clearance: Double,
        val speedClearance: Double,
        val maxNodes: Int,
        val repathTicks: Int,
        val goalMovement: Double,
        val waypointReach: Double,
        val lookaheadDistance: Double,
        val simulationTicks: Int,
        val turnRate: Double,
        val safetyMargin: Double,
        val pitchRange: Double,
        val pitchStep: Double,
        val goalRadius: Double,
    )

    data class Guidance(
        val aim: Vec3,
        val yaw: Float,
        val pitch: Float,
        val path: List<Vec3>,
        val simulation: List<Vec3>,
        val forceRocket: Boolean,
        val searching: Boolean,
    )

    private var path: List<Vec3> = emptyList()
    private var playerNear = 0
    private var maxPlayerNear = 0
    private var repathCooldown = 0
    private var routeTargetId = -1
    private var routePhase: Phase? = null
    private var plannedGoal: Vec3? = null
    private var searchFuture: CompletableFuture<SearchResult>? = null
    private var searchRequest: SearchRequest? = null

    @Volatile
    private var searchGeneration = 0
    private var routeLevel: Level? = null

    val isActive: Boolean
        get() = isSearching() || path.isNotEmpty()

    fun tickCooldown() {
        if (repathCooldown > 0) repathCooldown--
    }

    fun clear() {
        if (path.isEmpty() && searchFuture == null && searchRequest == null &&
            routeTargetId == -1 && routePhase == null && plannedGoal == null && routeLevel == null
        ) return
        path = emptyList()
        playerNear = 0
        maxPlayerNear = 0
        repathCooldown = 0
        routeTargetId = -1
        routePhase = null
        plannedGoal = null
        searchGeneration++
        searchFuture?.cancel(true)
        searchFuture = null
        searchRequest = null
        routeLevel = null
    }

    context(nn: NonNullContext)
    fun update(
        goal: Vec3,
        targetId: Int,
        phase: Phase,
        config: Config,
        currentYaw: Float,
        currentPitch: Float,
        boostTicks: Int,
    ): Guidance? {
        val level = nn.level
        val player = nn.player
        if (routeLevel !== level) clear()
        routeLevel = level

        val start = flightEyePosition(player)
        updatePlayerNear(start, config.waypointReach)

        val routeChanged = routeTargetId != targetId || routePhase != phase
        var goalMoved = plannedGoal == null ||
                plannedGoal!!.distanceToSqr(goal) > Mth.square(config.goalMovement)
        val approachEndpointMoved = phase == Phase.Approach && plannedGoal != null &&
                plannedGoal!!.distanceToSqr(goal) > Mth.square(min(0.25, config.goalMovement))
        if (approachEndpointMoved && path.isNotEmpty()) {
            val rebased = rebase(level, player, path, config)
            val retargeted = retarget(level, player, rebased, goal, config)
            if (retargeted.isNotEmpty()) {
                path = retargeted
                playerNear = 0
                maxPlayerNear = 0
                plannedGoal = goal
                goalMoved = false
            }
        }

        val hasForward = path.isNotEmpty() && playerNear < path.size - 1
        val exhausted = path.isNotEmpty() && !hasForward
        val corridorBlocked = hasForward && !corridorClear(level, player, start, path[playerNear + 1], config, 1.0)
        val refreshMoving = goalMoved && repathCooldown <= 0
        val refreshFinal = exhausted || (path.isEmpty() && (goalMoved || repathCooldown <= 0))
        val needsSearch = routeChanged || corridorBlocked || refreshFinal || refreshMoving ||
                (path.isEmpty() && plannedGoal == null)

        if (needsSearch && !searchMatches(targetId, phase, goal, config.goalMovement)) {
            if (routeChanged || corridorBlocked || exhausted) {
                path = emptyList()
                playerNear = 0
                maxPlayerNear = 0
            }
            beginSearch(level, player, start, goal, targetId, phase, config)
            repathCooldown = config.repathTicks
        }

        val future = searchFuture
        if (future != null && future.isDone) {
            val result = future.getNow(null)
            searchFuture = null
            searchRequest = null
            if (result != null &&
                result.generation == searchGeneration &&
                result.goal.distanceToSqr(goal) <= Mth.square(config.goalMovement)
            ) {
                routeTargetId = result.targetId
                routePhase = result.phase
                plannedGoal = goal

                if (result.path.isNotEmpty()) {
                    var rebased = rebase(level, player, result.path, config)
                    if (result.phase == Phase.Approach) {
                        rebased = retarget(level, player, rebased, goal, config)
                    }
                    if (rebased.isNotEmpty()) {
                        path = rebased
                        playerNear = 0
                        maxPlayerNear = 0
                    } else if (path.isEmpty()) {
                        return emergency(level, player, goal, phase, config, currentYaw, currentPitch, boostTicks)
                    }
                } else if (path.isNotEmpty() && playerNear >= path.size - 1) {
                    path = emptyList()
                    playerNear = 0
                    maxPlayerNear = 0
                }
            }
        }

        updatePlayerNear(start, config.waypointReach)
        return follow(level, player, goal, phase, config, currentYaw, currentPitch, boostTicks)
            ?: emergency(level, player, goal, phase, config, currentYaw, currentPitch, boostTicks)
    }

    private fun follow(
        level: Level,
        player: Player,
        finalGoal: Vec3,
        phase: Phase,
        config: Config,
        currentYaw: Float,
        currentPitch: Float,
        boostTicks: Int,
    ): Guidance? {
        val start = flightEyePosition(player)
        val directGoal = endpointForRadius(start, finalGoal, config.goalRadius)
        if (corridorClear(level, player, start, directGoal, config, 1.0) &&
            pointRayClear(level, player, directGoal, finalGoal)
        ) {
            val finalDist = start.distanceTo(finalGoal)
            if (phase == Phase.Approach && finalDist <= max(3.5, config.waypointReach + config.goalRadius)) {
                if (finalDist <= config.goalRadius + 0.05) return null
                val (idealYaw, idealPitch) = angleTo(start, finalGoal)
                val yaw = approachAngle(currentYaw, idealYaw, config.turnRate.toFloat())
                val pitch = approachAngle(currentPitch, idealPitch, config.turnRate.toFloat())
                return Guidance(finalGoal, yaw, pitch, listOf(start, finalGoal), listOf(start), false, isSearching())
            }
            val direct =
                solveTrajectory(level, player, directGoal, phase, config, currentYaw, currentPitch, boostTicks, 0)
            if (direct != null) {
                return Guidance(
                    directGoal,
                    direct.yaw,
                    direct.pitch,
                    listOf(start, directGoal),
                    direct.positions,
                    direct.forceRocket,
                    isSearching()
                )
            }
        }

        if (path.isEmpty()) return null

        val first = min(playerNear + 1, path.size - 1)
        var furthest = first
        var accumulated = start.distanceTo(path[first])
        while (furthest + 1 < path.size && accumulated < config.lookaheadDistance) {
            accumulated += path[furthest].distanceTo(path[furthest + 1])
            furthest++
        }

        for (relaxation in 0..2) {
            val scale = when (relaxation) {
                0 -> 1.0
                1 -> 0.5
                else -> 0.0
            }
            for (idx in furthest downTo first) {
                val candidate = path[idx]
                if (!corridorClear(level, player, start, candidate, config, scale)) continue
                if (idx + 1 < path.size && !pointRayClear(level, player, candidate, path[idx + 1])) continue

                val solution = solveTrajectory(
                    level,
                    player,
                    candidate,
                    phase,
                    config,
                    currentYaw,
                    currentPitch,
                    boostTicks,
                    relaxation
                )
                if (solution != null) {
                    return Guidance(
                        candidate,
                        solution.yaw,
                        solution.pitch,
                        path,
                        solution.positions,
                        solution.forceRocket,
                        isSearching()
                    )
                }
            }
        }
        return null
    }

    private fun solveTrajectory(
        level: Level,
        player: Player,
        goal: Vec3,
        phase: Phase,
        config: Config,
        currentYaw: Float,
        currentPitch: Float,
        boostTicks: Int,
        relaxation: Int,
    ): FlightSolution? {
        val start = flightEyePosition(player)
        val (desiredYaw, idealPitch) = angleTo(start, goal)
        // 长矛俯冲允许浅角度高速掠过（不一定像重锤那样强压 40°），但避免无意义仰头减速。
        val minPitch = max(-89.0, idealPitch - config.pitchRange).toFloat()
        val maxPitch = min(89.0, idealPitch + config.pitchRange).toFloat()
        val step = max(1.0, config.pitchStep)

        var best: FlightSolution? = null
        var bestScore = -Double.MAX_VALUE
        val initialDist = start.distanceTo(goal)
        val goalDir = goal.subtract(start)
        val normGoalDir = if (goalDir.lengthSqr() < 1.0E-6) Vec3.ZERO else goalDir.normalize()
        val requiredProgress = min(0.75, max(0.15, initialDist * 0.04))
        val maxOffset = ceil(config.pitchRange / step).toInt()

        for (offset in 0..maxOffset) {
            val pitches = if (offset == 0) {
                floatArrayOf(idealPitch.coerceIn(minPitch, maxPitch))
            } else {
                floatArrayOf(
                    (idealPitch + offset * step).toFloat().coerceIn(minPitch, maxPitch),
                    (idealPitch - offset * step).toFloat().coerceIn(minPitch, maxPitch),
                )
            }
            for (pitch in pitches) {
                val sim = simulate(
                    level,
                    player,
                    goal,
                    desiredYaw,
                    pitch,
                    currentYaw,
                    currentPitch,
                    config,
                    boostTicks,
                    false,
                    relaxation
                )
                    ?: continue
                val displacement = sim.end.subtract(start)
                val alignment = if (displacement.lengthSqr() < 1.0E-6 || goalDir.lengthSqr() < 1.0E-6) {
                    0.0
                } else {
                    displacement.normalize().dot(normGoalDir)
                }
                val forwardProgress = displacement.dot(normGoalDir)
                val finalDist = sim.end.distanceTo(goal)
                val overshoot = max(0.0, forwardProgress - initialDist)
                if (forwardProgress < requiredProgress && finalDist > initialDist - 0.10) continue

                val speedBonus = if (phase == Phase.Approach) sim.velocity.length() * 6.0 else 0.0
                val score = alignment * 12.0 +
                        (initialDist - sim.closestTickDistance) * 32.0 +
                        min(forwardProgress, initialDist) * 4.0 +
                        speedBonus -
                        finalDist * 2.0 -
                        overshoot * 40.0 -
                        abs(Mth.wrapDegrees(pitch - idealPitch)) * 0.02
                if (score > bestScore) {
                    bestScore = score
                    best = FlightSolution(sim.firstYaw, sim.firstPitch, sim.positions, false)
                }
            }
        }

        if (best != null || relaxation < 2 || boostTicks > 0) return best

        for (delay in 1..3) {
            val pitch = idealPitch.coerceIn(minPitch, maxPitch)
            val boosted =
                simulate(level, player, goal, desiredYaw, pitch, currentYaw, currentPitch, config, 10, true, delay)
            if (boosted != null) {
                return FlightSolution(boosted.firstYaw, boosted.firstPitch, boosted.positions, true)
            }
        }
        return null
    }

    private fun emergency(
        level: Level,
        player: Player,
        goal: Vec3,
        phase: Phase,
        config: Config,
        currentYaw: Float,
        currentPitch: Float,
        boostTicks: Int,
    ): Guidance? {
        val start = flightEyePosition(player)
        val goalDist = start.distanceTo(goal)
        if (phase == Phase.Approach && goalDist <= config.goalRadius + 0.05) return null
        val (idealYaw, idealPitch) = angleTo(start, goal)
        val yawOffsets = if (phase == Phase.Approach) {
            doubleArrayOf(0.0, 15.0, -15.0, 30.0, -30.0, 45.0, -45.0)
        } else {
            doubleArrayOf(0.0, 25.0, -25.0, 45.0, -45.0, 70.0, -70.0)
        }
        val pitches = if (phase == Phase.Approach) {
            floatArrayOf(idealPitch, 10.0f, 30.0f, 50.0f, -15.0f)
        } else {
            floatArrayOf(idealPitch, -25.0f, -10.0f, 10.0f)
        }

        val goalDir = goal.subtract(start)
        if (goalDir.lengthSqr() < 1.0E-6) return null
        val normGoal = goalDir.normalize()

        var best: FlightSolution? = null
        var bestProgress = -Double.MAX_VALUE
        for (yawOffset in yawOffsets) {
            val yaw = Mth.wrapDegrees((idealYaw + yawOffset).toFloat())
            for (pitch in pitches) {
                val look = Vec3.directionFromRotation(pitch, yaw)
                val emergencyGoal = start.add(look.scale(max(4.0, config.lookaheadDistance * 0.5)))
                val sim = simulate(
                    level,
                    player,
                    emergencyGoal,
                    yaw,
                    pitch,
                    currentYaw,
                    currentPitch,
                    config,
                    boostTicks,
                    false,
                    2
                )
                    ?: continue
                val progress = sim.end.subtract(start).dot(normGoal)
                if (progress > bestProgress) {
                    bestProgress = progress
                    best = FlightSolution(sim.firstYaw, sim.firstPitch, sim.positions, false)
                }
            }
        }
        if (best == null || bestProgress < -0.05) return null
        val aimDist = min(config.lookaheadDistance, goalDist)
        if (aimDist < 0.05) return null
        val aim = start.add(Vec3.directionFromRotation(best.pitch, best.yaw).scale(aimDist))
        return Guidance(aim, best.yaw, best.pitch, listOf(start, aim), best.positions, best.forceRocket, isSearching())
    }

    private fun simulate(
        level: Level,
        player: Player,
        goal: Vec3,
        targetYaw: Float,
        targetPitch: Float,
        currentYaw: Float,
        currentPitch: Float,
        config: Config,
        boostTicks: Int,
        delayedBoost: Boolean,
        relaxation: Int,
    ): Simulation? {
        var pos = flightEyePosition(player)
        var vel = player.deltaMovement
        var box = flightBox(player)
        val positions = ArrayList<Vec3>(config.simulationTicks + 1)
        positions.add(pos)
        val delay = if (delayedBoost) relaxation else 0
        var simYaw = currentYaw
        var simPitch = currentPitch
        var firstYaw = currentYaw
        var firstPitch = currentPitch
        var closestDist = pos.distanceTo(goal)

        for (tick in 0 until config.simulationTicks) {
            simYaw = approachAngle(simYaw, targetYaw, config.turnRate.toFloat())
            simPitch = approachAngle(simPitch, targetPitch, config.turnRate.toFloat())
            if (tick == 0) {
                firstYaw = simYaw
                firstPitch = simPitch
            }
            val look = Vec3.directionFromRotation(simPitch, simYaw)
            val gravity = effectiveGravity(player, vel)
            vel = ElytraSpearFlightBoost.stepVanillaElytra(vel, look, simPitch, gravity)
            if (tick >= delay && tick - delay < boostTicks) {
                vel = ElytraSpearFlightBoost.applyFireworkBoost(vel, look)
            }

            val margin = when (relaxation) {
                0 -> config.safetyMargin
                1 -> config.safetyMargin * 0.5
                else -> 0.01
            }
            val collisionBox = box.inflate(min(0.12, margin))
            val resolved = resolveMovement(level, player, collisionBox, vel)
            if (!sameMovement(vel, resolved) || touchesHazard(level, collisionBox.expandTowards(resolved))) {
                return null
            }
            box = box.move(resolved)
            pos = pos.add(resolved)
            positions.add(pos)
            closestDist = min(closestDist, pos.distanceTo(goal))
            if (pos.distanceToSqr(goal) < 0.5) break
        }

        if (!pointRayClear(level, player, pos, goal)) return null
        return Simulation(pos, vel, positions, firstYaw, firstPitch, closestDist)
    }

    context(nn: NonNullContext)
    private fun beginSearch(
        level: Level,
        player: Player,
        start: Vec3,
        goal: Vec3,
        targetId: Int,
        phase: Phase,
        config: Config,
    ) {
        searchFuture?.cancel(true)
        val generation = ++searchGeneration
        val request = SearchRequest(
            start = start,
            goal = goal,
            targetId = targetId,
            phase = phase,
            generation = generation,
            spacing = config.nodeSpacing.coerceIn(0.25, 1.5),
            radius = start.distanceTo(goal) + max(10.0, config.lookaheadDistance * 2.0),
        )
        val snapshot =
            CollisionSnapshot.capture(level, player, start, goal, targetId, config, PlayerUtils.getPing(player))
        searchRequest = request
        searchFuture = CompletableFuture.supplyAsync({
            SearchResult(findPath(snapshot, request, config), request)
        }, PATH_EXECUTOR).exceptionally {
            SearchResult(PathSearchResult(emptyList(), false), request)
        }
    }

    private fun findPath(snapshot: CollisionSnapshot, request: SearchRequest, config: Config): PathSearchResult {
        val directEnd = endpointForRadius(request.start, request.goal, config.goalRadius)
        if (snapshot.corridorClear(request.start, directEnd, config, 1.0) &&
            snapshot.pointClear(directEnd, request.goal)
        ) {
            return PathSearchResult(listOf(request.start, directEnd), true)
        }

        val open = PriorityQueue<OpenNode>()
        val cameFrom = HashMap<AirNode, AirNode>()
        val gScore = HashMap<AirNode, Double>()
        val closed = HashSet<AirNode>()
        val origin = AirNode(0, 0, 0)
        var bestNode = origin
        var bestHeuristic = request.start.distanceTo(request.goal)
        var visited = 0

        open.add(OpenNode(origin, max(0.0, bestHeuristic - config.goalRadius)))
        gScore[origin] = 0.0

        while (open.isNotEmpty() && visited++ < config.maxNodes) {
            if (Thread.currentThread().isInterrupted || request.generation != searchGeneration) {
                return PathSearchResult(emptyList(), false)
            }
            val current = open.poll().node
            if (!closed.add(current)) continue
            val currentPoint = nodePosition(request.start, current, request.spacing)

            if (current != origin &&
                currentPoint.distanceTo(request.goal) <= max(config.goalRadius, request.spacing * 1.75) &&
                snapshot.pointClear(currentPoint, request.goal)
            ) {
                val completed = reconstruct(request, cameFrom, current)
                if (completed.last().distanceToSqr(request.goal) > 1.0E-6) {
                    completed.add(request.goal)
                }
                return PathSearchResult(smooth(snapshot, completed, config), false)
            }

            val currentG = gScore[current] ?: Double.POSITIVE_INFINITY
            val prev = cameFrom[current]
            val prevEdge = if (prev != null) {
                currentPoint.subtract(nodePosition(request.start, prev, request.spacing))
            } else {
                request.goal.subtract(request.start)
            }
            val prevNorm = if (prevEdge.lengthSqr() > 1.0E-7) prevEdge.normalize() else null

            for (dx in -1..1) {
                for (dy in -1..1) {
                    for (dz in -1..1) {
                        if (dx == 0 && dy == 0 && dz == 0) continue
                        val next = AirNode(current.x + dx, current.y + dy, current.z + dz)
                        if (next in closed) continue
                        val nextPoint = nodePosition(request.start, next, request.spacing)
                        if (request.start.distanceTo(nextPoint) > request.radius || !snapshot.contains(nextPoint)) continue
                        if (!snapshot.corridorClear(currentPoint, nextPoint, config, 0.5)) continue

                        val edge = nextPoint.subtract(currentPoint)
                        var turnPenalty = 0.0
                        if (prevNorm != null && edge.lengthSqr() > 1.0E-7) {
                            val turn = 1.0 - prevNorm.dot(edge.normalize()).coerceIn(-1.0, 1.0)
                            turnPenalty = (turn * 6.0 + turn * turn * 10.0) * request.spacing
                        }
                        val lineDev = sqrt(distanceToSegmentSqr(nextPoint, request.start, request.goal))
                        val vertPenalty = if (request.phase == Phase.Climb) {
                            max(0.0, -edge.y) * 0.35
                        } else {
                            max(0.0, edge.y) * 0.25
                        }
                        val tentative = currentG + edge.length() + turnPenalty + lineDev * 0.65 + vertPenalty
                        if (tentative >= (gScore[next] ?: Double.POSITIVE_INFINITY)) continue

                        cameFrom[next] = current
                        gScore[next] = tentative
                        val heuristic = max(0.0, nextPoint.distanceTo(request.goal) - config.goalRadius)
                        open.add(OpenNode(next, tentative + heuristic))
                        if (heuristic < bestHeuristic && request.start.distanceTo(nextPoint) >= request.spacing * 2.0) {
                            bestHeuristic = heuristic
                            bestNode = next
                        }
                    }
                }
            }
        }

        if (request.phase == Phase.Approach) return PathSearchResult(emptyList(), false)
        return if (bestNode == origin) {
            PathSearchResult(emptyList(), false)
        } else {
            PathSearchResult(smooth(snapshot, reconstruct(request, cameFrom, bestNode), config), false)
        }
    }

    private fun reconstruct(request: SearchRequest, cameFrom: Map<AirNode, AirNode>, end: AirNode): MutableList<Vec3> {
        val result = ArrayList<Vec3>()
        var current: AirNode? = end
        while (current != null) {
            result.add(nodePosition(request.start, current, request.spacing))
            current = cameFrom[current]
        }
        result.reverse()
        if (result.isEmpty() || result.first().distanceToSqr(request.start) > 1.0E-6) {
            result.add(0, request.start)
        }
        return result
    }

    private fun smooth(snapshot: CollisionSnapshot, raw: List<Vec3>, config: Config): List<Vec3> {
        if (raw.size <= 2) return raw
        val result = ArrayList<Vec3>()
        var anchor = 0
        result.add(raw.first())
        while (anchor < raw.size - 1) {
            var furthest = anchor + 1
            for (candidate in anchor + 2 until raw.size) {
                if (snapshot.corridorClear(raw[anchor], raw[candidate], config, 0.5)) {
                    furthest = candidate
                }
            }
            result.add(raw[furthest])
            anchor = furthest
        }
        return result
    }

    private fun rebase(level: Level, player: Player, completed: List<Vec3>, config: Config): List<Vec3> {
        if (completed.size < 2) return emptyList()
        val start = flightEyePosition(player)
        var best = -1
        for (i in completed.size - 1 downTo 1) {
            if (corridorClear(level, player, start, completed[i], config, 1.0)) {
                best = i
                break
            }
        }
        if (best < 0) return emptyList()
        val result = ArrayList<Vec3>(completed.size - best + 1)
        result.add(start)
        for (i in best until completed.size) result.add(completed[i])
        return result
    }

    private fun retarget(
        level: Level,
        player: Player,
        completed: List<Vec3>,
        liveGoal: Vec3,
        config: Config
    ): List<Vec3> {
        if (completed.size < 2) return emptyList()
        val start = flightEyePosition(player)
        val liveEnd = endpointForRadius(start, liveGoal, config.goalRadius)
        if (!pointRayClear(level, player, liveEnd, liveGoal)) return emptyList()

        var anchor = -1
        for (i in completed.indices) {
            if (corridorClear(level, player, completed[i], liveEnd, config, 1.0)) {
                anchor = i
                break
            }
        }
        if (anchor < 0) return emptyList()
        val result = ArrayList<Vec3>(anchor + 2)
        for (i in 0..anchor) result.add(completed[i])
        if (result.last().distanceToSqr(liveEnd) > 1.0E-4) result.add(liveEnd)
        else result[result.lastIndex] = liveEnd
        return result
    }

    private fun updatePlayerNear(position: Vec3, reach: Double) {
        if (path.isEmpty()) {
            playerNear = 0
            return
        }
        val start = max(0, maxPlayerNear - 2)
        val end = min(path.size - 1, maxPlayerNear + 24)
        var best = min(maxPlayerNear, path.size - 1)
        var bestDist = position.distanceToSqr(path[best])
        for (i in start..end) {
            val d = position.distanceToSqr(path[i])
            if (d < bestDist) {
                bestDist = d
                best = i
            }
        }
        if (best + 1 < path.size && position.distanceTo(path[best + 1]) <= reach) best++
        playerNear = max(playerNear, best)
        maxPlayerNear = max(maxPlayerNear, playerNear)
    }

    private fun searchMatches(targetId: Int, phase: Phase, goal: Vec3, movementThreshold: Double): Boolean {
        val req = searchRequest ?: return false
        return req.targetId == targetId && req.phase == phase &&
                req.goal.distanceToSqr(goal) <= Mth.square(movementThreshold)
    }

    private fun isSearching(): Boolean = searchFuture != null && !searchFuture!!.isDone

    private data class AirNode(val x: Int, val y: Int, val z: Int)

    private data class OpenNode(val node: AirNode, val score: Double) : Comparable<OpenNode> {
        override fun compareTo(other: OpenNode): Int = score.compareTo(other.score)
    }

    private data class SearchRequest(
        val start: Vec3,
        val goal: Vec3,
        val targetId: Int,
        val phase: Phase,
        val generation: Int,
        val spacing: Double,
        val radius: Double,
    )

    private data class PathSearchResult(val path: List<Vec3>, val direct: Boolean)

    private data class SearchResult(
        val path: List<Vec3>,
        val direct: Boolean,
        val targetId: Int,
        val phase: Phase,
        val goal: Vec3,
        val generation: Int,
    ) {
        constructor(result: PathSearchResult, request: SearchRequest) : this(
            result.path, result.direct, request.targetId, request.phase, request.goal, request.generation,
        )
    }

    private data class Simulation(
        val end: Vec3,
        val velocity: Vec3,
        val positions: List<Vec3>,
        val firstYaw: Float,
        val firstPitch: Float,
        val closestTickDistance: Double,
    )

    private data class FlightSolution(
        val yaw: Float,
        val pitch: Float,
        val positions: List<Vec3>,
        val forceRocket: Boolean,
    )

    private class CollisionSnapshot(
        private val shapes: Map<Long, List<VoxelShape>>,
        private val localPlayerBox: AABB,
        private val corridorStart: Vec3,
        private val corridorEnd: Vec3,
        private val corridorRadiusSqr: Double,
        private val minX: Int,
        private val minY: Int,
        private val minZ: Int,
        private val maxX: Int,
        private val maxY: Int,
        private val maxZ: Int,
    ) {
        fun contains(point: Vec3): Boolean =
            point.x >= minX && point.x <= maxX &&
                    point.y >= minY && point.y <= maxY &&
                    point.z >= minZ && point.z <= maxZ &&
                    distanceToSegmentSqr(point, corridorStart, corridorEnd) <= corridorRadiusSqr

        fun corridorClear(from: Vec3, to: Vec3, config: Config, clearanceScale: Double): Boolean {
            val movement = to.subtract(from)
            val clearance = min(0.12, max(0.02, config.clearance * 0.08)) * clearanceScale
            val steps = max(1, ceil(movement.length() / 0.2).toInt())
            for (i in 0..steps) {
                val point = from.add(movement.scale(i / steps.toDouble()))
                if (!contains(point) || collides(localPlayerBox.move(point).inflate(clearance))) return false
            }
            return true
        }

        fun pointClear(from: Vec3, to: Vec3): Boolean {
            val movement = to.subtract(from)
            val steps = max(1, ceil(movement.length() / 0.2).toInt())
            for (i in 0..steps) {
                val point = from.add(movement.scale(i / steps.toDouble()))
                if (!contains(point) || collides(localPlayerBox.move(point).inflate(0.01))) return false
            }
            return true
        }

        private fun collides(box: AABB): Boolean {
            val x0 = Mth.floor(box.minX + 1.0E-7)
            val y0 = Mth.floor(box.minY + 1.0E-7)
            val z0 = Mth.floor(box.minZ + 1.0E-7)
            val x1 = Mth.floor(box.maxX - 1.0E-7)
            val y1 = Mth.floor(box.maxY - 1.0E-7)
            val z1 = Mth.floor(box.maxZ - 1.0E-7)
            if (x0 < minX || y0 < minY || z0 < minZ || x1 > maxX || y1 > maxY || z1 > maxZ) return true
            val probe = Shapes.create(box)
            for (x in x0..x1) {
                for (y in y0..y1) {
                    for (z in z0..z1) {
                        val indexed = shapes[BlockPos.asLong(x, y, z)] ?: continue
                        for (shape in indexed) {
                            if (Shapes.joinIsNotEmpty(probe, shape, BooleanOp.AND)) return true
                        }
                    }
                }
            }
            return false
        }

        companion object {
            fun capture(
                level: Level,
                player: Player,
                start: Vec3,
                goal: Vec3,
                targetId: Int,
                config: Config,
                pingMs: Int,
            ): CollisionSnapshot {
                val radius = (config.lookaheadDistance * 0.75 + config.clearance * 2.0).coerceIn(10.0, 24.0)
                val minX = Mth.floor(min(start.x, goal.x) - radius)
                val minY = max(level.minY, Mth.floor(min(start.y, goal.y) - radius))
                val minZ = Mth.floor(min(start.z, goal.z) - radius)
                val maxX = Mth.ceil(max(start.x, goal.x) + radius)
                val maxY = min(level.maxY - 1, Mth.ceil(max(start.y, goal.y) + radius))
                val maxZ = Mth.ceil(max(start.z, goal.z) + radius)

                val shapes = HashMap<Long, MutableList<VoxelShape>>()
                val pos = BlockPos.MutableBlockPos()
                val radiusSqr = radius * radius
                val context = CollisionContext.of(player)

                for (x in minX..maxX) {
                    for (y in minY..maxY) {
                        for (z in minZ..maxZ) {
                            val center = Vec3(x + 0.5, y + 0.5, z + 0.5)
                            if (distanceToSegmentSqr(center, start, goal) > radiusSqr) continue
                            pos.set(x, y, z)
                            if (!level.chunkSource.hasChunk(
                                    SectionPos.blockToSectionCoord(x),
                                    SectionPos.blockToSectionCoord(z)
                                )
                            ) {
                                indexShape(
                                    shapes,
                                    Shapes.create(
                                        AABB(
                                            x.toDouble(),
                                            y.toDouble(),
                                            z.toDouble(),
                                            x + 1.0,
                                            y + 1.0,
                                            z + 1.0
                                        )
                                    )
                                )
                                continue
                            }
                            val state = level.getBlockState(pos)
                            val hazardous = state.`is`(Blocks.COBWEB) ||
                                    state.`is`(Blocks.SCAFFOLDING) ||
                                    state.`is`(Blocks.POWDER_SNOW) ||
                                    state.`is`(BlockTags.CLIMBABLE) ||
                                    !state.fluidState.isEmpty
                            if (hazardous) {
                                indexShape(
                                    shapes,
                                    Shapes.create(
                                        AABB(
                                            x.toDouble(),
                                            y.toDouble(),
                                            z.toDouble(),
                                            x + 1.0,
                                            y + 1.0,
                                            z + 1.0
                                        )
                                    )
                                )
                            } else {
                                val collision = state.getCollisionShape(level, pos, context)
                                if (!collision.isEmpty) indexShape(
                                    shapes,
                                    collision.move(x.toDouble(), y.toDouble(), z.toDouble())
                                )
                            }
                        }
                    }
                }

                val entityRegion =
                    AABB(minX.toDouble(), minY.toDouble(), minZ.toDouble(), maxX + 1.0, maxY + 1.0, maxZ + 1.0)
                val leadTicks = ceil(pingMs.coerceAtLeast(0) * 20.0 / 2000.0).toInt().coerceIn(0, 8)
                for (entity in level.getEntities(player, entityRegion) {
                    it.id != targetId && it.canBeCollidedWith(
                        player
                    )
                }) {
                    val projected = entity.boundingBox
                        .expandTowards(entity.deltaMovement.scale(max(1, leadTicks + 6).toDouble()))
                        .inflate(0.03)
                    indexShape(shapes, Shapes.create(projected))
                }

                val localPlayerBox = flightBox(player).move(start.scale(-1.0))
                return CollisionSnapshot(
                    shapes,
                    localPlayerBox,
                    start,
                    goal,
                    radiusSqr,
                    minX,
                    minY,
                    minZ,
                    maxX,
                    maxY,
                    maxZ
                )
            }

            private fun indexShape(index: MutableMap<Long, MutableList<VoxelShape>>, shape: VoxelShape) {
                if (shape.isEmpty) return
                val bounds = shape.bounds()
                val x0 = Mth.floor(bounds.minX + 1.0E-7)
                val y0 = Mth.floor(bounds.minY + 1.0E-7)
                val z0 = Mth.floor(bounds.minZ + 1.0E-7)
                val x1 = Mth.floor(bounds.maxX - 1.0E-7)
                val y1 = Mth.floor(bounds.maxY - 1.0E-7)
                val z1 = Mth.floor(bounds.maxZ - 1.0E-7)
                for (x in x0..x1) {
                    for (y in y0..y1) {
                        for (z in z0..z1) {
                            index.computeIfAbsent(BlockPos.asLong(x, y, z)) { ArrayList() }.add(shape)
                        }
                    }
                }
            }
        }
    }

    companion object {
        private val PATH_EXECUTOR = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "Epsilon-ElytraSpear-Pathfinder").apply { isDaemon = true }
        }

        private fun endpointForRadius(start: Vec3, goal: Vec3, radius: Double): Vec3 {
            val delta = goal.subtract(start)
            val dist = delta.length()
            if (dist <= radius || dist < 1.0E-6) return start
            return goal.subtract(delta.normalize().scale(radius))
        }

        internal fun distanceToSegmentSqr(point: Vec3, start: Vec3, end: Vec3): Double {
            val segment = end.subtract(start)
            val lenSqr = segment.lengthSqr()
            if (lenSqr < 1.0E-8) return point.distanceToSqr(start)
            val t = (point.subtract(start).dot(segment) / lenSqr).coerceIn(0.0, 1.0)
            return point.distanceToSqr(start.add(segment.scale(t)))
        }

        private fun nodePosition(origin: Vec3, node: AirNode, spacing: Double): Vec3 =
            origin.add(node.x * spacing, node.y * spacing, node.z * spacing)

        private fun corridorClear(
            level: Level,
            player: Player,
            from: Vec3,
            to: Vec3,
            config: Config,
            clearanceScale: Double,
        ): Boolean {
            val movement = to.subtract(from)
            val length = movement.length()
            val base = flightBox(player).move(from.subtract(flightEyePosition(player)))
            if (length < 1.0E-6) return !collides(level, player, base)

            val velocity = player.deltaMovement
            val baseMargin = min(0.12, max(0.02, config.clearance * 0.08))
            val horizontal =
                min(0.16, baseMargin + velocity.horizontalDistance() * config.speedClearance * 0.08) * clearanceScale
            val vertical = min(0.14, baseMargin + abs(velocity.y) * config.speedClearance * 0.08) * clearanceScale
            val steps = max(1, ceil(length / 0.2).toInt())
            for (i in 1..steps) {
                val sample = base.move(movement.scale(i / steps.toDouble())).inflate(horizontal, vertical, horizontal)
                if (collides(level, player, sample)) return false
            }
            return true
        }

        private fun pointRayClear(level: Level, player: Player, from: Vec3, to: Vec3): Boolean {
            val movement = to.subtract(from)
            val length = movement.length()
            val base = flightBox(player).move(from.subtract(flightEyePosition(player)))
            if (length < 1.0E-6) return !collides(level, player, base.inflate(0.01))
            val steps = max(1, ceil(length / 0.2).toInt())
            for (i in 0..steps) {
                val sample = base.move(movement.scale(i / steps.toDouble())).inflate(0.01)
                if (collides(level, player, sample)) return false
            }
            return true
        }

        private fun collides(level: Level, player: Player, box: AABB): Boolean {
            val center = BlockPos.containing(box.center)
            if (!level.chunkSource.hasChunk(
                    SectionPos.blockToSectionCoord(center.x),
                    SectionPos.blockToSectionCoord(center.z)
                )
            ) return true
            if (level.getBlockCollisions(player, box).iterator().hasNext()) return true
            return touchesHazard(level, box)
        }

        fun touchesHazard(level: Level, box: AABB): Boolean {
            val pos = BlockPos.MutableBlockPos()
            val x0 = Mth.floor(box.minX + 1.0E-7)
            val y0 = Mth.floor(box.minY + 1.0E-7)
            val z0 = Mth.floor(box.minZ + 1.0E-7)
            val x1 = Mth.floor(box.maxX - 1.0E-7)
            val y1 = Mth.floor(box.maxY - 1.0E-7)
            val z1 = Mth.floor(box.maxZ - 1.0E-7)
            for (x in x0..x1) {
                for (y in y0..y1) {
                    for (z in z0..z1) {
                        pos.set(x, y, z)
                        if (!level.chunkSource.hasChunk(
                                SectionPos.blockToSectionCoord(x),
                                SectionPos.blockToSectionCoord(z)
                            )
                        ) return true
                        val state = level.getBlockState(pos)
                        if (state.`is`(Blocks.COBWEB) ||
                            state.`is`(Blocks.SCAFFOLDING) ||
                            state.`is`(Blocks.POWDER_SNOW) ||
                            state.`is`(BlockTags.CLIMBABLE) ||
                            !state.fluidState.isEmpty
                        ) return true
                    }
                }
            }
            return false
        }

        private fun angleTo(from: Vec3, to: Vec3): Pair<Float, Float> {
            val delta = to.subtract(from)
            val yaw = (Math.toDegrees(atan2(delta.z, delta.x)) - 90.0).toFloat()
            val pitch = (-Math.toDegrees(atan2(delta.y, sqrt(delta.x * delta.x + delta.z * delta.z)))).toFloat()
            return Mth.wrapDegrees(yaw) to pitch.coerceIn(-89.0f, 89.0f)
        }

        private fun approachAngle(current: Float, target: Float, maxChange: Float): Float =
            current + Mth.wrapDegrees(target - current).coerceIn(-maxChange, maxChange)

        private fun flightPose(player: Player): Pose =
            if (player.isFallFlying) Pose.FALL_FLYING else player.pose

        private fun flightBox(player: Player): AABB =
            player.getDimensions(flightPose(player)).makeBoundingBox(player.position())

        private fun flightEyePosition(player: Player): Vec3 {
            val pose = flightPose(player)
            return player.position().add(0.0, player.getEyeHeight(pose).toDouble(), 0.0)
        }

        private fun effectiveGravity(player: Player, velocity: Vec3): Double =
            if (velocity.y <= 0.0 && player.hasEffect(MobEffects.SLOW_FALLING)) {
                min(player.gravity, 0.01)
            } else {
                player.gravity
            }

        private fun resolveMovement(level: Level, player: Player, box: AABB, movement: Vec3): Vec3 {
            val entities = level.getEntityCollisions(player, box.expandTowards(movement))
            return Entity.collideBoundingBox(player, movement, box, level, entities)
        }

        private fun sameMovement(requested: Vec3, resolved: Vec3): Boolean =
            abs(requested.x - resolved.x) < 1.0E-7 &&
                    abs(requested.y - resolved.y) < 1.0E-7 &&
                    abs(requested.z - resolved.z) < 1.0E-7
    }
}
