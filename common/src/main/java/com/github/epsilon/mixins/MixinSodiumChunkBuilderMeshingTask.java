package com.github.epsilon.mixins;

import com.github.epsilon.modules.impl.render.Xray;
import net.caffeinemc.mods.sodium.client.render.chunk.translucent_sorting.SortBehavior;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.compile.tasks.ChunkBuilderMeshingTask", remap = false)
public abstract class MixinSodiumChunkBuilderMeshingTask {

    @ModifyVariable(method = "<init>", at = @At("HEAD"), argsOnly = true)
    private static SortBehavior epsilon$xraySort(SortBehavior original) {
        var rules = Xray.INSTANCE.getRules();
        return rules != null && rules.getTranslucent() ? SortBehavior.STATIC : original;
    }

}
