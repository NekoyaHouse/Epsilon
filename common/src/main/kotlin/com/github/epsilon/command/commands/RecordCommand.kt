package com.github.epsilon.command.commands

import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.command.Command
import com.github.epsilon.command.brigadier.CommandBuilder
import com.github.epsilon.command.brigadier.CommandResult.Companion.failure
import com.github.epsilon.command.brigadier.CommandResult.Companion.success
import com.github.epsilon.command.brigadier.argument.boolean
import com.github.epsilon.command.brigadier.argument.double
import com.github.epsilon.command.brigadier.argument.integer
import com.github.epsilon.command.brigadier.argument.literal
import com.github.epsilon.command.brigadier.argument.value
import com.github.epsilon.command.brigadier.executeWithResult
import com.github.epsilon.command.brigadier.optional
import com.github.epsilon.command.brigadier.required
import com.github.epsilon.debugbridge.recorder.GameRecorder
import com.github.epsilon.debugbridge.recorder.RecordingOptions

object RecordCommand : Command(
    name = "record",
    aliases = setOf("recorder", "rec"),
    usage = "record [status|start [durationSeconds] [recordChunks]|stop|chunks [radius]|list]",
    description = "Controls the local GameRecorder for AI modeling datasets",
    descriptionKey = EpsilonTranslations.Command.DESC_RECORD,
    examples = listOf("record status", "record start", "record start 60 true", "record stop", "record chunks 3"),
) {
    override fun CommandBuilder.create() {
        executeWithResult {
            reportStatus()
            success()
        }

        required(literal("status")) {
            executeWithResult {
                reportStatus()
                success()
            }
        }

        required(literal("start")) {
            optional(double("durationSeconds", min = 0.0, max = 86400.0)) { durationArg ->
                optional(boolean("recordChunks")) { chunksArg ->
                    executeWithResult {
                        try {
                            val duration = if (durationArg != null) durationArg().value() else 0.0
                            val recordChunks = if (chunksArg != null) chunksArg().value() else false
                            val result = GameRecorder.start(
                                RecordingOptions(
                                    durationSeconds = duration,
                                    recordChunks = recordChunks,
                                )
                            )
                            info(
                                EpsilonTranslations.component(
                                    EpsilonTranslations.Command.RECORD_STARTED,
                                    result.get("sessionId").asString,
                                    result.get("sessionDir").asString,
                                )
                            )
                            success()
                        } catch (e: Throwable) {
                            failure(e.message ?: e.javaClass.simpleName)
                        }
                    }
                }
            }
        }

        required(literal("stop")) {
            executeWithResult {
                if (!GameRecorder.isRecording) {
                    return@executeWithResult failure(EpsilonTranslations.Command.RECORD_NOT_RUNNING.getTranslatedName())
                }
                val result = GameRecorder.stop("command")
                val stats = result.getAsJsonObject("stats")
                info(
                    EpsilonTranslations.component(
                        EpsilonTranslations.Command.RECORD_STOPPED,
                        result.get("sessionId").asString,
                        stats.get("tickCount").asLong,
                        stats.get("eventCount").asLong,
                        stats.get("chunkSnapshotCount").asLong,
                    )
                )
                success()
            }
        }

        required(literal("chunks")) {
            optional(integer("radius", min = 0, max = 12)) { radiusArg ->
                executeWithResult {
                    try {
                        val result = GameRecorder.snapshotChunks(radius = if (radiusArg != null) radiusArg().value() else null)
                        info(
                            EpsilonTranslations.component(
                                EpsilonTranslations.Command.RECORD_CHUNKS_CAPTURED,
                                result.get("chunksCaptured").asInt,
                            )
                        )
                        success()
                    } catch (e: Throwable) {
                        failure(e.message ?: e.javaClass.simpleName)
                    }
                }
            }
        }

        required(literal("list")) {
            executeWithResult {
                val listed = GameRecorder.listSessions(limit = 10)
                val count = listed.get("count").asInt
                if (count == 0) {
                    info(EpsilonTranslations.Command.RECORD_LIST_EMPTY.getTranslatedName())
                } else {
                    val sessions = listed.getAsJsonArray("sessions")
                    val names = sessions.joinToString(", ") { it.asJsonObject.get("sessionId").asString }
                    info(
                        EpsilonTranslations.component(
                            EpsilonTranslations.Command.RECORD_LIST_HEADER,
                            count,
                            names,
                        )
                    )
                }
                success()
            }
        }
    }

    private fun reportStatus() {
        val status = GameRecorder.status()
        if (status.get("recording").asBoolean) {
            val stats = status.getAsJsonObject("stats")
            info(
                EpsilonTranslations.component(
                    EpsilonTranslations.Command.RECORD_STATUS_ACTIVE,
                    status.get("sessionId").asString,
                    stats.get("tickCount").asLong,
                    stats.get("eventCount").asLong,
                    stats.get("chunkSnapshotCount").asLong,
                )
            )
        } else {
            info(
                EpsilonTranslations.component(
                    EpsilonTranslations.Command.RECORD_STATUS_IDLE,
                    status.get("defaultRecordingsDir").asString,
                )
            )
        }
    }
}
