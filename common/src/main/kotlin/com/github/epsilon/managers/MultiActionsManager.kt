package com.github.epsilon.managers

import com.github.epsilon.events.api.AlwaysListening
import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.*
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.jvm.runSafe
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.entity.player.Input

/**
 * 统一管理多动作防冲突期间的疾跑与移动输入状态控制。
 *
 * 模块可通过 [requestStopSprinting]/[releaseStopSprinting] 与 [requestCancelInput]/[releaseCancelInput]
 * 持有或释放对应状态锁，或通过 [runWhenReady]/[runWithoutSprinting] 在确认客户端与服务端同步状态
 * 均满足条件后再执行动作（用于规避 Grim MultiActionsC/D 等检查）。
 */
object MultiActionsManager : AlwaysListening {

    private data class PendingAction(
        val stopSprinting: Boolean,
        val cancelInput: Boolean,
        val holdSprintUntilTickEnd: Boolean,
        val action: NonNullContext.() -> Unit,
    )

    private val stopSprintOwners = LinkedHashSet<Any>()
    private val cancelInputOwners = LinkedHashSet<Any>()
    private val tickHoldSprintOwners = LinkedHashSet<Any>()
    private val pendingActions = LinkedHashMap<Any, PendingAction>()

    init {
        safeEventHandler<ClientTickEvent.Pre>(EventPriority.HIGHEST, alwaysListening = true) {
            if (shouldPreventSprinting()) {
                stopClientSprinting(player)
            }

            if (pendingActions.isNotEmpty()) {
                val readyOwners = pendingActions.keys.toList()
                for (owner in readyOwners) {
                    val pending = pendingActions[owner] ?: continue
                    if (!isReady(player, pending.stopSprinting, pending.cancelInput)) {
                        continue
                    }
                    pendingActions.remove(owner)
                    if (pending.stopSprinting && pending.holdSprintUntilTickEnd) {
                        tickHoldSprintOwners.add(owner)
                    }
                    pending.action.invoke(this)
                }
            }
        }

        // 优先级低于 LOWEST，确保覆盖 MovementFix / Eagle / Criticals 等模块写入的移动、潜行与疾跑输入
        handler<KeyboardInputEvent>(priority = EventPriority.LOWEST - 100, alwaysListening = true) { event ->
            if (shouldCancelInput()) {
                event.forward = 0.0f
                event.strafe = 0.0f
                event.jump = false
                event.sneak = false
            }
            if (shouldPreventSprinting()) {
                event.sprint = false
            }
        }

        handler<AfterSendPositionEvent>(EventPriority.HIGHEST, alwaysListening = true) {
            tickHoldSprintOwners.clear()
        }

        handler<ClientTickEvent.Post>(EventPriority.LOWEST, alwaysListening = true) {
            tickHoldSprintOwners.clear()
        }

        handler<GameLeftEvent>(alwaysListening = true) {
            reset()
        }

        handler<LevelUpdateEvent>(alwaysListening = true) {
            reset()
        }

        handler<RespawnEvent>(alwaysListening = true) {
            reset()
        }
    }

    /**
     * 当前是否存在需要阻止客户端进入或保持疾跑状态的请求。
     */
    fun shouldPreventSprinting(): Boolean {
        return stopSprintOwners.isNotEmpty() ||
                tickHoldSprintOwners.isNotEmpty() ||
                pendingActions.values.any { it.stopSprinting }
    }

    /**
     * 当前是否存在需要取消移动、跳跃与潜行输入的请求。
     */
    fun shouldCancelInput(): Boolean {
        return cancelInputOwners.isNotEmpty() ||
                pendingActions.values.any { it.cancelInput }
    }

    /**
     * 检查客户端当前或服务端已同步状态是否仍处于疾跑中。
     */
    fun isPlayerSprinting(player: LocalPlayer? = mc.player): Boolean {
        if (player == null) return false
        return player.isSprinting || player.wasSprinting
    }

    /**
     * 检查客户端与服务端同步状态是否均已退出疾跑。
     */
    fun isSprintStopped(player: LocalPlayer? = mc.player): Boolean {
        return !isPlayerSprinting(player)
    }

    /**
     * 检查 [Input] 是否包含移动、跳跃或潜行输入。
     */
    fun hasActiveMovementInput(input: Input): Boolean {
        return input.forward || input.backward || input.left || input.right || input.jump || input.shift
    }

    /**
     * 检查客户端当前输入与最近同步给服务端的输入是否均已停止移动与潜行。
     */
    fun isInputStopped(player: LocalPlayer? = mc.player): Boolean {
        if (player == null) return true
        return !hasActiveMovementInput(player.input.keyPresses) && !hasActiveMovementInput(player.lastSentInput)
    }

