package com.github.epsilon.fabric

import com.github.epsilon.EpsilonCommon
import com.github.epsilon.assets.i18n.LanguageReloadListener
import com.github.epsilon.assets.resources.ResourceLocationUtils
import com.github.epsilon.graphics.LuminRenderPipelines
import com.github.epsilon.graphics.text.minecraft.EpsilonFontMetrics
import com.github.epsilon.modules.impl.render.Xray
import net.fabricmc.fabric.api.resource.v1.ResourceLoader
import net.fabricmc.loader.api.FabricLoader
import net.irisshaders.iris.api.v0.IrisApi
import net.irisshaders.iris.api.v0.IrisProgram
import net.minecraft.server.packs.PackType

object EpsilonFabric {

    fun init() {
        if (FabricLoader.getInstance().isModLoaded("iris")) {
            val iris = IrisApi.getInstance()
            Xray.shaderPackInUse = iris::isShaderPackInUse
            EpsilonFontMetrics.shaderPackInUse = iris::isShaderPackInUse
            iris.assignPipeline(LuminRenderPipelines.TTF_FONT, IrisProgram.TEXTURED)
        }

        EpsilonCommon.init()

        ResourceLoader.get(PackType.CLIENT_RESOURCES).registerReloadListener(
            ResourceLocationUtils.getIdentifier("objects/reload_listener"),
            LanguageReloadListener(),
        )
    }

}
