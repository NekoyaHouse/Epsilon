package com.github.epsilon.modules.impl.combat

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.*
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.group
import net.minecraft.world.entity.EntityTypes
import java.awt.Color

object CrystalAura : Module("Crystal Aura", Category.COMBAT) {

    private enum class SwitcMode {
        Normal,
        Silent,
        None,
    }

    private enum class SupportMode {
        Disabled,
        Accurate,
        Fast,
    }

    private enum class PauseMode {
        Both,
        Place,
        Break,
        None;

        fun matches(process: PauseMode): Boolean = this == process || this == Both
    }

    private enum class RenderMode {
        Normal,
        Smooth,
        Fading,
        Gradient,
        None,
    }

    private enum class ShapeMode {
        Lines,
        Sides,
        Both;

        fun lines(): Boolean = this == Lines || this == Both

        fun sides(): Boolean = this == Sides || this == Both
    }

    private val sgGeneral = settingGroup("General")
    private val sgSwitch = settingGroup("Switch")
    private val sgPlace = settingGroup("Place")
    private val sgFacePlace = settingGroup("Face Place")
    private val sgBreak = settingGroup("Break")
    private val sgPause = settingGroup("Pause")
    private val sgRender = settingGroup("Render")

    // General
    private val targetRange by doubleSetting("Target Range", 10.0, 0.0..16.0, 0.1).group(sgGeneral)
    private val predictMovement by boolSetting("Predict Movement", false).group(sgGeneral)
    private val minDamage by doubleSetting("Min Damage", 6.0, 0.0..36.0, 0.1).group(sgGeneral)
    private val maxDamage by doubleSetting("Max Damage", 6.0, 0.0..36.0, 0.1).group(sgGeneral)
    private val antiSuicide by boolSetting("Anti Suicide", true).group(sgGeneral)
    private val ignoreNakeds by boolSetting("Ignore Nakeds", false).group(sgGeneral)
    private val rotate by boolSetting("Rotate", true).group(sgGeneral)
    private val entities by entityTypeListSetting(
        "Entities",
        listOf(EntityTypes.PLAYER, EntityTypes.WARDEN, EntityTypes.WITHER),
    ).group(sgGeneral)

    // Switch
    private val autoSwitch by enumSetting("Auto Switch", SwitcMode.Normal).group(sgSwitch)
    private val switchDelay by intSetting(
        "Switch Delay",
        0,
        0..20,
        1,
    ).group(sgSwitch)
    private val noGapSwitch by boolSetting(
        "No Gap Switch",
        true,
        { autoSwitch == SwitcMode.Normal },
    ).group(sgSwitch)
    private val noBowSwitch by boolSetting("No Bow Switch", true).group(sgSwitch)
    private val antiWeakness by boolSetting("Anti Weakness", true).group(sgSwitch)

    // Place
    private val doPlace by boolSetting("Place", true).group(sgPlace)
    val placeDelay by intSetting("Place Delay", 0, 0..20, 1).group(sgPlace)
    private val placeRange by doubleSetting("Place Range", 4.5, 0.0..6.0, 0.1).group(sgPlace)
    private val placeWallsRange by doubleSetting("Walls Range", 4.5, 0.0..6.0, 0.1).group(sgPlace)
    private val placement112 by boolSetting("1.12 Placement", false).group(sgPlace)
    private val support by enumSetting("Support", SupportMode.Disabled).group(sgPlace)
    private val supportDelay by intSetting(
        "Support Delay",
        1,
        0..20,
        1,
        { support != SupportMode.Disabled },
    ).group(sgPlace)

    // Face Place
    private val facePlace by boolSetting("Face Place", true).group(sgFacePlace)
    private val facePlaceHealth by doubleSetting(
        "Face Place Health",
        8.0,
        1.0..36.0,
        0.5,
        { facePlace },
    ).group(sgFacePlace)
    private val facePlaceDurability by doubleSetting(
        "Face Place Durability",
        2.0,
        1.0..100.0,
        1.0,
        { facePlace },
    ).group(sgFacePlace)
    private val facePlaceArmor by boolSetting(
        "Face Place Missing Armor",
        false,
        { facePlace },
    ).group(sgFacePlace)
    private val forceFacePlace by keybindSetting("Force Face Place", KeybindUtils.NONE).group(sgFacePlace)

