package com.github.epsilon.gui.lib.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.BuildConfig
import com.github.epsilon.Constants
import com.github.epsilon.assets.i18n.EpsilonTranslations.Gui
import com.github.epsilon.assets.i18n.TranslateComponent
import com.github.epsilon.graphics.text.IconMapping
import com.github.epsilon.gui.panel.PanelIcon
import com.github.epsilon.managers.ModuleManager
import com.mojang.blaze3d.Blaze3D
import java.net.URI
import com.github.epsilon.gui.theme.MD3Theme as T

private val repository = URI.create("https://github.com/NekoyaHouse/Epsilon")

@Composable
internal fun EpsilonInfo(modifier: Modifier, dismiss: () -> Unit) {
    Box(modifier = modifier.clipToBounds().padding(8.dp)) {
        PanelIcon(
            modifier = Modifier.align(Alignment.TopEnd).size(22.dp),
            icon = IconMapping.CLOSE, active = false, click = dismiss
        )
        Column(
            modifier = Modifier.align(Alignment.Center).sizeIn(maxWidth = 310.dp, maxHeight = 194.dp).fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = Constants.NAME, size = 15f, color = T.PRIMARY,
                modifier = Modifier.fillMaxWidth().height(25.dp)
            )
            Text(
                text = observe { Gui.ABOUT_DESCRIPTION.getTranslatedName() },
                size = 7f, color = T.TEXT_SECONDARY, ellipsis = true,
                modifier = Modifier.fillMaxWidth().height(16.dp)
            )
            InfoRow(Gui.ABOUT_VERSION, Constants.VERSION)
            InfoRow(Gui.ABOUT_MINECRAFT, BuildConfig.MINECRAFT_VERSION)
            InfoRow(Gui.ABOUT_AUTHORS, BuildConfig.AUTHORS)
            InfoRow(Gui.ABOUT_LICENSE, BuildConfig.LICENSE)
            InfoRow(Gui.MODULES, ModuleManager.getModules().size.toString())
            RepositoryLink(Blaze3D::openUri)
        }
    }
}

@Composable
private fun InfoRow(label: TranslateComponent, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().weight(1f)
            .background(T.SURFACE_CONTAINER_HIGH, T.CARD_RADIUS.dp)
            .padding(horizontal = 10.dp)
    ) {
        Text(
            modifier = Modifier.weight(1f).fillMaxHeight(),
            text = observe { label.getTranslatedName() }, size = 7.5f, color = T.TEXT_SECONDARY,
            alignment = Alignment.CenterStart, ellipsis = true
        )
        Text(
            modifier = Modifier.weight(2f).fillMaxHeight(),
            text = value, size = 8f, color = T.TEXT_PRIMARY,
            alignment = Alignment.CenterEnd, ellipsis = true
        )
    }
}

@Composable
internal fun RepositoryLink(open: (URI) -> Unit) {
    val interaction = rememberHoverState()
    val hover = motion(if (interaction.hovered) 1f else 0f, 120L)
    val color = T.lerp(T.PRIMARY, T.ON_PRIMARY_CONTAINER, hover)
    Row(
        modifier = Modifier.fillMaxWidth().weight(1f)
            .hoverable(interaction)
            .clickable { open(repository) }
            .background(T.lerp(T.SURFACE_CONTAINER_HIGH, T.PRIMARY_CONTAINER, hover), T.CARD_RADIUS.dp)
            .padding(horizontal = 10.dp)
    ) {
        Text(
            modifier = Modifier.weight(1f).fillMaxHeight(),
            text = repository.toString(), size = 7.5f, color = color,
            alignment = Alignment.CenterStart, ellipsis = true
        )
        Icon(
            modifier = Modifier.width(12.dp).fillMaxHeight(),
            glyph = IconMapping.OPEN_IN_NEW, size = 9f, color = color
        )
    }
}
