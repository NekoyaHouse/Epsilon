package com.github.epsilon.modules.impl.combat.crystalaura

import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.group
import java.awt.Color

object CrystalAura : Module("Crystal Aura", Category.COMBAT) {
    private enum class Sequential {
        None,
        Strict,
        Strong
    }

    private enum class Instant {
        Always,
        Strict,
        None
    }

    private enum class Weakness {
        None,
        Normal,
        Silent
    }

    private enum class Silent {
        Normal,
        Alternative
    }

    private enum class SwapMode {
        None,
        Normal,
        Silent
    }

    private val sgPlace = settingGroup("Place")
    private val sgBreak = settingGroup("Break")
    private val sgBasePlace = settingGroup("Base Place")
    private val sgFacePlace = settingGroup("Face Place")
    private val sgExtrapolation = settingGroup("Extrapolation")
    private val sgRender = settingGroup("Render")
    private val sgPause = settingGroup("Pause")
    private val sgTargeting = settingGroup("Targeting")
    private val sgMisc = settingGroup("Misc")

    private val place by boolSetting("Place", true).group(sgPlace)
    private val placeDelay by intSetting("Place Delay", 0, 0..1000, 1, { place }).group(sgPlace)
    private val placeRange by doubleSetting("Place Range", 4.0, 0.0..6.0, 0.1, { place }).group(sgPlace)
    private val placeWallRange by doubleSetting(
        "Place Wall Range",
        4.0,
        0.0..6.0,
        0.1,
        { place }).group(sgPlace)
    private val minPlaceDamage by doubleSetting(
        "Place Min Damage",
        6.0,
        0.1..20.1,
        0.1,
        { place }).group(sgPlace)
    private val maxPlaceSelfDamage by doubleSetting("Place Max Self Damage", 20.0, 0.0..20.0, 0.1, { place }).group(
        sgPlace
    )
    private val placeDamageRatio by doubleSetting("Place Damage Ratio", 1.8, 0.5..2.0, 0.1, { place }).group(sgPlace)
    private val sequential by enumSetting("Place Sequential", Sequential.Strong, { place }).group(sgPlace)
    private val requireUpperAir by boolSetting("Place 1.12", false, { place }).group(sgPlace)
    private val strictDirection by boolSetting("Place Strict Direction", false, { place }).group(sgPlace)
    private val lowerHitBox by boolSetting("Place Lower Hit Box", false, { place }).group(sgPlace)
    private val mineIgnore by boolSetting("Place Mine Ignore", false, { place }).group(sgPlace)
    private val alwaysIgnoreMining by boolSetting("Place Always", true, { place }).group(sgPlace)
    private val miningIgnoreThreshold by intSetting(
        "Place Threshold",
        1,
        1..5,
        1,
        { place }).group(sgPlace)
    private val placeSwingMode by enumSetting("Place Swing Mode", SwingMode.Both).group(sgPlace)

    private val breaking by boolSetting("Break", true).group(sgBreak)
    private val breakDelay by intSetting("Break Delay", 0, 0..1000, 1, { breaking }).group(sgBreak)
    private val attackFactor by intSetting("Break Factor", 1, 1..5, 1, { breaking }).group(sgBreak)
    private val breakRange by doubleSetting(
        "Break Range",
        4.0,
        0.0..6.0,
        0.1,
        { breaking }).group(sgBreak)
    private val breakWallRange by doubleSetting(
        "Break Wall Range",
        4.0,
        0.0..6.0,
        0.1,
        { breaking }).group(sgBreak)
    private val minBreakDamage by doubleSetting("Break Min Damage", 3.0, 0.1..20.0, 0.1, { breaking }).group(sgBreak)
    private val maxBreakSelfDamage by doubleSetting("Break Max Self Damage", 12.0, 0.0..20.0, 0.1, { breaking }).group(
        sgBreak
    )
    private val antiSuicide by boolSetting("Break Anti Suicide", false, { breaking }).group(sgBreak)
    private val instant by enumSetting("Break Instant", Instant.Always, { breaking }).group(sgBreak)
    private val await by boolSetting("Break Await", false, { breaking }).group(sgBreak)
    private val ticksExisted by intSetting(
        "Break Ticks Existed",
        1,
        0..40,
        1,
        { breaking }).group(sgBreak)
    private val weakness by enumSetting("Break Weakness", Weakness.Silent, { breaking }).group(sgBreak)
    private val breakSwingMode by enumSetting("Break Swing Mode", SwingMode.Both).group(sgBreak)

