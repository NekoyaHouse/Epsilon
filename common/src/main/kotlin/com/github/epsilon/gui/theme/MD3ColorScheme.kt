package com.github.epsilon.gui.theme

import com.github.epsilon.modules.impl.ClientSetting.ThemeMode
import com.github.epsilon.modules.impl.ClientSetting.ThemePreset
import com.materialkolor.dynamiccolor.ColorSpec.SpecVersion
import com.materialkolor.dynamiccolor.DynamicScheme
import com.materialkolor.hct.Hct
import com.materialkolor.palettes.TonalPalette
import com.materialkolor.scheme.*
import java.awt.Color

/**
 * 按 [Material 3 颜色角色](https://m3.material.io/styles/color/roles) 将 HCT 色板映射为明暗配色。
 * 每个预设只定义种子色和配色算法。生成后只保留不可变的 AWT 颜色，绘制时无需计算 HCT。
 */
internal class MD3ColorScheme private constructor(
    val preset: ThemePreset,
    val mode: ThemeMode,
    scheme: DynamicScheme,
) {
    private val dark = mode == ThemeMode.Dark

    /** 按 Compose Material 3 的标准色阶配对背景和内容，避免浅色模式沿用深色文字。 */
    class Accent(palette: TonalPalette, dark: Boolean) {
        val color = Color(palette.tone(if (dark) 80 else 40))
        val onColor = Color(palette.tone(if (dark) 20 else 100))
        val container = Color(palette.tone(if (dark) 30 else 90))
        val onContainer = Color(palette.tone(if (dark) 90 else 10))
    }

    val primary = Accent(scheme.primaryPalette, dark)
    val secondary = Accent(scheme.secondaryPalette, dark)
    val tertiary = Accent(scheme.tertiaryPalette, dark)
    val error = Accent(scheme.errorPalette, dark)

    val surface = Color(scheme.surface)
    val surfaceDim = Color(scheme.surfaceDim)
    val surfaceBright = Color(scheme.surfaceBright)
    val surfaceContainerLowest = Color(scheme.surfaceContainerLowest)
    val surfaceContainerLow = Color(scheme.surfaceContainerLow)
    val surfaceContainer = Color(scheme.surfaceContainer)
    val surfaceContainerHigh = Color(scheme.surfaceContainerHigh)
    val surfaceContainerHighest = Color(scheme.surfaceContainerHighest)
    val onSurface = Color(scheme.onSurface)
    val onSurfaceVariant = Color(scheme.onSurfaceVariant)
    val inverseSurface = Color(scheme.inverseSurface)
    val inverseOnSurface = Color(scheme.inverseOnSurface)
    val outline = Color(scheme.outline)
    val outlineVariant = Color(scheme.outlineVariant)
    val scrim = Color(scheme.scrim)

    // 游戏窗口保留少量透景。内部容器使用实色，避免叠加后改变文字和背景的对比度。
    val window = Color(surface.red, surface.green, surface.blue, if (dark) 238 else 242)
    val shadow = Color(0, 0, 0, if (dark) 96 else 80)
    val muted = Color(scheme.neutralVariantPalette.tone(if (dark) 72 else 36))
    val success = Color(successPalette.tone(if (dark) 80 else 40))

    companion object {
        private val successPalette = TonalPalette.fromInt(0xFF286A4C.toInt())

        fun create(preset: ThemePreset, mode: ThemeMode): MD3ColorScheme {
            // 固定经典 M3 的色板算法，避免依赖升级后预设色相随默认规范变化。
            fun palette(rgb: Int, factory: (Hct, Boolean, Double, SpecVersion) -> DynamicScheme) =
                factory(Hct.fromInt(rgb or 0xFF000000.toInt()), mode == ThemeMode.Dark, 0.0, SpecVersion.SPEC_2021)

            val scheme = when (preset) {
                ThemePreset.TonalSpot -> palette(0x6750A4, ::SchemeTonalSpot)
                ThemePreset.Neutral -> palette(0x6C4F75, ::SchemeNeutral)
                ThemePreset.Vibrant -> palette(0x7A2F9A, ::SchemeVibrant)
                ThemePreset.Expressive -> palette(0x64721F, ::SchemeExpressive)
                ThemePreset.Fidelity -> palette(0x00658A, ::SchemeFidelity)
                ThemePreset.Content -> palette(0x355F8D, ::SchemeContent)
                ThemePreset.Rainbow -> palette(0x5B5BD6, ::SchemeRainbow)
                ThemePreset.FruitSalad -> palette(0x008880, ::SchemeFruitSalad)
                ThemePreset.Monochrome -> palette(0x808080, ::SchemeMonochrome)

                ThemePreset.Sakura -> palette(0xCA6CA8, ::SchemeContent)
                ThemePreset.Ruby -> palette(0xC62049, ::SchemeVibrant)
                ThemePreset.Tangerine -> palette(0xF47721, ::SchemeVibrant)
                ThemePreset.Amber -> palette(0xEEAB00, ::SchemeFidelity)
                ThemePreset.Matcha -> palette(0x94A641, ::SchemeTonalSpot)
                ThemePreset.Jade -> palette(0x008B55, ::SchemeFidelity)
                ThemePreset.Mint -> palette(0x00AB9C, ::SchemeTonalSpot)
                ThemePreset.Glacier -> palette(0x16B6DD, ::SchemeVibrant)
                ThemePreset.Cobalt -> palette(0x2456EB, ::SchemeVibrant)
                ThemePreset.Wisteria -> palette(0x9856D8, ::SchemeFidelity)
                ThemePreset.Mocha -> palette(0x946B52, ::SchemeContent)
                ThemePreset.Slate -> palette(0x416477, ::SchemeNeutral)
            }
            return MD3ColorScheme(preset, mode, scheme)
        }
    }

}