    /**
     * 为指定调用方登记禁止疾跑请求，并立即关闭客户端疾跑状态。
     */
    fun requestStopSprinting(owner: Any) {
        stopSprintOwners.add(owner)
        stopClientSprinting()
    }

    /**
     * 释放指定调用方的禁止疾跑请求。
     */
    fun releaseStopSprinting(owner: Any) {
        stopSprintOwners.remove(owner)
    }

    /**
     * 为指定调用方登记取消移动/潜行输入请求。
     */
    fun requestCancelInput(owner: Any) {
        cancelInputOwners.add(owner)
    }

    /**
     * 释放指定调用方的取消移动/潜行输入请求。
     */
    fun releaseCancelInput(owner: Any) {
        cancelInputOwners.remove(owner)
    }

    /**
     * 检查客户端与服务端同步状态是否均已满足 [stopSprinting] 与 [cancelInput] 要求。
     */
    fun isReadyForAction(
        player: LocalPlayer? = mc.player,
        stopSprinting: Boolean = true,
        cancelInput: Boolean = false,
    ): Boolean {
        if (player == null) return true
        return isReady(player, stopSprinting, cancelInput)
    }

    /**
     * 在当前 tick 剩余阶段保持禁止疾跑（直至位置同步或 tick 结束），防止同 tick 重新触发疾跑。
     */
    fun holdSprintUntilTickEnd(owner: Any) {
        tickHoldSprintOwners.add(owner)
        stopClientSprinting()
    }

    /**
     * 查询指定调用方当前是否正持有禁止疾跑请求或等待中的非疾跑动作。
     */
    fun isStopSprintingRequested(owner: Any): Boolean {
        return owner in stopSprintOwners ||
                owner in tickHoldSprintOwners ||
                pendingActions[owner]?.stopSprinting == true
    }

    /**
     * 在确认客户端与服务端同步状态均满足 [stopSprinting] 与 [cancelInput] 要求后再执行 [action]。
     *
     * - 未处于有效世界上下文时直接返回 false，不登记任务。
     * - 若当前状态已满足全部要求，立即执行 [action] 并返回 true。
     * - 若当前状态尚未同步完成，则登记拦截与延迟任务，待确认满足条件后的 tick 执行，返回 false。
     */
    fun runWhenReady(
        owner: Any,
        stopSprinting: Boolean = true,
        cancelInput: Boolean = false,
        holdSprintUntilTickEnd: Boolean = true,
        action: NonNullContext.() -> Unit,
    ): Boolean {
        return runSafe {
            if (isReady(player, stopSprinting, cancelInput)) {
                pendingActions.remove(owner)
                if (stopSprinting) {
                    if (holdSprintUntilTickEnd) {
                        tickHoldSprintOwners.add(owner)
                    }
                    stopClientSprinting(player)
                }
                action()
                true
            } else {
                pendingActions[owner] = PendingAction(
                    stopSprinting = stopSprinting,
                    cancelInput = cancelInput,
                    holdSprintUntilTickEnd = holdSprintUntilTickEnd,
                    action = action,
                )
                if (stopSprinting) {
                    stopClientSprinting(player)
                }
                false
            }
        } ?: false
    }

    /**
     * 在确认客户端与服务端同步状态均未疾跑后再执行 [action]。
     */
    fun runWithoutSprinting(
        owner: Any,
        holdUntilTickEnd: Boolean = true,
        action: NonNullContext.() -> Unit,
    ): Boolean {
        return runWhenReady(
            owner = owner,
            stopSprinting = true,
            cancelInput = false,
            holdSprintUntilTickEnd = holdUntilTickEnd,
            action = action,
        )
    }

    /**
     * 取消指定调用方尚未执行的延迟动作。
     */
    fun cancelPendingAction(owner: Any): Boolean {
        return pendingActions.remove(owner) != null
    }

    /**
     * 清除指定调用方的全部禁止疾跑锁、取消输入锁与延迟动作。
     */
    fun cancel(owner: Any) {
        stopSprintOwners.remove(owner)
        cancelInputOwners.remove(owner)
        tickHoldSprintOwners.remove(owner)
        pendingActions.remove(owner)
    }

    private fun isReady(player: LocalPlayer, stopSprinting: Boolean, cancelInput: Boolean): Boolean {
        if (stopSprinting && !isSprintStopped(player)) return false
        if (cancelInput && !isInputStopped(player)) return false
        return true
    }

    private fun stopClientSprinting(player: LocalPlayer? = mc.player) {
        if (player != null && player.isSprinting) {
            player.isSprinting = false
        }
    }

    private fun reset() {
        stopSprintOwners.clear()
        cancelInputOwners.clear()
        tickHoldSprintOwners.clear()
        pendingActions.clear()
    }

}
