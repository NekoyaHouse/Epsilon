package com.github.epsilon.graphics.render3d

import com.github.epsilon.assets.resources.ResourceLocationUtils
import com.github.epsilon.graphics.LuminBindGroupLayouts
import com.github.epsilon.interfaces.LineSmoothPipelineAccessor
import com.mojang.blaze3d.vertex.DefaultVertexFormat
import com.mojang.renderpearl.api.pipeline.*
import java.util.*

object Render3DPipelines {

    private val MESH_BIND_GROUP: BindGroupLayout = BindGroupLayout.builder()
        .withUniform("MeshData", UniformType.UNIFORM_BUFFER)
        .build()

    private val TEXTURE_BIND_GROUP: BindGroupLayout = BindGroupLayout.builder()
        .withUniform("u_Texture", UniformType.COMBINED_IMAGE_SAMPLER)
        .build()

    private val MESH_UNIFORMS: RenderPipeline.Snippet = RenderPipeline.builder()
        .withBindGroupLayout(MESH_BIND_GROUP)
        .buildSnippet()

    private val POS_COLOR_SHADER = ResourceLocationUtils.getIdentifier("world_pos_color")
    private val POS_TEX_COLOR_SHADER = ResourceLocationUtils.getIdentifier("world_pos_tex_color")
    private val BLUR_3D_BOX_SHADER = ResourceLocationUtils.getIdentifier("blur_3d_box")

