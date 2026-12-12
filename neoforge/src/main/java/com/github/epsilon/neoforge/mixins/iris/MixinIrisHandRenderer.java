package com.github.epsilon.neoforge.mixins.iris;

import com.github.epsilon.graphics.shaders.HandOpacityShader;
import com.github.epsilon.managers.ShaderManager;
import com.github.epsilon.modules.impl.render.Shaders;
import com.github.epsilon.modules.impl.render.deltaforce.DeltaForceMelee;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import static com.github.epsilon.kernel.MinecraftWrapper.mc;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.pathways.HandRenderer", remap = false)
public abstract class MixinIrisHandRenderer {

    @ModifyExpressionValue(
            method = "setupGlState",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/OptionInstance;get()Ljava/lang/Object;"),
            remap = true,
            require = 0
    )
    private Object epsilon$cancelIrisHandBobForDeltaForce(Object original) {
        return original instanceof Boolean && DeltaForceMelee.INSTANCE.shouldCancelHandBobbing() ? Boolean.FALSE : original;
    }

    @Inject(method = {"renderSolid", "renderTranslucent"}, at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/pipeline/RenderTarget;getColorTextureView()Lcom/mojang/renderpearl/api/textures/GpuTextureView;"), remap = true)
    private void epsilon$captureHandBackground(CallbackInfo ci) {
        HandOpacityShader.INSTANCE.captureBackground(mc.gameRenderer.mainRenderTarget());
    }

    /**
     * Iris 的手部渲染同样在 `renderAllFeatures` 之后才关闭帧，而 Frame 关闭紧跟在 RenderPass 之后。
     * 描边需要独立 RenderPass，必须在原版 RenderPass 关闭后、帧关闭前执行，否则会触发
     * “Close the existing render pass before creating a new one!”。
     */
    @WrapOperation(method = {"renderSolid", "renderTranslucent"}, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;close()V", ordinal = 0), remap = true)
    private void epsilon$renderOutlineBeforeFrameClose(FeatureRenderDispatcher.PreparedFrame frame, Operation<Void> original) {
        HandOpacityShader.INSTANCE.render(mc.gameRenderer.mainRenderTarget());
        Shaders shaders = Shaders.INSTANCE;
        if (shaders.isEnabled() && shaders.getHands()) {
            try {
                ShaderManager.INSTANCE.renderHandOutline(frame);
            } finally {
                ShaderManager.INSTANCE.endHandOutlineCapture();
            }
        }
        original.call(frame);
    }

}
