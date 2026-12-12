package com.github.epsilon.mixins;

import com.github.epsilon.interfaces.EntityRenderStateAccessor;
import com.github.epsilon.modules.impl.render.deltaforce.DeltaForceMelee;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ItemInHandLayer.class)
public abstract class MixinItemInHandLayer<S extends ArmedEntityRenderState> {

    @WrapWithCondition(
            method = "submitArmWithItem",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/item/ItemStackRenderState;submit(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;III)V"
            )
    )
    private boolean epsilon$renderDeltaForceMelee(
            ItemStackRenderState instance,
            PoseStack poseStack,
            SubmitNodeCollector queue,
            int light,
            int overlay,
            int outlineColor,
            S entityState,
            ItemStackRenderState itemState,
            ItemStack stack,
            HumanoidArm arm,
            PoseStack outerPoseStack,
            SubmitNodeCollector outerQueue,
            int outerLight
    ) {
        if (!(entityState instanceof EntityRenderStateAccessor accessor)
                || !(accessor.epsilon$getEntity() instanceof AbstractClientPlayer player)) {
            return true;
        }

        DeltaForceMelee melee = DeltaForceMelee.INSTANCE;
        if (melee.shouldReplaceThirdPerson(player, stack)) {
            melee.renderThirdPerson(arm, poseStack, queue, light, outlineColor);
            return false;
        }
        return true;
    }
}
