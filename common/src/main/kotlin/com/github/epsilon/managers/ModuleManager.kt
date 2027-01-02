package com.github.epsilon.managers

import com.github.epsilon.assets.i18n.EpsilonTranslateComponent
import com.github.epsilon.events.api.AlwaysListening
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.impl.KeyPressEvent
import com.github.epsilon.events.impl.MousePressEvent
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.managers.sound.SoundKey
import com.github.epsilon.managers.sound.SoundManager
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.ClientSetting
import com.github.epsilon.modules.impl.combat.*
import com.github.epsilon.modules.impl.combat.elytracombat.ElytraMace
import com.github.epsilon.modules.impl.combat.elytracombat.ElytraSpear
import com.github.epsilon.modules.impl.combat.killaura.KillAura
import com.github.epsilon.modules.impl.combat.pearlcombat.PearlCatch
import com.github.epsilon.modules.impl.combat.pearlcombat.PearlChase
import com.github.epsilon.modules.impl.combat.pearlcombat.PearlIntercept
import com.github.epsilon.modules.impl.combat.pearlcombat.PearlStrike
import com.github.epsilon.modules.impl.combat.speedmine.SpeedMine
import com.github.epsilon.modules.impl.movement.*
import com.github.epsilon.modules.impl.movement.elytrafly.ElytraFly
import com.github.epsilon.modules.impl.player.*
import com.github.epsilon.modules.impl.player.notebot.Notebot
import com.github.epsilon.modules.impl.render.*
import com.github.epsilon.modules.impl.render.deltaforce.DeltaForceMelee
import com.mojang.blaze3d.platform.InputConstants

object ModuleManager : AlwaysListening {

    private val modules = ArrayList<Module>()

    init {
        handler<KeyPressEvent>(alwaysListening = true) { event ->
            if (mc.level == null || mc.gui.screen() != null || event.getKey() == InputConstants.UNKNOWN.value) return@handler

            val keyCode = event.getKey()
            val action = event.action

            if (ClientSetting.guiKeybind != KeybindUtils.NONE && keyCode == ClientSetting.guiKeybind && action == InputConstants.PRESS) {
                mc.gui.setScreen(ClientSetting.getGuiScreen())
            }

            dispatchKeyBind(keyCode, action)
        }
        handler<MousePressEvent>(alwaysListening = true) { event ->
            if (mc.level != null && mc.gui.screen() == null) {
                val keyCode = KeybindUtils.encodeMouseButton(event.button)
                if (ClientSetting.guiKeybind != KeybindUtils.NONE && keyCode == ClientSetting.guiKeybind && event.action == InputConstants.PRESS) {
                    mc.gui.setScreen(ClientSetting.getGuiScreen())
                }
                dispatchKeyBind(keyCode, event.action)
            }
        }
    }

