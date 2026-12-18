package com.github.epsilon.gui.dropdown

import androidx.compose.runtime.Composable
import com.github.epsilon.gui.lib.compose.*

object DropdownScreen : ComposeScreen("DropdownGui") {
    @Composable
    internal override fun Content(bounds: Bounds) = Windows(bounds, troll = false)
}
