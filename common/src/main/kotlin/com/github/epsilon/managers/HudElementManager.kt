package com.github.epsilon.managers

import com.github.epsilon.assets.i18n.EpsilonTranslateComponent
import com.github.epsilon.elements.HudModule
import com.github.epsilon.elements.impl.*
import com.github.epsilon.elements.impl.island.Island
import com.github.epsilon.elements.impl.notification.Notifications
import com.github.epsilon.events.api.AlwaysListening
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.impl.Render2DEvent
import com.github.epsilon.gui.hudeditor.HudEditorScreen
import com.github.epsilon.gui.lib.scene.UiLayer
import com.github.epsilon.gui.lib.scene.UiScene
import com.github.epsilon.gui.theme.EpsilonUiTheme
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.kernel.client.ClientLifecycle
import com.github.epsilon.modules.impl.render.Zoom

object HudElementManager : AlwaysListening {

    private val elements = ArrayList<HudModule>()
    private val scene = UiScene(EpsilonUiTheme)

    init {
        handler<Render2DEvent.HUD>(alwaysListening = true) { event -> onRender2D(event) }
    }

    fun initElements() {
        addElement(Armor)
        addElement(Health)
        addElement(Keybinds)
        addElement(Inventory)
        addElement(Island)
        addElement(ModuleList)
        addElement(MTF)
        addElement(Notifications)
        addElement(PlayerInfo)
        addElement(Potion)
        addElement(ScaffoldBlock)
        addElement(TargetHUD)
        addElement(VictoryBanner)
        addElement(Watermark)
    }

    private fun addElement(module: HudModule) {
        elements.add(module)
        module.initI18n(EpsilonTranslateComponent.create("elements", module.name.lowercase()))
    }

    fun getElements(): List<HudModule> {
        return elements
    }

    private fun onRender2D(event: Render2DEvent.HUD) {
        if (ClientLifecycle.isLoading() || mc.level == null ||
            mc.gui.screen() is HudEditorScreen || Zoom.shouldHideHud()
        ) return

        scene.beginFrame()
        for (element in elements) {
            if (element.isEnabled) {
                element.updateLayout()
                // 布局（measure）在 renderWithBatch 内部先执行，随后以最终矩形建立 UiScope 作用域绘制；
                // 物品与方块预览进入同一 Canvas；其余原版 overlay 在 flush 后单独绘制。
                element.renderWithBatch(mc.deltaTracker, scene.batch(UiLayer.CONTENT))
            }
        }
        scene.endFrame()

        for (element in elements) {
            if (element.isEnabled) {
                element.renderOverlay(event.guiGraphics, mc.deltaTracker)
            }
        }
    }

}
