package com.github.epsilon.graphics.text

import com.github.epsilon.assets.resources.ResourceLocationUtils
import com.github.epsilon.graphics.text.ttf.TtfFontLoader

object StaticFontLoader {

    val DEFAULT_REGULAR: TtfFontLoader = TtfFontLoader(ResourceLocationUtils.getIdentifier("fonts/font_regular.ttf"))

    val DEFAULT_BOLD: TtfFontLoader = TtfFontLoader(ResourceLocationUtils.getIdentifier("fonts/font_bold.ttf"))

    val ICONS: TtfFontLoader = TtfFontLoader(ResourceLocationUtils.getIdentifier("fonts/icons.ttf"))

    val CINZEL_DECORATIVE: TtfFontLoader =
        TtfFontLoader(ResourceLocationUtils.getIdentifier("fonts/cinzeldecorative.ttf"))

    val OSAKA_CHIPS: TtfFontLoader = TtfFontLoader(ResourceLocationUtils.getIdentifier("fonts/osakachips.ttf"))

    private val juraLight = lazy {
        TtfFontLoader(ResourceLocationUtils.getIdentifier("fonts/jura_light.ttf"), atlasEmSize = 128f)
    }
    val JURA_LIGHT: TtfFontLoader by juraLight

    fun destroyAll() {
        DEFAULT_REGULAR.destroy()
        DEFAULT_BOLD.destroy()
        ICONS.destroy()
        CINZEL_DECORATIVE.destroy()
        OSAKA_CHIPS.destroy()
        if (juraLight.isInitialized()) JURA_LIGHT.destroy()
    }

}