    fun initModules() {
        addModule(ClientSetting)

        // Combat
        addModule(AimBot)
        addModule(AutoCrystal)
        addModule(AutoHitCrystal)
        addModule(ElytraMace)
        addModule(ElytraSpear)
        addModule(CrystalOptimizer)
        addModule(SelfTrap)
        addModule(AutoMend)
        addModule(AutoMine)
        addModule(AutoPot)
        addModule(AutoTotem)
        addModule(AutoWeapon)
        addModule(CrystalAura)
        addModule(Criticals)
        addModule(FeetTrap)
        addModule(KillAura)
        addModule(KeyPearl)
        addModule(LegitTotem)
        addModule(PearlCatch)
        addModule(PearlChase)
        addModule(PearlIntercept)
        addModule(PearlStrike)
        addModule(QuickShield)
        addModule(SafeAnchor)
        addModule(SafeCrystal)
        addModule(SilentAim)
        addModule(SpearLunge)
        addModule(SpeedMine)
        addModule(TriggerBot)
        addModule(WebAura)
        addModule(WindJump)

        // Player
        addModule(AntiAFK)
        addModule(AutoArmor)
        addModule(AutoFarm)
        addModule(AutoFirework)
        addModule(AutoKouZi)
        addModule(AutoBan)
        addModule(AutoReplenish)
        addModule(AutoTool)
        addModule(BedNuker)
        addModule(BreakCooldown)
        addModule(ChestAura)
        addModule(ChestSwap)
        addModule(Disabler)
        addModule(ElytraSwap)
        addModule(FakePlayer)
        addModule(GhostHand)
        addModule(InvManager)
        addModule(JumpCooldown)
        addModule(KeyFriend)
        addModule(MultiTask)
        addModule(NoRotate)
        addModule(Notebot)
        addModule(Notifier)
        addModule(PacketEat)
        addModule(PlayerAlarms)
        addModule(SoundFX)
        addModule(Stealer)
        addModule(Timer)
        addModule(UseCooldown)
        addModule(AutoQueue)

        // Movement
        addModule(Dolphin)
        addModule(AutoSprint)
        addModule(Eagle)
        addModule(ElytraFly)
        addModule(Flight)
        addModule(GUIMove)
        addModule(HoleSnap)
        addModule(JumpReset)
        addModule(KeepSprint)
        addModule(MovementFix)
        addModule(NoFall)
        addModule(NoSlowdown)
        addModule(ReverseStep)
        addModule(SafeWalk)
        addModule(Scaffold)
        addModule(Speed)
        addModule(Step)
        addModule(Stuck)
        addModule(TargetStrafe)
        addModule(Velocity)

        // Render
        addModule(Absorption)
        addModule(KillEffect)
        addModule(AntiAlias)
        addModule(AspectRatio)
        addModule(BetterChat)
        addModule(BetterScoreboard)
        addModule(BlockESP)
        addModule(BlockHighlight)
        addModule(BreakIndicators)
        addModule(BuffEffect)
        addModule(CameraClip)
        addModule(Chams)
        addModule(CrystalChams)
        addModule(CustomSky)
        addModule(DamageParticles)
        addModule(DeltaForceMelee)
        addModule(ESP2D)
        addModule(Filter)
        addModule(FreeCamera)
        addModule(Fullbright)
        addModule(GameAnimation)
        addModule(HandView)
        addModule(Hat)
        addModule(HitColor)
        addModule(HitParticles)
        addModule(HoleESP)
        addModule(ImpactFrames)
        addModule(ItemPhysics)
        addModule(ItemTags)
        addModule(JumpCircle)
        addModule(LogoutSpots)
        addModule(MotionBlur)
        addModule(NameTags)
        addModule(NoRender)
        addModule(Particles)
        addModule(PopChams)
        addModule(Shaders)
        addModule(Skeleton)
        addModule(SneakTweak)
        addModule(Tracers)
        addModule(Trajectories)
        addModule(WorldTweaks)
        addModule(Xray)
        addModule(Zoom)
    }

    private fun addModule(module: Module) {
        modules.add(module)
        module.initI18n(EpsilonTranslateComponent.create("modules", module.name.lowercase()))
    }

    fun getModules(): List<Module> {
        return modules
    }

    private fun dispatchKeyBind(keyCode: Int, action: Int) {
        if (keyCode == KeybindUtils.NONE) return

        val isPress = action == InputConstants.PRESS
        val isRelease = action == InputConstants.RELEASE

        val affectedModules = ArrayList<Module>()
        var hasEnabling = false

        for (module in modules) {
            if (module === ClientSetting || module.category == null || module.keyBind != keyCode) continue

            if (module.bindMode == Module.BindMode.Toggle && isPress) {
                if (!module.isEnabled) {
                    hasEnabling = true
                }
                affectedModules.add(module)
            } else if (module.bindMode == Module.BindMode.Hold) {
                if (isPress && !module.isEnabled) {
                    hasEnabling = true
                    affectedModules.add(module)
                } else if (isRelease && module.isEnabled) {
                    affectedModules.add(module)
                }
            }
        }

        for (module in affectedModules) {
            if (module.bindMode == Module.BindMode.Toggle) {
                module.toggle()
            } else if (module.bindMode == Module.BindMode.Hold) {
                if (isPress && !module.isEnabled) {
                    module.isEnabled = true
                } else if (isRelease && module.isEnabled) {
                    module.isEnabled = false
                }
            }
        }

        if (affectedModules.isNotEmpty() && ClientSetting.soundNotify) {
            if (hasEnabling) {
                SoundManager.playInUi(SoundKey.ENABLE)
            } else {
                SoundManager.playInUi(SoundKey.DISABLE)
            }
        }
    }

}
