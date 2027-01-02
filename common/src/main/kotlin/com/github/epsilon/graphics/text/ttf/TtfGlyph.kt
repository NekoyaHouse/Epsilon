package com.github.epsilon.graphics.text.ttf

import org.lwjgl.system.MemoryUtil
import java.nio.ByteBuffer

/**
 * 后台线程生成的单字形结果。
 *
 * - [Missing]: 字体缺少该码位（glyphIndex == 0），渲染时永久使用共享缺字占位框。
 * - [Empty]: 字体存在该码位但无可见轮廓，渲染时仅按 [advance] 推进。
 * - [Rasterized]: 包含由 [MemoryUtil] 分配的 MSDF 与覆盖率位图，使用后必须调用 [free]。
 */
internal sealed interface TtfGlyph {
    val advance: Float

    class Missing(override val advance: Float) : TtfGlyph

    class Empty(override val advance: Float) : TtfGlyph

    class Rasterized(
        // RGBA8：RGB 保存内正外负的 MSDF，A 固定为 255。
        val msdfData: ByteBuffer,
        // 独立 R8 覆盖率供模糊、glitch 等特效使用，不能将 MSDF 的任一通道当作 alpha。
        val alphaData: ByteBuffer,
        val width: Int,
        val height: Int,
        val xOffset: Int,
        val yOffset: Int,
        override val advance: Float,
    ) : TtfGlyph {
        private var freed = false

        fun free() {
            if (freed) return
            freed = true
            MemoryUtil.memFree(msdfData)
            MemoryUtil.memFree(alphaData)
        }
    }
}
