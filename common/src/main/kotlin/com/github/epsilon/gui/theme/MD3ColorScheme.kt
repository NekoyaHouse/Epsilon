package com.github.epsilon.gui.theme

import com.github.epsilon.gui.theme.ThemeRole.*
import com.github.epsilon.modules.impl.ClientSetting.ThemeMode
import com.github.epsilon.modules.impl.ClientSetting.ThemePreset
import com.materialkolor.dynamiccolor.ColorSpec.SpecVersion
import com.materialkolor.dynamiccolor.DynamicScheme
import com.materialkolor.hct.Hct
import com.materialkolor.palettes.TonalPalette
import com.materialkolor.scheme.*
import java.awt.Color
import java.util.*

/** 按 [M3 颜色角色](https://m3.material.io/styles/color/roles) 生成色板，预览和应用都使用同一组角色。 */
internal class MD3ColorScheme private constructor(
    val preset: ThemePreset,
    val mode: ThemeMode,
    private val defaults: RoleColors,
    val overrides: RoleColors = emptyMap(),
) {
    operator fun get(role: ThemeRole): Color =
        if (role == WINDOW_SURFACE) window else overrides[role] ?: defaults.getValue(role)

    // 拖动取色时复用 HCT 色板。窗口默认跟随表面色，也可以单独调整。
    fun withOverrides(colors: RoleColors): MD3ColorScheme {
        if (overrides == colors) return this
        return MD3ColorScheme(preset, mode, defaults, colors)
    }

    val window: Color = overrides[WINDOW_SURFACE] ?: this[SURFACE].let {
        Color(it.red, it.green, it.blue, if (mode == ThemeMode.Dark) 238 else 242)
    }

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
            val dark = mode == ThemeMode.Dark
            val colors = EnumMap<ThemeRole, Color>(ThemeRole::class.java)
            fun accent(
                palette: TonalPalette,
                main: ThemeRole,
                on: ThemeRole,
                container: ThemeRole,
                content: ThemeRole
            ) {
                colors[main] = Color(palette.tone(if (dark) 80 else 40))
                colors[on] = Color(palette.tone(if (dark) 20 else 100))
                colors[container] = Color(palette.tone(if (dark) 30 else 90))
                colors[content] = Color(palette.tone(if (dark) 90 else 10))
            }
            accent(scheme.primaryPalette, PRIMARY, ON_PRIMARY, PRIMARY_CONTAINER, ON_PRIMARY_CONTAINER)
            accent(scheme.secondaryPalette, SECONDARY, ON_SECONDARY, SECONDARY_CONTAINER, ON_SECONDARY_CONTAINER)
            accent(scheme.tertiaryPalette, TERTIARY, ON_TERTIARY, TERTIARY_CONTAINER, ON_TERTIARY_CONTAINER)
            accent(scheme.errorPalette, ERROR, ON_ERROR, ERROR_CONTAINER, ON_ERROR_CONTAINER)
            colors[SURFACE] = Color(scheme.surface)
            colors[SURFACE_DIM] = Color(scheme.surfaceDim)
            colors[SURFACE_BRIGHT] = Color(scheme.surfaceBright)
            colors[SURFACE_CONTAINER_LOWEST] = Color(scheme.surfaceContainerLowest)
            colors[SURFACE_CONTAINER_LOW] = Color(scheme.surfaceContainerLow)
            colors[SURFACE_CONTAINER] = Color(scheme.surfaceContainer)
            colors[SURFACE_CONTAINER_HIGH] = Color(scheme.surfaceContainerHigh)
            colors[SURFACE_CONTAINER_HIGHEST] = Color(scheme.surfaceContainerHighest)
            colors[ON_SURFACE] = Color(scheme.onSurface)
            colors[ON_SURFACE_VARIANT] = Color(scheme.onSurfaceVariant)
            colors[INVERSE_SURFACE] = Color(scheme.inverseSurface)
            colors[INVERSE_ON_SURFACE] = Color(scheme.inverseOnSurface)
            colors[OUTLINE] = Color(scheme.outline)
            colors[OUTLINE_VARIANT] = Color(scheme.outlineVariant)
            colors[SCRIM] = Color(scheme.scrim)
            colors[SHADOW] = Color(0, 0, 0, if (dark) 96 else 80)
            colors[TEXT_MUTED] = Color(scheme.neutralVariantPalette.tone(if (dark) 72 else 36))
            colors[SUCCESS] = Color(successPalette.tone(if (dark) 80 else 40))
            return MD3ColorScheme(preset, mode, colors)
        }
    }
}