    private val basePlace by boolSetting("Base Place", true).group(sgBasePlace)
    private val basePlaceDelay by intSetting(
        "Base Place Delay",
        800,
        0..1000,
        1,
        { basePlace }).group(sgBasePlace)
    private val basePlaceAir by boolSetting("Base Place Air", false, { basePlace }).group(sgBasePlace)


    private val facePlace by boolSetting("Face Place", true).group(sgFacePlace)
    private val facePlaceHealth by doubleSetting("Face Place Health", 36.0, 0.0..36.0, 0.1, { facePlace }).group(
        sgFacePlace
    )
    private val facePlaceArmorThreshold by intSetting("Face Place Armor Threshold", 26, 0..100, 1, { facePlace }).group(
        sgFacePlace
    )
    private val facePlaceShieldBreaker by boolSetting("Face Place Shield Breaker", false, { facePlace }).group(
        sgFacePlace
    )
    private val damageSync by boolSetting(
        "Face Place Damage Sync",
        true,
        { facePlace }).group(sgFacePlace)

    private val prediction by boolSetting("Extrapolation", true).group(sgExtrapolation)
    private val predictionTicks by intSetting(
        "Extrapolation Ticks",
        3,
        1..8,
        1,
        { prediction }).group(sgExtrapolation)
    private val drawPrediction by boolSetting(
        "Extrapolation Draw",
        false,
        { prediction }).group(sgExtrapolation)

    private val render by boolSetting("Render", true).group(sgRender)
    private val fill by colorSetting("Render Fill", Color(148, 161, 244, 32), visible = { render }).group(sgRender)
    private val outline by colorSetting("Render Outline", Color(148, 161, 244, 255), visible = { render }).group(
        sgRender
    )
    private val lineWidth by doubleSetting(
        "Render Line Width",
        2.0,
        0.1..3.0,
        0.1,
        { render }).group(sgRender)
    private val renderDamage by boolSetting("Render Damage", false, { render }).group(sgRender)
    private val fade by boolSetting("Render Fade", true, { render }).group(sgRender)
    private val multiFade by boolSetting("Render Multi Fade", false, { render }).group(sgRender)
    private val fadeTime by doubleSetting(
        "Render Fade Time",
        0.5,
        0.1..1.5,
        0.1,
        { render }).group(sgRender)

    private val pauseMining by boolSetting("Pause Mining", false).group(sgPause)
    private val pauseEating by boolSetting("Pause Eating", true).group(sgPause)
    private val pauseMending by boolSetting("Pause Mending", false).group(sgPause)

    private val targetRange by doubleSetting(
        "Targeting Target Range",
        16.0,
        1.0..16.0,
        0.1
    ).group(sgTargeting)
    private val crystalRange by doubleSetting(
        "Targeting Crystal Range",
        6.0,
        0.1..12.0,
        0.1
    ).group(sgTargeting)
    private val antiFriendKill by boolSetting("Targeting Anti Friend Kill", false).group(sgTargeting)
    private val antiQuiver by boolSetting("Targeting Anti Quiver", true).group(sgTargeting)
    private val ignoreNakeds by boolSetting("Targeting Ignore Nakeds", false).group(sgTargeting)
    val assumeBestArmor by boolSetting("Targeting Assume Best Armor", true).group(sgTargeting)
    private val bosses by boolSetting("Targeting Bosses", false).group(sgTargeting)
    private var forceSuicide by boolSetting("Targeting Force Suicide", false).group(sgTargeting)
    private val forceSuicideNoArmor by boolSetting("Targeting No Armor", false).group(sgTargeting)
    private val assumeInvincibility by boolSetting(
        "Targeting Assume Invincibility",
        false
    ).group(sgTargeting)
    private val assumeSelfInvincibility by boolSetting("Targeting Self", true).group(sgTargeting)
    private val invincibilityTimeout by doubleSetting(
        "Targeting Timeout",
        1.8,
        0.0..4.0,
        0.1
    ).group(sgTargeting)

    private val autoSwap by enumSetting("Misc Auto Swap", SwapMode.Silent).group(sgMisc)
    private val silent by enumSetting("Misc Silent", Silent.Normal).group(sgMisc)
    private val swapBack by boolSetting("Misc Swap Back", true).group(sgMisc)
    private val strictTiming by boolSetting("Misc Strict Timing", false).group(sgMisc)
    private val swapDelay by doubleSetting("Misc Swap Delay", 0.0, 0.0..10.0, 0.1).group(sgMisc)
    private val swapPenalty by doubleSetting("Misc Swap Penalty", 0.0, 0.0..10.0, 0.1).group(sgMisc)
    private val multipoint by boolSetting("Misc Multipoint", true).group(sgMisc)

}
