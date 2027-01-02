package com.github.epsilon

import com.github.epsilon.assets.i18n.EpsilonLanguageManager
import com.github.epsilon.assets.i18n.I18NFileGenerator
import com.github.epsilon.debugbridge.DebugBridgeManager
import com.github.epsilon.graphics.render3d.Render3DPipelines
import com.github.epsilon.managers.*
import com.github.epsilon.modules.impl.ClientSetting

object EpsilonCommon {

    fun init() {
        Constants.LOGGER.info("Welcome to ${Constants.NAME}.")

        // 初始化客户端系统：模块与 HUD 元素必须在配置恢复与命令树构建之前完成注册
        ModuleManager.initModules()
        HudElementManager.initElements()
        CommandManager.initCommands()

        // 预热 Managers
        AsyncManager.hashCode()
        TargetManager.hashCode()
        HealthManager.hashCode()
        CombatManager.hashCode()
        EntityPredictionManager.hashCode()
        MultiActionsManager.hashCode()
        SkinManager.hashCode()

        // 恢复配置，随后按配置选定语言
        ConfigManager.initConfig()
        EpsilonLanguageManager.selectLanguage(ClientSetting.language)

        // 启动 DebugBridge MCP 服务器并初始化本地 GameRecorder
        DebugBridgeManager.init()

        // 触发 3D 渲染管线初始化
        Render3DPipelines.hashCode()

        // 生成空的 i18n 模板
        I18NFileGenerator.generate("epsilon-empty-i18n.json")

        // 退出游戏时关闭 DebugBridge/GameRecorder 并保存配置
        Runtime.getRuntime().addShutdownHook(
            Thread {
                DebugBridgeManager.shutdown()
                ConfigManager.saveNow()
                Constants.LOGGER.info("${Constants.NAME} saved config on shutdown.")
            },
        )

        Constants.LOGGER.info("${Constants.NAME} has loaded successfully.")
    }

}
