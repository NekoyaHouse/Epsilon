package com.github.epsilon.gui.screen.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import com.github.epsilon.gui.lib.UiRect
import com.github.epsilon.gui.lib.compose.*

/** 所有账号控件以同一设计尺寸排版。渲染、裁剪、命中和原版模型共用同一缩放。 */
internal class AccountLayout(area: Bounds, val pixelScale: Double = 1.0, val capeOpen: Boolean = false) {
    val scale = area.width / width(capeOpen)
    val transform = Entrance(scale, area.x, area.y)
    val modelSlot = LayoutCoordinates()
    val sortAnchor = LayoutCoordinates()
    val uuidFormatAnchor = LayoutCoordinates()
    val model get() = transform.map(modelSlot.bounds).let { UiRect(it.x, it.y, it.width, it.height) }

    private val designWidth get() = width(capeOpen)

    private val design = MeasurePolicy { limits, children ->
        val measured = Stack(Alignment.Center).measure(Limits(designWidth, HEIGHT, designWidth, HEIGHT), children)
        Measured(limits.size(limits.width, limits.height)) { measured.place(Bounds(0f, 0f, designWidth, HEIGHT)) }
    }

    @Composable
    fun Surface(content: @Composable () -> Unit) {
        if (scale <= 0f) return
        CompositionLocalProvider(LocalEntrance provides transform) {
            Layout(
                measurePolicy = design,
                content = content
            )
        }
    }

    /** 裁剪在帧缓冲上取整，再变回设计坐标，避免缩放时卡片描边留下缺口。 */
    fun snap(area: Bounds): Bounds {
        val aligned = transform
            .map(area)
            .alignToPixels(pixelScale)
        return Bounds(
            (aligned.x - transform.x) / scale, (aligned.y - transform.y) / scale,
            aligned.width / scale, aligned.height / scale
        )
    }

    companion object {
        const val VISIBLE_ROWS = 5
        const val ROW_HEIGHT = 80
        const val ROW_GAP = 8
        const val CAPE_WIDTH = 300f
        const val CAPE_GAP = 28f
        private const val WIDTH = 936f
        private const val HEIGHT = 640f

        fun width(capeOpen: Boolean): Float = if (capeOpen) WIDTH + CAPE_GAP + CAPE_WIDTH else WIDTH

        fun rescaleWidth(bounds: Bounds, fromCapeOpen: Boolean, toCapeOpen: Boolean): Bounds =
            if (fromCapeOpen == toCapeOpen) bounds
            else bounds.copy(width = bounds.width / width(fromCapeOpen) * width(toCapeOpen))

        fun minimum(capeOpen: Boolean): Size = Size(width(capeOpen) * 0.45f, HEIGHT * 0.45f)

        fun initial(viewport: Bounds, capeOpen: Boolean): Bounds {
            val designWidth = width(capeOpen)
            val scale = minOf(0.65f, viewport.width / (designWidth + 64f), viewport.height / 704f)
            val width = designWidth * scale
            val height = HEIGHT * scale
            return Bounds(
                viewport.x + (viewport.width - width) / 2, viewport.y + (viewport.height - height) / 2,
                width, height
            )
        }
    }
}

@Composable
internal fun AccountColumns(
    modifier: Modifier = Modifier,
    list: @Composable () -> Unit,
    preview: @Composable () -> Unit,
    actions: @Composable () -> Unit,
    cape: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier.padding(32.dp, 26.dp, 32.dp, 30.dp),
        horizontalArrangement = Arrangement.spacedBy(28.dp)
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) { list() }
        Column(
            modifier = Modifier
                .width(324.dp)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) { preview() }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(62.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) { actions() }
        }
        if (cape != null) {
            Box(
                modifier = Modifier
                    .width(AccountLayout.CAPE_WIDTH.dp)
                    .fillMaxHeight()
            ) { cape() }
        }
    }
}
