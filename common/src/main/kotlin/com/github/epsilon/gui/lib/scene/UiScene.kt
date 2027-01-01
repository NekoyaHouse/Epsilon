package com.github.epsilon.gui.lib.scene

import com.github.epsilon.graphics.render2d.LayerQueue2D
import com.github.epsilon.gui.lib.UiTheme
import com.github.epsilon.gui.lib.UiTree
import com.github.epsilon.gui.lib.render.UiRenderBatch
import com.github.epsilon.gui.lib.state.LuminSceneRoot
import java.util.*

/**
 * 跨帧持有组合、局部绘制记录和 GPU 几何的 GUI 渲染场景。
 *
 * 模态对话框通过 [LayerQueue2D] 按层提交 UI 树。主菜单直接把控件和着色器绘制到同一张纹理。
 * 使用 ComposeScreen 的面板、下拉菜单和账户页由 ComposeScene 负责测量与绘制。
 */
class UiScene(theme: UiTheme) : AutoCloseable {

    private var scheduler = LayerQueue2D()
    private var closed = false
    private val layers = UiLayerStack()
    private val theme: UiTheme = Objects.requireNonNull(theme, "theme")

    /** LuminUI recompose 注册表：跨帧保存各层的缓存节点。 */
    internal val lumin: LuminSceneRoot = LuminSceneRoot()
    val input get() = lumin.input

    fun beginFrame() {
        // Screen 返回同一个实例时重新建立 GPU 所有权，不能复用已销毁的 arena。
        if (closed) {
            scheduler = LayerQueue2D(); closed = false
        }
        // 丢弃未提交的上一帧记录，保留仍活跃的持久几何。
        scheduler.clear()
        scheduler.beginFrame()
        lumin.beginFrame()
    }

    fun batch(layer: UiLayer): UiRenderBatch {
        return UiRenderBatch(scheduler, layers.resolve(layer), theme, lumin)
    }

    fun batch(layer: UiLayer, relativeLayer: Int): UiRenderBatch {
        // 返回同一个 scheduler 的局部视图，调用方只通过 UI 树写入自己的 base layer。
        return UiRenderBatch(scheduler, layers.resolve(layer, relativeLayer), theme, lumin)
    }

    fun submit(layer: UiLayer, tree: UiTree) {
        batch(layer).render(tree)
    }

    fun submit(layer: UiLayer, relativeLayer: Int, tree: UiTree) {
        batch(layer, relativeLayer).render(tree)
    }

    fun flush() {
        scheduler.flush()
    }

    fun flushAndClear() {
        scheduler.flushAndClear()
    }

    fun clear() {
        scheduler.clear()
    }

    fun endFrame() {
        try {
            flush()
            lumin.endFrame()
            scheduler.endFrame()
        } catch (failure: Throwable) {
            lumin.abortFrame()
            throw failure
        } finally {
            scheduler.clear()
        }
    }

    /** 异常帧只丢弃当帧命令，保留上一轮组合与订阅供下帧重试。 */
    fun abortFrame() {
        if (!lumin.inFrame) return
        scheduler.clear()
        lumin.abortFrame()
    }

    fun resetComposition() {
        lumin.close(); scheduler.resetCache()
    }

    fun scheduler(): LayerQueue2D {
        return scheduler
    }

    fun layers(): UiLayerStack {
        return layers
    }

    override fun close() {
        if (closed) return
        lumin.close()
        scheduler.close()
        closed = true
    }

}
