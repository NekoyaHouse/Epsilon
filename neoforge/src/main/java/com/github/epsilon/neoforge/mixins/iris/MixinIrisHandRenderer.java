package com.github.epsilon.neoforge.mixins.iris;

import com.github.epsilon.graphics.shaders.HandOpacityShader;
import com.github.epsilon.managers.ShaderManager;
import com.github.epsilon.modules.impl.render.FreeCamera;
import com.github.epsilon.modules.impl.render.Shaders;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.irisshaders.iris.api.v0.IrisApi;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.pathways.HandRenderer", remap = false)
public abstract class MixinIrisHandRenderer {

    @Shadow
    private boolean renderingSolid;

    @ModifyExpressionValue(method = "canRender", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;isDetached()Z"))
    private boolean epsilon$isDetachedForHands(boolean detached) {
        return !FreeCamera.INSTANCE.shouldRenderHands(!detached);
    }

    @Inject(method = "canRender", at = @At("RETURN"), cancellable = true)
    private void epsilon$deferHandToOpacityPass(Camera camera, GameRenderer gameRenderer, CallbackInfoReturnable<Boolean> cir) {
        if (cir.getReturnValueZ() && IrisApi.getInstance().isShaderPackInUse() && HandOpacityShader.INSTANCE.isActive()) {
            HandOpacityShader.INSTANCE.markDeferredToVanillaHand();
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "isHandTranslucent", at = @At("HEAD"), cancellable = true)
    private void epsilon$allowFallbackHandSubmit(ItemStack itemStack, CallbackInfoReturnable<Boolean> cir) {
        if (HandOpacityShader.INSTANCE.isRenderingFallbackHand()) {
            cir.setReturnValue(!this.renderingSolid);
        }
    }

    @WrapOperation(
            method = {"renderSolid", "renderTranslucent"},
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;close()V",
                    ordinal = 0
            )
    )
    private void epsilon$renderHandOutlineBeforeFrameClose(FeatureRenderDispatcher.PreparedFrame frame, Operation<Void> original) {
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
