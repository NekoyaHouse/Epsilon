package com.github.epsilon.graphics.text

import com.github.epsilon.assets.resources.ResourceLocationUtils
import com.github.epsilon.graphics.text.minecraft.EpsilonFontGlyph
import com.github.epsilon.graphics.text.ttf.TtfFontLoader

object StaticFontLoader {

    private val loaders = ArrayList<Lazy<TtfFontLoader>>()

    private fun lazyFont(path: String, atlasEmSize: Float? = null): Lazy<TtfFontLoader> {
        val id = ResourceLocationUtils.getIdentifier(path)
        return lazy {
            if (atlasEmSize != null) TtfFontLoader(id, atlasEmSize) else TtfFontLoader(id)
        }.also { loaders.add(it) }
    }

    val DEFAULT_REGULAR: TtfFontLoader by lazyFont("fonts/font_regular.ttf")

    val DEFAULT_BOLD: TtfFontLoader by lazyFont("fonts/font_bold.ttf")

    val ICONS: TtfFontLoader by lazyFont("fonts/icons.ttf")

    val CINZEL_DECORATIVE: TtfFontLoader by lazyFont("fonts/cinzeldecorative.ttf")

    val OSAKA_CHIPS: TtfFontLoader by lazyFont("fonts/osakachips.ttf")

    val JURA_LIGHT: TtfFontLoader by lazyFont("fonts/jura_light.ttf", atlasEmSize = 128f)

    fun destroyAll() {
        EpsilonFontGlyph.clearCaches()
        for (loader in loaders) {
            if (loader.isInitialized()) loader.value.destroy()
        }
    }

}
