package com.github.epsilon.modules.impl.movement.elytrafly

import com.github.epsilon.modules.impl.movement.elytraflylite.ElytraFlyLite
import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.*
import com.github.epsilon.kernel.jvm.runSafe
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.impl.DoubleSetting
import com.github.epsilon.settings.group
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import net.minecraft.world.phys.Vec3
import com.mojang.blaze3d.platform.InputConstants
import java.util.*

object ElytraFly : Module("Elytra Fly", Category.MOVEMENT, modulePriority = 1000) {

    enum class MotionMode { Void, Fireworks }

    private val sgControl = settingGroup("Flight Control")
    private val sgAxis = settingGroup("Axis Limit")
    private val sgArmor = settingGroup("Armor Flight")
    private val sgTakeoff = settingGroup("Takeoff")
    private val sgFireworks = settingGroup("Fireworks")

    var motionMode by enumSetting("Motion Mode", MotionMode.Void).group(sgControl)
    var motionAmount by doubleSetting("Motion Amount", 1.7, 0.0..20.0, 0.05).group(sgControl)
    val modeSwitchKey by keybindSetting("Switch Flight Mode Key", -1).group(sgControl)
    val rotateWhenVoid by boolSetting("Rotate When Void", true).group(sgControl)
    val fireworkRotationTicks by intSetting("Firework Rotation Ticks", 3, 1..10, 1).group(sgControl)
    val horizontalNoGravity by boolSetting("Horizontal No Gravity", true).group(sgControl)
    val pauseWhenAccelerate by boolSetting("Pause When Accelerate", true).group(sgControl)
    val floating by boolSetting("Floating", false).group(sgControl)
    val freezeWhenSetup by boolSetting("Freeze When Setup", false).group(sgControl)
    var autoFly by boolSetting("Auto Fly", false).group(sgControl)
    val autoFlyKey by keybindSetting("Auto Fly Key", -1).group(sgControl)
    val landAutoClose by boolSetting("Land Auto Close", false).group(sgControl)
    val autoFlyLandClose by boolSetting("Auto Fly Land Close", false).group(sgControl)
    val overridePullUp by boolSetting("Override Pull Up Angle", false).group(sgControl)
    val pullUpAngle by doubleSetting("Pull Up Angle", 45.0, 0.1..89.9, 0.1, { overridePullUp }).group(sgControl)
    val overrideDownward by boolSetting("Override Downward Angle", false).group(sgControl)
    val downwardAngle by doubleSetting("Downward Angle", 45.0, 0.1..89.9, 0.1, { overrideDownward }).group(sgControl)
    val overrideHorizontal by boolSetting("Override Horizontal Angle", false).group(sgControl)
    val horizontalAngle by doubleSetting("Horizontal Angle", 0.1, -89.9..89.9, 0.1, { overrideHorizontal }).group(sgControl)

    var autoRescale by boolSetting("Auto Rescale", false).group(sgAxis)
    var axisLimit by enumSetting("Axis Algorithm", AxisLimit.V1).group(sgAxis)
    val rescaleAmount by doubleSetting("Rescale Amount", 1.65, 0.0..20.0, 0.05).group(sgAxis)
    val rescaleThreshold by doubleSetting("Rescale Margin", 0.002, 0.0..0.1, 0.001).group(sgAxis)
    val bestClimbingSpeed by boolSetting("Best Climbing Speed", false).group(sgAxis)
    val pullUpOnly by boolSetting("Jump Only Pull Up", false).group(sgAxis)
    val limitUpward by boolSetting("Limit Upward Speed", false).group(sgAxis)
    val upwardLimit by doubleSetting("Upward Speed Limit", 5.0, 0.1..50.0, 0.1).group(sgAxis)
    val limitDownward by boolSetting("Limit Downward Speed", false).group(sgAxis)
    val downwardLimit by doubleSetting("Downward Speed Limit", 5.0, 0.1..50.0, 0.1).group(sgAxis)
    val continueFlyOnDisable by boolSetting("Continue Fly On Disable", true).group(sgArmor)
    val unbreakingPeriod by intSetting("Unbreaking Period", 16, 1..100, 1).group(sgArmor)
    val glideSyncTimeout by intSetting("Glide Sync Timeout", 40, 5..200, 1).group(sgArmor)
    val autoTakeoff by boolSetting("Auto Takeoff", true).group(sgTakeoff)
    val takeoffRetryTicks by intSetting("Takeoff Retry Ticks", 3, 0..20, 1).group(sgTakeoff)
    val holdJumpTakeoff by boolSetting("Hold Jump Takeoff", false).group(sgTakeoff)
    val holdJumpTicks by intSetting("Hold Jump Ticks", 10, 1..40, 1).group(sgTakeoff)
    val autoSwitchElytra by boolSetting("Auto Switch Elytra", true).group(sgTakeoff)
    val maintainElytra by boolSetting("Maintain Elytra", false).group(sgTakeoff)
    val minElytraDurability by intSetting("Min Elytra Durability", 10, 2..100, 1).group(sgTakeoff)
    val preferOffhandFireworks by boolSetting("Prefer Offhand Fireworks", true).group(sgFireworks)
    val fireworkOnFirstOff by boolSetting("Firework On First Takeoff", true).group(sgFireworks)

    /**
     * 启用后压制 AutoSprint 的 tick 数。
     */
    private const val SPRINT_SUPPRESS_TICKS = 3

    enum class SwapMode {
        Silent,
        InvSwitch,
    }

    private val modes: MutableMap<ElytraFlightModes, ElytraFlightMode> = EnumMap(ElytraFlightModes::class.java)

