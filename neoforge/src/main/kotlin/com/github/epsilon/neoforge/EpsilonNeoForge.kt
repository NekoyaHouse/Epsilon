package com.github.epsilon.neoforge

import com.github.epsilon.EpsilonCommon
import com.github.epsilon.graphics.LuminRenderPipelines
import com.github.epsilon.graphics.text.minecraft.EpsilonFontMetrics
import com.github.epsilon.modules.impl.render.Xray
import net.irisshaders.iris.api.v0.IrisApi
import net.irisshaders.iris.api.v0.IrisProgram
import net.neoforged.fml.ModList

object EpsilonNeoForge {

    fun init() {
        if (ModList.get().isLoaded("iris")) {
            val iris = IrisApi.getInstance()
            Xray.shaderPackInUse = iris::isShaderPackInUse
            EpsilonFontMetrics.shaderPackInUse = iris::isShaderPackInUse
            iris.assignPipeline(LuminRenderPipelines.TTF_FONT, IrisProgram.TEXTURED)
        }

        EpsilonCommon.init()
    }

}
