package com.github.epsilon.command.commands

import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.command.Command
import com.github.epsilon.command.brigadier.CommandBuilder
import com.github.epsilon.command.brigadier.CommandResult.Companion.failure
import com.github.epsilon.command.brigadier.CommandResult.Companion.success
import com.github.epsilon.command.brigadier.argument.double
import com.github.epsilon.command.brigadier.argument.value
import com.github.epsilon.command.brigadier.executeWithResult
import com.github.epsilon.command.brigadier.required
import com.github.epsilon.kernel.MinecraftWrapper.mc
import net.minecraft.ChatFormatting

object VClipCommand : Command(
    name = "vclip",
    usage = "vclip <distance>",
    description = "Teleports the player vertically by a specified distance",
    descriptionKey = EpsilonTranslations.Command.DESC_VCLIP,
    examples = listOf("vclip 5", "vclip -3"),
) {
    override fun CommandBuilder.create() {
        required(double("distance")) { distanceArg ->
            executeWithResult {
                val player = mc.player
                    ?: return@executeWithResult failure(
                        EpsilonTranslations.Command.PLAYER_NOT_IN_WORLD.getTranslatedName()
                    )
                val distance = distanceArg().value()

                player.vehicle?.let { vehicle ->
                    vehicle.setPos(vehicle.x, vehicle.y + distance, vehicle.z)
                }
                player.setPos(player.x, player.y + distance, player.z)
                info(
                    EpsilonTranslations.component(
                        EpsilonTranslations.Command.CLIP_TELEPORTED,
                        String.format(java.util.Locale.ROOT, "%.2f", distance),
                    ).withStyle(ChatFormatting.GREEN)
                )
                success()
            }
        }
    }
}
