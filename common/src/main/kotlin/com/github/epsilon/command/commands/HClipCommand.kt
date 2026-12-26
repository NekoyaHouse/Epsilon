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
import net.minecraft.world.phys.Vec3

object HClipCommand : Command(
    name = "hclip",
    usage = "hclip <distance>",
    description = "Teleports the player horizontally forward by a specified distance",
    descriptionKey = EpsilonTranslations.Command.DESC_HCLIP,
    examples = listOf("hclip 3", "hclip -2.5"),
) {
    override fun CommandBuilder.create() {
        required(double("distance")) { distanceArg ->
            executeWithResult {
                val player = mc.player
                    ?: return@executeWithResult failure(
                        EpsilonTranslations.Command.PLAYER_NOT_IN_WORLD.getTranslatedName()
                    )
                val distance = distanceArg().value()
                val dir = Vec3.directionFromRotation(0f, player.yRot)
                val dx = dir.x * distance
                val dz = dir.z * distance

                player.vehicle?.let { vehicle ->
                    vehicle.setPos(vehicle.x + dx, vehicle.y, vehicle.z + dz)
                }
                player.setPos(player.x + dx, player.y, player.z + dz)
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
