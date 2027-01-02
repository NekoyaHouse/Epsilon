package com.github.epsilon.command.commands

import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.command.Command
import com.github.epsilon.command.brigadier.CommandBuilder
import com.github.epsilon.command.brigadier.CommandResult.Companion.failure
import com.github.epsilon.command.brigadier.CommandResult.Companion.success
import com.github.epsilon.command.brigadier.argument.integer
import com.github.epsilon.command.brigadier.argument.literal
import com.github.epsilon.command.brigadier.argument.value
import com.github.epsilon.command.brigadier.executeWithResult
import com.github.epsilon.command.brigadier.optional
import com.github.epsilon.command.brigadier.required
import com.github.epsilon.debugbridge.DebugBridgeConfig
import com.github.epsilon.debugbridge.DebugBridgeManager
import com.github.epsilon.modules.impl.ClientSetting

object DebugBridgeCommand : Command(
    name = "debugbridge",
    aliases = setOf("mcp", "bridge"),
    usage = "debugbridge [status|start [port]|stop|port <port>]",
    description = "Controls the DebugBridge MCP server and its listening port",
    descriptionKey = EpsilonTranslations.Command.DESC_DEBUGBRIDGE,
    examples = listOf("debugbridge", "debugbridge start 9650", "debugbridge port 9651", "debugbridge stop"),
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
            optional(integer("port", min = DebugBridgeConfig.MIN_PORT, max = DebugBridgeConfig.MAX_PORT)) { portArg ->
                executeWithResult {
                    val port = if (portArg != null) portArg().value() else ClientSetting.debugBridgePort
                    try {
                        ClientSetting.debugBridgePortSetting.setValueSilently(port)
                        ClientSetting.debugBridgeEnabledSetting.setValueSilently(true)
                        DebugBridgeManager.start(port = port)
                        info(
                            EpsilonTranslations.component(
                                EpsilonTranslations.Command.DEBUGBRIDGE_STARTED,
                                DebugBridgeManager.boundHost,
                                DebugBridgeManager.boundPort,
                            )
                        )
                        success()
                    } catch (e: Throwable) {
                        failure(
                            EpsilonTranslations.component(
                                EpsilonTranslations.Command.DEBUGBRIDGE_FAILED,
                                e.message ?: e.javaClass.simpleName,
                            )
                        )
                    }
                }
            }
        }

        required(literal("stop")) {
            executeWithResult {
                ClientSetting.debugBridgeEnabledSetting.setValueSilently(false)
                DebugBridgeManager.stop()
                info(EpsilonTranslations.Command.DEBUGBRIDGE_STOPPED.getTranslatedName())
                success()
            }
        }

        required(literal("port")) {
            required(integer("port", min = DebugBridgeConfig.MIN_PORT, max = DebugBridgeConfig.MAX_PORT)) { portArg ->
                executeWithResult {
                    val port = portArg().value()
                    try {
                        ClientSetting.debugBridgePortSetting.setValueSilently(port)
                        if (DebugBridgeManager.isRunning) {
                            DebugBridgeManager.restart(port = port)
                        }
                        info(
                            EpsilonTranslations.component(
                                EpsilonTranslations.Command.DEBUGBRIDGE_PORT_UPDATED,
                                port,
                            )
                        )
                        success()
                    } catch (e: Throwable) {
                        failure(
                            EpsilonTranslations.component(
                                EpsilonTranslations.Command.DEBUGBRIDGE_FAILED,
                                e.message ?: e.javaClass.simpleName,
                            )
                        )
                    }
                }
            }
        }
    }

    private fun reportStatus() {
        if (DebugBridgeManager.isRunning) {
            info(
                EpsilonTranslations.component(
                    EpsilonTranslations.Command.DEBUGBRIDGE_STATUS_RUNNING,
                    DebugBridgeManager.boundHost,
                    DebugBridgeManager.boundPort,
                )
            )
        } else {
            info(
                EpsilonTranslations.component(
                    EpsilonTranslations.Command.DEBUGBRIDGE_STATUS_STOPPED,
                    ClientSetting.debugBridgePort,
                )
            )
        }
    }
}
