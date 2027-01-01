package com.github.epsilon.gui.screen

import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component

object MainMenuScreen : Screen(Component.literal("MainMenuScreen")) {

    enum class Background {
        PLANET,
        BLACK_HOLE,
        MINECRAFT,
    }

}
