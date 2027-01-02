package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.github.epsilon.graphics.render2d.Render2DTexture
import com.github.epsilon.kernel.MinecraftWrapper.mc
import net.minecraft.client.gui.components.PlayerFaceExtractor.*
import net.minecraft.client.resources.DefaultPlayerSkin
import net.minecraft.world.entity.player.PlayerSkin
import net.minecraft.world.item.component.ResolvableProfile
import java.awt.Color

@Composable
internal fun PlayerHead(name: String, modifier: Modifier = Modifier) {
    val skin = remember(name) { playerSkinLookup(name) }
    Canvas(modifier = modifier) { area ->
        val texture = Render2DTexture.IdentifierRef(skin().body().texturePath(), false)
        val radius = area.width * 0.12f
        fun layer(u: Int, v: Int, width: Int, height: Int) {
            addTexture(
                texture, area.x, area.y, area.width, area.height,
                radius = radius,
                u0 = u.toFloat() / SKIN_TEX_WIDTH, v0 = v.toFloat() / SKIN_TEX_HEIGHT,
                u1 = (u + width).toFloat() / SKIN_TEX_WIDTH, v1 = (v + height).toFloat() / SKIN_TEX_HEIGHT,
                color = Color.WHITE
            )
        }
        layer(SKIN_HEAD_U, SKIN_HEAD_V, SKIN_HEAD_WIDTH, SKIN_HEAD_HEIGHT)
        layer(SKIN_HAT_U, SKIN_HAT_V, SKIN_HAT_WIDTH, SKIN_HAT_HEIGHT)
    }
}

private fun playerSkinLookup(name: String): () -> PlayerSkin {
    val online = mc.connection?.getPlayerInfoIgnoreCase(name)
    if (online != null) return online::getSkin

    val profile = ResolvableProfile.createUnresolved(name)
    val fallback = DefaultPlayerSkin.get(profile.partialProfile())
    val lookup = mc.playerSkinRenderCache().lookup(profile).handle { result, _ ->
        result?.orElse(null)?.playerSkin() ?: fallback
    }
    return { lookup.getNow(fallback) }
}