    var mode by enumSetting("Mode", ElytraFlightModes.Control, onChanged = ::onModeChanged)
    val swapMode by enumSetting("Swap Mode", SwapMode.InvSwitch)

    val armored by boolSetting("Armored", false)
    val unbreaking by boolSetting("Unbreaking", true)
    val noSprint by boolSetting(
        "No Sprint", true,
        { armored }
    )
    val useFireworks by boolSetting("Use Fireworks", true, { usesSlimefunControl })
    val boostDelay by intSetting(
        "Boost Delay", 20, 2..50, 1,
        { useFireworks }
    )

    private var activeModeType: ElytraFlightModes? = null
    private var sprintSuppressTicks = 0

    init {
        onEnable {
            ElytraFlyLite.isEnabled = false
            activeModeType = mode
            getActiveMode().onEnable()
            stopSprintOnce()
        }

        onDisable {
            sprintSuppressTicks = 0
            getMode(activeModeType).onDisable()
        }

        val slimefun = ControlElytraFlightMode(this)
        modes[ElytraFlightModes.Control] = slimefun
        modes[ElytraFlightModes.Rotation] = slimefun

        safeEventHandler<PlayerTickEvent.Pre> {
            if (sprintSuppressTicks > 0) {
                sprintSuppressTicks--
            }
            // Flight modes request managed rotations before RotationManager's Pre listener.
            getActiveMode().onPlayerTick()
        }

        safeEventHandler<TravelEvent> {
            getActiveMode().onTravel(it)
        }

        safeEventHandler<KeyboardInputEvent> {
            getActiveMode().onKeyboardInput(it)
        }

        safeEventHandler<FallFlyingEvent> {
            getActiveMode().onFallFlying(it)
        }

        safeEventHandler<FireworkRotationEvent> {
            getActiveMode().onFireworkUpdate(it)
        }

        safeEventHandler<FallFlyingMovementEvent>(EventPriority.LOWEST) { getActiveMode().onMovement(it) }
        safeEventHandler<PlayerTickEvent.Post> { getActiveMode().onPostTick() }
        safeEventHandler<SendPositionEvent>(EventPriority.LOWEST - 1) { getActiveMode().onSendPosition(it) }
        handler<PacketEvent.ReceiveMain> { getActiveMode().onPacket(it) }
        handler<GameLeftEvent> { getActiveMode().onWorldChanged() }
        handler<LevelUpdateEvent> { getActiveMode().onWorldChanged() }
        handler<RespawnEvent> { getActiveMode().onWorldChanged() }
        handler<PlayerTickEvent.Pre>(EventPriority.HIGHEST + 1, alwaysListening = true) {
            (modes[ElytraFlightModes.Control] as? ControlElytraFlightMode)?.finishCleanup()
        }
        handler<KeyPressEvent> { if (it.action == InputConstants.PRESS && mc.gui.screen() == null) handleFlightKey(it.getKey()) }
        handler<MousePressEvent> { if (it.action == InputConstants.PRESS && mc.gui.screen() == null) handleFlightKey(KeybindUtils.encodeMouseButton(it.button)) }


    }

    /**
     * 停止疾跑，并短暂压制 AutoSprint。
     */
    private fun stopSprintOnce() {
        runSafe {
            sprintSuppressTicks = SPRINT_SUPPRESS_TICKS
            player.isSprinting = false
            mc.options.keySprint.isDown = false
        }
    }

    /**
     * AutoSprint 是否应当暂停强制疾跑。
     */
    val isSprintSuppressed: Boolean
        get() = sprintSuppressTicks > 0

    override fun getInfo(): String {
        return translateComponent?.createChild("mode")?.createChild(mode.name.lowercase())?.getTranslatedName() ?: mode.toString()
    }

    /**
     * 当前是否处于穿甲飞行状态：滑翔靠「换上鞘翅触发一次再换回胸甲」维持，鞘翅并不在身上。
     * 渲染层据此隐藏滑翔姿态，AutoArmor 据此不再把鞘翅设为最高优先级。
     */
    val isArmorMode: Boolean
        get() = isEnabled && armored &&
                usesSlimefunControl

    val usesSlimefunControl: Boolean
        get() = mode == ElytraFlightModes.Control || mode == ElytraFlightModes.Rotation

    /** 26.3 元数据应用后调用；穿甲和防损事务以服务端滑翔重置确认推进。 */
    fun afterEntityData(entityId: Int) {
        getActiveMode().afterEntityData(entityId)
    }

    fun solveCombatDirection(velocity: Vec3, aimWithSpear: Boolean): Rotation =
        (getMode(ElytraFlightModes.Control) as ControlElytraFlightMode).solveDirection(velocity, aimWithSpear)

    private fun handleFlightKey(key: Int) {
        if (key == -1) return
        if (key == modeSwitchKey) mode = if (mode == ElytraFlightModes.Control) ElytraFlightModes.Rotation else ElytraFlightModes.Control
        if (key == autoFlyKey) autoFly = !autoFly
    }

    fun getActiveMode(): ElytraFlightMode {
        return getMode(mode)
    }

    private fun getMode(mode: ElytraFlightModes?): ElytraFlightMode {
        return modes[mode] ?: modes[ElytraFlightModes.Control]!!
    }

    private fun onModeChanged(newMode: ElytraFlightModes) {
        if (!isEnabled) {
            activeModeType = newMode
            return
        }

        if (getMode(activeModeType) === getMode(newMode)) {
            activeModeType = newMode
            return
        }

        getMode(activeModeType).onDisable()
        activeModeType = newMode
        getActiveMode().onEnable()
    }

}
