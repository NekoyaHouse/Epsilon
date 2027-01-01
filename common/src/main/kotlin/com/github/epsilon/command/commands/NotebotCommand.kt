package com.github.epsilon.command.commands

import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.command.Command
import com.github.epsilon.command.brigadier.CommandBuilder
import com.github.epsilon.command.brigadier.argument.greedyString
import com.github.epsilon.command.brigadier.argument.literal
import com.github.epsilon.command.brigadier.argument.value
import com.github.epsilon.command.brigadier.execute
import com.github.epsilon.command.brigadier.required
import com.github.epsilon.modules.impl.player.notebot.Notebot
import net.minecraft.commands.suggestions.SuggestionContext
import kotlin.io.path.name

object NotebotCommand : Command(
    name = "notebot",
    usage = "notebot <play <file> | preview <file> | randomsong | pause | resume | stop | status | center>",
    descriptionKey = EpsilonTranslations.Command.DESC_NOTEBOT,
    examples = listOf("notebot preview song.nbs", "notebot play song.txt", "notebot stop"),
) {
    override fun CommandBuilder.create() {
        execute { info(Notebot.status()) }
        required(literal("status")) { execute { info(Notebot.status()) } }
        required(literal("pause")) { execute { Notebot.setPaused(true); info(Notebot.status()) } }
        required(literal("resume")) { execute { Notebot.setPaused(false); info(Notebot.status()) } }
        required(literal("stop")) { execute { Notebot.stop(); info(Notebot.status()) } }
        required(literal("center")) { execute { Notebot.alignCenter() } }
        required(literal("randomsong")) { execute { Notebot.randomSong() } }
        for (action in listOf("play", "preview")) {
            required(literal(action)) {
                required(greedyString("song")) { song ->
                    suggests { _, builder ->
                        SuggestionContext.suggest(Notebot.listSongs().map { it.name }, builder)
                    }
                    execute { Notebot.load(song().value(), action == "preview") }
                }
            }
        }
    }
}
