package com.github.epsilon.mixins;

import com.github.epsilon.modules.impl.combat.speedmine.SpeedMine;
import com.github.epsilon.modules.impl.render.NoRender;
import com.github.epsilon.modules.impl.render.Xray;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockBehaviour.BlockStateBase.class)
public abstract class MixinBlockState {

    @Unique
    private static boolean epsilon$isClientLevel(BlockGetter level) {
        var minecraft = Minecraft.getInstance();
        return minecraft != null && minecraft.level != null && level == minecraft.level;
    }

    @Inject(method = "getCollisionShape(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/phys/shapes/VoxelShape;", at = @At("HEAD"), cancellable = true)
    private void epsilon$minedCollision(BlockGetter level, BlockPos pos, CallbackInfoReturnable<VoxelShape> cir) {
        if (epsilon$isClientLevel(level) && SpeedMine.INSTANCE.ignoreCollision(pos)) cir.setReturnValue(Shapes.empty());
    }

    @Inject(method = "getCollisionShape(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/phys/shapes/CollisionContext;)Lnet/minecraft/world/phys/shapes/VoxelShape;", at = @At("HEAD"), cancellable = true)
    private void epsilon$minedCollisionWithContext(BlockGetter level, BlockPos pos, CollisionContext context, CallbackInfoReturnable<VoxelShape> cir) {
        if (epsilon$isClientLevel(level) && SpeedMine.INSTANCE.ignoreCollision(pos)) cir.setReturnValue(Shapes.empty());
    }

    @Inject(method = "getShape(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/phys/shapes/CollisionContext;)Lnet/minecraft/world/phys/shapes/VoxelShape;", at = @At("HEAD"), cancellable = true)
    private void epsilon$minedOutline(BlockGetter level, BlockPos pos, CollisionContext context, CallbackInfoReturnable<VoxelShape> cir) {
        if (epsilon$isClientLevel(level) && SpeedMine.INSTANCE.ignoreOutline(pos)) cir.setReturnValue(Shapes.empty());
    }

    @Inject(method = "getOffset", at = @At("HEAD"), cancellable = true)
    private void epsilon$constantOffset(CallbackInfoReturnable<Vec3> cir) {
        if (NoRender.INSTANCE.noTextureRotations()) cir.setReturnValue(Vec3.ZERO);
    }

    @Inject(method = "getShadeBrightness", at = @At("HEAD"), cancellable = true)
    private void epsilon$xrayBrightness(BlockGetter level, BlockPos pos, CallbackInfoReturnable<Float> cir) {
        if (level instanceof BlockAndTintGetter && Xray.INSTANCE.getRules() != null) {
            cir.setReturnValue(1.0F);
        }
    }

}