    // Break
    private val doBreak by boolSetting("Break", true).group(sgBreak)
    private val breakDelay by intSetting("Break Delay", 0, 0..20, 1).group(sgBreak)
    private val smartDelay by boolSetting("Smart Delay", false).group(sgBreak)
    private val breakRange by doubleSetting("Break Range", 4.5, 0.0..6.0, 0.1).group(sgBreak)
    private val breakWallsRange by doubleSetting("Walls Range", 4.5, 0.0..6.0, 0.1).group(sgBreak)
    private val onlyBreakOwn by boolSetting("Only Own", false).group(sgBreak)
    private val breakAttempts by intSetting("Break Attempts", 2, 1..5, 1).group(sgBreak)
    private val ticksExisted by intSetting("Ticks Existed", 0, 0..100, 1).group(sgBreak)
    private val attackFrequency by intSetting("Attack Frequency", 25, 1..30, 1).group(sgBreak)
    private val fastBreak by boolSetting("Fast Break", true).group(sgBreak)

    // Pause
    private val pauseOnUse by enumSetting("Pause On Use", PauseMode.Place).group(sgPause)
    private val pauseOnMine by enumSetting("Pause On Mine", PauseMode.None).group(sgPause)
    private val pauseOnLag by boolSetting("Pause On Lag", true).group(sgPause)
    private val pauseModules by stringListSetting("Pause Modules", emptyList()).group(sgPause)
    private val pauseHealth by doubleSetting("Pause Health", 5.0, 0.0..36.0, 0.5).group(sgPause)

    // Render
    private val swingMode by enumSetting("Swing Mode", SwingMode.Both).group(sgRender)
    private val renderMode by enumSetting("Render Mode", RenderMode.Normal).group(sgRender)
    private val renderPlace by boolSetting(
        "Render Place",
        true,
        { renderMode == RenderMode.Normal },
    ).group(sgRender)
    private val placeRenderTime by intSetting(
        "Place Time",
        10,
        0..20,
        1,
        { renderMode == RenderMode.Normal && renderPlace },
    ).group(sgRender)
    private val renderBreak by boolSetting(
        "Render Break",
        false,
        { renderMode == RenderMode.Normal },
    ).group(sgRender)
    private val breakRenderTime by intSetting(
        "Break Time",
        13,
        0..20,
        1,
        { renderMode == RenderMode.Normal && renderBreak },
    ).group(sgRender)
    private val smoothness by intSetting(
        "Smoothness",
        10,
        0..20,
        1,
        { renderMode == RenderMode.Smooth },
    ).group(sgRender)
    private val height by doubleSetting(
        "Height",
        0.7,
        0.0..1.0,
        0.05,
        { renderMode == RenderMode.Gradient },
    ).group(sgRender)
    private val renderTime by intSetting(
        "Render Time",
        10,
        0..20,
        1,
        { renderMode == RenderMode.Smooth || renderMode == RenderMode.Fading },
    ).group(sgRender)
    private val shapeMode by enumSetting(
        "Shape Mode",
        ShapeMode.Both,
        { renderMode != RenderMode.None },
    ).group(sgRender)
    private val sideColor by colorSetting(
        "Side Color",
        Color(255, 255, 255, 45),
        visible = { shapeMode.sides() && renderMode != RenderMode.None },
    ).group(sgRender)
    private val lineColor by colorSetting(
        "Line Color",
        Color.WHITE,
        visible = { shapeMode.lines() && renderMode != RenderMode.None },
    ).group(sgRender)
    private val renderDamageText by boolSetting(
        "Damage",
        true,
        { renderMode != RenderMode.None },
    ).group(sgRender)
    private val damageColor by colorSetting(
        "Damage Color",
        Color.WHITE,
        visible = { renderMode != RenderMode.None && renderDamageText },
    ).group(sgRender)
    private val damageTextScale by doubleSetting(
        "Damage Scale",
        1.25,
        1.0..4.0,
        0.05,
        { renderMode != RenderMode.None && renderDamageText },
    ).group(sgRender)

    init {
        onEnable {

        }

        onDisable {

        }

        safeEventHandler<ClientTickEvent.Pre>(EventPriority.HIGH) {
        }

        safeEventHandler<ClientEntityEvent.Added> {

        }

        safeEventHandler<ClientEntityEvent.Removed> {

        }

        safeEventHandler<PacketEvent.Send> {

        }

        safeEventHandler<Render2DEvent.Level> {

        }

        safeEventHandler<Render3DEvent> {

        }
    }

}
