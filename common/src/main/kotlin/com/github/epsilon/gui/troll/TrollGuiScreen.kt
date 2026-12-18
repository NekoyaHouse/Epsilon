package com.github.epsilon.gui.troll

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.modules.impl.GuiSetting
import net.minecraft.client.gui.GuiGraphicsExtractor

object TrollGuiScreen : ComposeScreen("TrollGui") {
    override fun beforeUi(graphics: GuiGraphicsExtractor) {
        if (GuiSetting.backgroundBlur) graphics.blurBeforeThisStratum()
    }

    @Composable
    internal override fun Content(bounds: Bounds) {
        CompositionLocalProvider(
            Accent provides observe { GuiSetting.primaryColor },
            Ink provides observe { GuiSetting.textColor },
            Surface provides observe { GuiSetting.backgroundColor }
        ) { Windows(bounds, troll = true) }
    }
}
