package com.github.epsilon.mixins;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.SuggestionBox;
import net.minecraft.commands.suggestions.SuggestionContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(SuggestionBox.class)
public interface SuggestionBoxInvoker {

    @Invoker("<init>")
    static SuggestionBox create(CommandDispatcher<SuggestionContext> dispatcher) {
        throw new AssertionError();
    }

}
