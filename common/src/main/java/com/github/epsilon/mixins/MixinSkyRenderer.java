package com.github.epsilon.mixins;

import com.github.epsilon.graphics.shaders.CustomSkyShader;
import com.github.epsilon.modules.impl.render.CustomSky;
import com.mojang.renderpearl.api.commands.RenderPass;
import net.minecraft.client.renderer.SkyRenderer;
import net.minecraft.client.renderer.state.level.SkyRenderState;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(SkyRenderer.class)
public class MixinSkyRenderer {

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void renderReplacementSky(SkyRenderState state, RenderPass pass, Vector4f fogColor, CallbackInfo ci) {
        if (CustomSky.INSTANCE.isEnabled() && !CustomSky.INSTANCE.shouldOverlayVanillaSky()) {
            CustomSkyShader.INSTANCE.render(pass);
            ci.cancel();
        }
    }

    @Inject(method = "render", at = @At("RETURN"))
    private void renderOverlaySky(SkyRenderState state, RenderPass pass, Vector4f fogColor, CallbackInfo ci) {
        if (CustomSky.INSTANCE.isEnabled() && CustomSky.INSTANCE.shouldOverlayVanillaSky()) {
            CustomSkyShader.INSTANCE.render(pass);
        }
    }

}
