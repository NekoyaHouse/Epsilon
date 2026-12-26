package com.github.epsilon.mixins;

import com.github.epsilon.command.CommandHandler;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.gui.components.CommandSuggestions;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.commands.SuggestionBox;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(CommandSuggestions.class)
public abstract class MixinCommandSuggestions {

    @Shadow
    @Final
    private EditBox input;

    @Shadow
    @Final
    private boolean commandsOnly;

    @ModifyVariable(method = "updateCommandInfo", at = @At("STORE"), ordinal = 0)
    private boolean epsilon$recognizeClientCommandPrefix(boolean startsWithSlash) {
        if (startsWithSlash || this.commandsOnly) {
            return startsWithSlash;
        }
        return CommandHandler.INSTANCE.isClientCommand(this.input.getValue());
    }

    @WrapOperation(
            method = {"updateCommandInfo", "fillNodeUsage"},
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/multiplayer/ClientPacketListener;commandSuggestions()Lnet/minecraft/commands/SuggestionBox;"
            )
    )
    private SuggestionBox epsilon$selectSuggestionBox(ClientPacketListener instance, Operation<SuggestionBox> original) {
        if (!this.commandsOnly && CommandHandler.INSTANCE.isClientCommand(this.input.getValue())) {
            return CommandHandler.INSTANCE.getSuggestionBox();
        }
        return original.call(instance);
    }

    @Inject(method = "hasAllowedInput", at = @At("HEAD"), cancellable = true)
    private void epsilon$allowClientCommandInput(CallbackInfoReturnable<Boolean> cir) {
        if (!this.commandsOnly && CommandHandler.INSTANCE.isClientCommand(this.input.getValue())) {
            cir.setReturnValue(true);
        }
    }

}
