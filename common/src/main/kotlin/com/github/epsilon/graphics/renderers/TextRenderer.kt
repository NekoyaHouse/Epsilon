package com.github.epsilon.graphics.renderers

import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.graphics.text.ITextRenderer
import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.graphics.text.TextGlitchEffect
import com.github.epsilon.graphics.text.ttf.TtfFontLoader
import com.github.epsilon.graphics.text.ttf.TtfTextRenderer
import com.github.epsilon.managers.RendererManager
import com.mojang.renderpearl.api.commands.RenderPass
import java.awt.Color

class TextRenderer : IRenderer {

    private val textRenderer: ITextRenderer
    private var registered = true

    private constructor(bufferSize: Long) {
        textRenderer = TtfTextRenderer(bufferSize)
    }

    private constructor(bufferSize: Long, fontBlur: Boolean) {
        textRenderer = TtfTextRenderer(bufferSize, fontBlur)
    }

    private constructor() {
        textRenderer = TtfTextRenderer()
    }

    private constructor(bufferSize: Long, mode: TtfTextRenderer.Mode) {
        textRenderer = TtfTextRenderer(bufferSize, mode)
    }

    companion object {

        const val DEFAULT_FONT_SIZE = 12.0f

        fun create(bufferSize: Long): TextRenderer = RendererManager.register(TextRenderer(bufferSize))

        fun create(): TextRenderer = RendererManager.register(TextRenderer())

        fun createFontBlur(): TextRenderer = RendererManager.register(TextRenderer(64 * 1024L, true))

        fun createGlitch(): TextRenderer =
            RendererManager.register(TextRenderer(64 * 1024L, TtfTextRenderer.Mode.GLITCH))

    }

    fun addText(text: String, x: Float, y: Float, fontSize: Float, color: Color, fontLoader: TtfFontLoader) {
        ensureRegistered()
        textRenderer.addText(text, x, y, fontSize, color, fontLoader)
    }

    fun addBlurredText(
        text: String, x: Float, y: Float, fontSize: Float, color: Color,
        blurRadius: Float, intensity: Int, fontLoader: TtfFontLoader,
    ) {
        ensureRegistered()
        for (i in 0 until intensity) {
            textRenderer.addBlurredText(text, x, y, fontSize, color, blurRadius, fontLoader)
        }
    }

    fun addBlurredText(
        text: String,
        x: Float,
        y: Float,
        fontSize: Float,
        color: Color,
        blurRadius: Float,
        intensity: Int
    ) {
        addBlurredText(text, x, y, fontSize, color, blurRadius, intensity, StaticFontLoader.defaultFont())
    }

    fun addGlitchText(
        text: String, x: Float, y: Float, fontSize: Float, color: Color,
        effect: TextGlitchEffect?, fontLoader: TtfFontLoader,
    ) {
        ensureRegistered()
        textRenderer.addGlitchText(text, x, y, fontSize, color, effect, fontLoader)
    }

    fun addGlitchText(text: String, x: Float, y: Float, fontSize: Float, color: Color, effect: TextGlitchEffect?) {
        addGlitchText(text, x, y, fontSize, color, effect, StaticFontLoader.defaultFont())
    }

    fun addGradientText(
        text: String, x: Float, y: Float, fontSize: Float,
        startColor: Color, endColor: Color, fontLoader: TtfFontLoader,
    ) {
        ensureRegistered()
        textRenderer.addGradientText(text, x, y, fontSize, startColor, endColor, fontLoader)
    }

    fun addRotatedText(
        text: String, x: Float, y: Float, fontSize: Float, color: Color, fontLoader: TtfFontLoader,
        originX: Float, originY: Float, rotationDegrees: Float,
    ) {
        ensureRegistered()
        textRenderer.addRotatedText(text, x, y, fontSize, color, fontLoader, originX, originY, rotationDegrees)
    }

    fun addText(text: String, x: Float, y: Float, fontSize: Float, color: Color) {
        textRenderer.addText(text, x, y, fontSize, color, StaticFontLoader.defaultFont())
    }

    fun addRotatedText(
        text: String, x: Float, y: Float, fontSize: Float, color: Color,
        originX: Float, originY: Float, rotationDegrees: Float,
    ) {
        textRenderer.addRotatedText(
            text, x, y, fontSize, color, StaticFontLoader.defaultFont(), originX, originY, rotationDegrees
        )
    }

    fun addGradientText(text: String, x: Float, y: Float, fontSize: Float, startColor: Color, endColor: Color) {
        textRenderer.addGradientText(text, x, y, fontSize, startColor, endColor, StaticFontLoader.defaultFont())
    }

    fun addText(text: String, x: Float, y: Float, color: Color, fontLoader: TtfFontLoader) {
        textRenderer.addText(text, x, y, DEFAULT_FONT_SIZE, color, fontLoader)
    }

    fun addText(text: String, x: Float, y: Float, color: Color) {
        textRenderer.addText(text, x, y, DEFAULT_FONT_SIZE, color, StaticFontLoader.defaultFont())
    }

    fun getHeight(fontSize: Float): Float {
        return textRenderer.getHeight(fontSize, StaticFontLoader.defaultFont())
    }

    fun getHeight(fontSize: Float, fontLoader: TtfFontLoader): Float {
        return textRenderer.getHeight(fontSize, fontLoader)
    }

    fun getWidth(text: String, fontSize: Float): Float {
        return textRenderer.getWidth(text, fontSize, StaticFontLoader.defaultFont())
    }

    fun getWidth(text: String, fontSize: Float, fontLoader: TtfFontLoader): Float {
        return textRenderer.getWidth(text, fontSize, fontLoader)
    }

    fun setScissor(x: Int, y: Int, width: Int, height: Int) {
        textRenderer.setScissor(x, y, width, height)
    }

    fun clearScissor() {
        textRenderer.clearScissor()
    }

    override fun draw() {
        LuminRenderSystem.applyOrthoProjection()
        textRenderer.draw()
    }

    override fun prepareSharedDraw(): Boolean {
        return textRenderer.prepareSharedDraw()
    }

    override fun draw(pass: RenderPass) {
        textRenderer.draw(pass)
    }

    override fun clear() {
        textRenderer.clear()
    }

    override fun close() {
        textRenderer.close()
        if (registered) {
            RendererManager.unregister(this)
            registered = false
        }
    }

    private fun ensureRegistered() {
        if (!registered) {
            RendererManager.register(this)
            registered = true
        }
    }

}
