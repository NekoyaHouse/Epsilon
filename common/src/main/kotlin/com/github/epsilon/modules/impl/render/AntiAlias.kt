package com.github.epsilon.modules.impl.render

import com.github.epsilon.events.api.handler
import com.github.epsilon.events.impl.AfterRender3DEvent
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.graphics.shaders.FXAAShader
import com.github.epsilon.graphics.shaders.OverlayAntiAlias
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module

object AntiAlias : Module("Anti Alias", Category.RENDER) {

    enum class Mode {
        FXAA,
        SSAA
    }

    enum class Samples(internal val scale: Int) {
        X4(2),
        X16(4)
    }

    private val mode by enumSetting("Mode", Mode.SSAA, onChanged = { newMode -> onModeChanged(newMode) })
    private val samples by enumSetting("Samples", Samples.X4, { mode == Mode.SSAA })

    init {
        onDisable {
            mc.execute {
                closeOffscreenTargets()
            }
        }

        handler<AfterRender3DEvent> {
            if (mode == Mode.FXAA) {
                FXAAShader.renderMainTarget()
            }
        }

        handler<GameLeftEvent> {
            mc.execute {
                closeOffscreenTargets()
            }
        }
    }

    fun render(needsDepth: Boolean = true, drawAction: Runnable) {
        if (isEnabled && mode == Mode.SSAA) {
            OverlayAntiAlias.render(samples.scale, needsDepth, drawAction)
        } else {
            drawAction.run()
        }
    }

    private fun onModeChanged(newMode: Mode) {
        mc.execute {
            if (newMode == Mode.SSAA) {
                FXAAShader.close()
            } else {
                OverlayAntiAlias.close()
            }
        }
    }

    private fun closeOffscreenTargets() {
        OverlayAntiAlias.close()
        FXAAShader.close()
    }

}
