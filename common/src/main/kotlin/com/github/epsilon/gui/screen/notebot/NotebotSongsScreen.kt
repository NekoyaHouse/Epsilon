package com.github.epsilon.gui.screen.notebot

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.lib.compose.Stack
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.KeyEvent
import com.github.epsilon.assets.i18n.EpsilonTranslations.Notebot as Labels
import com.github.epsilon.gui.theme.MD3Theme as Theme

/** 非暂停曲库，退出界面只释放目录扫描和绘制资源，演奏由模块继续管理。 */
internal class NotebotSongsScreen(private val parent: Screen?) : ComposeScreen(Labels.LIBRARY.getTranslatedName()) {
    private val library = SongLibrary()

    override fun added() {
        super.added()
        library.refresh()
    }

    override fun beforeUi(graphics: GuiGraphicsExtractor) = library.sync()

    @Composable
    internal override fun Content(bounds: Bounds) = NotebotWindow(bounds, library, ::onClose)

    override fun onClose() = minecraft.gui.setScreen(parent)

    override fun removed() {
        library.close()
        super.removed()
    }
}

private const val HEIGHT = 628f
private const val MIN_WIDTH = 468f
private const val MAX_WIDTH = 976f

/** 浮窗缩放和输入共享同一个变换。窄屏将播放器移至列表下方，保留四个完整的曲目行。 */
@Composable
internal fun NotebotWindow(bounds: Bounds, library: SongLibrary, close: () -> Unit) {
    val scene = LocalScene.current
    DisposableEffect(scene, library, close) {
        if (library.playing == null) scene.focus(scene.root.findFocus(library.search))
        scene.shortcuts = { event -> library.shortcut(event, scene, close) }
        scene.typeAhead = { value ->
            if (value.isNotBlank()) {
                scene.focus(scene.root.findFocus(library.search))
                library.search.insertText(value)
            }
        }
        onDispose {
            scene.shortcuts = null
            scene.typeAhead = null
        }
    }

    val initialScale = minOf(0.67f, (bounds.width - 32f) / MIN_WIDTH, (bounds.height - 44f) / HEIGHT)
    if (initialScale <= 0f) return
    val width = minOf(MAX_WIDTH, (bounds.width - 32f) / initialScale)
    var window by remember(bounds) { mutableStateOf<Bounds?>(null) }
    val panel = FloatingWindow(
        window ?: ComposeLayout.box(bounds, width * initialScale, HEIGHT * initialScale, Alignment.Center),
        bounds.inset(6f), Size(width * 0.43f, HEIGHT * 0.43f), lockAspectRatio = true
    ) { window = it }
    val scale = panel.area.width / width
    val layout = remember(width) {
        MeasurePolicy { limits, children ->
            val design = Stack(Alignment.Center).measure(Limits(width, HEIGHT, width, HEIGHT), children)
            Measured(limits.size(limits.width, limits.height)) { design.place(Bounds(0f, 0f, width, HEIGHT)) }
        }
    }
    val blur = Theme.PANEL_SHADOW_BLUR * scale
    Canvas(Modifier.fillMaxSize()) { fill(it, Theme.scrim(92), 0f) }
    DescriptionTooltipHost(bounds) {
        panel.Content(blur, background = { area ->
            val corner = 28f * scale
            addShadow(area.x, area.y, area.width, area.height, corner, blur, Theme.SHADOW)
            fill(area, Theme.WINDOW_SURFACE, corner)
            innerOutline(area, corner, scale, Theme.OUTLINE_SOFT)
        }) {
            CompositionLocalProvider(LocalEntrance provides Entrance(scale, panel.area.x, panel.area.y)) {
                Layout(measurePolicy = layout) { LibraryPanel(library, width < 820f, close) }
            }
        }
    }
}

private fun SongLibrary.shortcut(event: KeyEvent, scene: ComposeScene, close: () -> Unit): Boolean {
    // 输入法提交文本后可能在同一帧按下回车，先按最新内容确定选中行。
    sync()
    when {
        event.isEscape -> if (search.isEmpty()) close() else search.clear()
        event.key() == InputConstants.KEY_F && event.hasControlDownWithQuirk() ->
            scene.focus(scene.root.findFocus(search))

        event.key() == InputConstants.KEY_F5 -> if (!event.repeat()) refresh()
        event.isUp -> select(cursor - 1)
        event.isDown -> select(cursor + 1)
        event.key() == InputConstants.KEY_PAGEUP -> select(cursor - rows)
        event.key() == InputConstants.KEY_PAGEDOWN -> select(cursor + rows)
        event.key() == InputConstants.KEY_HOME -> select(0)
        event.key() == InputConstants.KEY_END -> select(visible.lastIndex)
        event.isConfirmation -> if (!event.repeat()) selected?.let {
            scene.focus(null)
            play(it, event.hasShiftDown())
        }

        event.key() == InputConstants.KEY_SPACE && !search.isFocused() -> if (!event.repeat()) toggle()
        else -> return false
    }
    return true
}