    val WORLD_COLORED: RenderPipeline = RenderPipeline.builder(MESH_UNIFORMS)
        .withLocation(ResourceLocationUtils.getIdentifier("pipeline/world_colored"))
        .withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
        .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
        .withVertexShader(POS_COLOR_SHADER)
        .withFragmentShader(POS_COLOR_SHADER)
        .withDepthStencilState(Optional.empty())
        .withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT))
        .withCull(false)
        .build()

    val WORLD_COLORED_LINES: RenderPipeline = RenderPipeline.builder(MESH_UNIFORMS)
        .withLocation(ResourceLocationUtils.getIdentifier("pipeline/world_colored_lines"))
        .withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
        .withPrimitiveTopology(PrimitiveTopology.DEBUG_LINES)
        .withVertexShader(POS_COLOR_SHADER)
        .withFragmentShader(POS_COLOR_SHADER)
        .withDepthStencilState(Optional.empty())
        .withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT))
        .withCull(false)
        .build()
        .withLineSmooth()

    val WORLD_COLORED_DEPTH: RenderPipeline = RenderPipeline.builder(MESH_UNIFORMS)
        .withLocation(ResourceLocationUtils.getIdentifier("pipeline/world_colored_depth"))
        .withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
        .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
        .withVertexShader(POS_COLOR_SHADER)
        .withFragmentShader(POS_COLOR_SHADER)
        .withDepthStencilState(DepthStencilState(DepthStencilState.DEFAULT.depthTest(), false))
        .withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT))
        .withCull(false)
        .build()

    val WORLD_COLORED_LINES_DEPTH: RenderPipeline = RenderPipeline.builder(MESH_UNIFORMS)
        .withLocation(ResourceLocationUtils.getIdentifier("pipeline/world_colored_lines_depth"))
        .withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
        .withPrimitiveTopology(PrimitiveTopology.DEBUG_LINES)
        .withVertexShader(POS_COLOR_SHADER)
        .withFragmentShader(POS_COLOR_SHADER)
        .withDepthStencilState(DepthStencilState(DepthStencilState.DEFAULT.depthTest(), false))
        .withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT))
        .withCull(false)
        .build()
        .withLineSmooth()

    val WORLD_COLORED_LINES_ADDITIVE_DEPTH: RenderPipeline = RenderPipeline.builder(MESH_UNIFORMS)
        .withLocation(ResourceLocationUtils.getIdentifier("pipeline/world_colored_lines_additive_depth"))
        .withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
        .withPrimitiveTopology(PrimitiveTopology.DEBUG_LINES)
        .withVertexShader(POS_COLOR_SHADER)
        .withFragmentShader(POS_COLOR_SHADER)
        .withDepthStencilState(DepthStencilState(DepthStencilState.DEFAULT.depthTest(), false))
        .withColorTargetState(ColorTargetState(BlendFunction.LIGHTNING))
        .withCull(false)
        .build()
        .withLineSmooth()

    val WORLD_TEXTURED: RenderPipeline = RenderPipeline.builder(MESH_UNIFORMS)
        .withLocation(ResourceLocationUtils.getIdentifier("pipeline/world_textured"))
        .withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
        .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
        .withVertexShader(POS_TEX_COLOR_SHADER)
        .withFragmentShader(POS_TEX_COLOR_SHADER)
        .withBindGroupLayout(TEXTURE_BIND_GROUP)
        .withDepthStencilState(Optional.empty())
        .withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT))
        .withCull(false)
        .build()

    val WORLD_TEXTURED_DEPTH: RenderPipeline = RenderPipeline.builder(MESH_UNIFORMS)
        .withLocation(ResourceLocationUtils.getIdentifier("pipeline/world_textured_depth"))
        .withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
        .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
        .withVertexShader(POS_TEX_COLOR_SHADER)
        .withFragmentShader(POS_TEX_COLOR_SHADER)
        .withBindGroupLayout(TEXTURE_BIND_GROUP)
        .withDepthStencilState(DepthStencilState(DepthStencilState.DEFAULT.depthTest(), false))
        .withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT))
        .withCull(false)
        .build()

    val WORLD_TEXTURED_ADDITIVE: RenderPipeline = RenderPipeline.builder(MESH_UNIFORMS)
        .withLocation(ResourceLocationUtils.getIdentifier("pipeline/world_textured_additive"))
        .withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
        .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
        .withVertexShader(POS_TEX_COLOR_SHADER)
        .withFragmentShader(POS_TEX_COLOR_SHADER)
        .withBindGroupLayout(TEXTURE_BIND_GROUP)
        .withDepthStencilState(Optional.empty())
        .withColorTargetState(ColorTargetState(BlendFunction.LIGHTNING))
        .withCull(false)
        .build()

    val WORLD_TEXTURED_ADDITIVE_DEPTH: RenderPipeline = RenderPipeline.builder(MESH_UNIFORMS)
        .withLocation(ResourceLocationUtils.getIdentifier("pipeline/world_textured_additive_depth"))
        .withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
        .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
        .withVertexShader(POS_TEX_COLOR_SHADER)
        .withFragmentShader(POS_TEX_COLOR_SHADER)
        .withBindGroupLayout(TEXTURE_BIND_GROUP)
        .withDepthStencilState(DepthStencilState(DepthStencilState.DEFAULT.depthTest(), false))
        .withColorTargetState(ColorTargetState(BlendFunction.LIGHTNING))
        .withCull(false)
        .build()

    val WORLD_BLUR_BOX: RenderPipeline = RenderPipeline.builder(MESH_UNIFORMS)
        .withLocation(ResourceLocationUtils.getIdentifier("pipeline/blur_3d_box"))
        .withVertexBinding(0, DefaultVertexFormat.POSITION)
        .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
        .withVertexShader(BLUR_3D_BOX_SHADER)
        .withFragmentShader(BLUR_3D_BOX_SHADER)
        .withBindGroupLayout(LuminBindGroupLayouts.BOX_BLUR)
        .withBindGroupLayout(LuminBindGroupLayouts.INPUT_SAMPLER)
        .withDepthStencilState(Optional.empty())
        .withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT))
        .withCull(false)
        .build()

    private fun RenderPipeline.withLineSmooth(): RenderPipeline {
        (this as LineSmoothPipelineAccessor).setLineSmooth(true)
        return this
    }

}
