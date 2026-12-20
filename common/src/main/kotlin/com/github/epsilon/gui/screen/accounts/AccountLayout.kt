package com.github.epsilon.gui.screen.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.gui.lib.UiRect
import com.github.epsilon.gui.lib.compose.*

/** 所有账号控件以同一设计尺寸排版。渲染、裁剪、命中和原版模型共用同一缩放。 */
internal class AccountLayout(width: Float, height: Float, val pixelScale: Double = 1.0) {
    val scale = minOf(0.65f, width / 1000f, height / 704f)
    val transform = Entrance(scale, (width - WIDTH * scale) / 2, (height - HEIGHT * scale) / 2)
    val modelSlot = LayoutCoordinates()
    val sortAnchor = LayoutCoordinates()
    val model get() = transform.map(modelSlot.bounds).let { UiRect(it.x, it.y, it.width, it.height) }

    @Composable
    fun Surface(content: @Composable () -> Unit) {
        if (scale <= 0f) return
        CompositionLocalProvider(LocalEntrance provides transform) {
            Layout(
                measurePolicy = Design,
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
        private const val WIDTH = 936f
        private const val HEIGHT = 640f
        private val Design = MeasurePolicy { limits, children ->
            val design = Stack(Alignment.Center).measure(Limits(WIDTH, HEIGHT, WIDTH, HEIGHT), children)
            Measured(limits.size(limits.width, limits.height)) { design.place(Bounds(0f, 0f, WIDTH, HEIGHT)) }
        }
    }
}

@Composable
internal fun AccountColumns(
    modifier: Modifier = Modifier,
    list: @Composable () -> Unit,
    preview: @Composable () -> Unit,
    actions: @Composable () -> Unit,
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
    }
}
