package com.github.epsilon.graphics

import com.github.epsilon.assets.resources.ResourceLocationUtils
import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.vertex.DefaultVertexFormat
import com.mojang.renderpearl.api.pipeline.BlendFunction
import com.mojang.renderpearl.api.pipeline.ColorTargetState
import com.mojang.renderpearl.api.pipeline.DepthStencilState
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology
import net.minecraft.client.gui.GuiPipeline
import net.minecraft.client.renderer.BindGroupLayouts
import net.minecraft.client.renderer.pipeline.RenderPipelines
import java.util.*

object LuminRenderPipelines {

    val POST_PROCESSING_SNIPPET: RenderPipeline.Snippet = RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
        .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
        .withCull(false)
        .buildSnippet()

    // Minecraft TextRenderable supplies its own vertex format and GUI depth state.
    val TTF_FONT: RenderPipeline = RenderPipeline.builder()
        .withLocation(ResourceLocationUtils.getIdentifier("pipelines/ttf_font"))
        .withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
        .withVertexShader(ResourceLocationUtils.getIdentifier("ui_instance"))
        .withFragmentShader(ResourceLocationUtils.getIdentifier("ui_instance"))
        .withShaderDefine("VANILLA_GLYPH")
        .withCull(false)
        .withBindGroupLayout(BindGroupLayouts.GLOBALS)
        .withBindGroupLayout(BindGroupLayouts.PROJECTION)
        .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
        .withBindGroupLayout(BindGroupLayouts.SAMPLER0)
        .withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT))
        .withDepthStencilState(Optional.empty<DepthStencilState>())
        .withPrimitiveTopology(PrimitiveTopology.QUADS)
        .build()

    val TTF_FONT_GUI: GuiPipeline = GuiPipeline.of { TTF_FONT }
}
