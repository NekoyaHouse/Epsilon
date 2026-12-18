package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.graphics.schedulers.Render2DScheduler
import com.github.epsilon.graphics.schedulers.Render2DProperties
import com.github.epsilon.graphics.schedulers.Render2DTransform
import com.github.epsilon.kernel.state.StateNotifications
import com.github.epsilon.kernel.state.StateObservation
import kotlinx.coroutines.*
import net.minecraft.client.input.KeyEvent
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext

/** 入场只影响绘制与命中，布局和保存的坐标始终使用 Lumin 逻辑单位。 */
internal data class Entrance(val scale: Float = 1f, val x: Float = 0f, val y: Float = 0f, val alpha: Float = 1f) {
    fun map(b: Bounds) = if (this == None) b else Bounds(b.x * scale + x, b.y * scale + y, b.width * scale, b.height * scale)
    fun local(p: Offset) = if (this == None) p else Offset((p.x - x) / scale, (p.y - y) / scale)
    fun properties() = Render2DProperties(Render2DTransform(m00 = scale, m11 = scale, x = x, y = y), alpha = alpha)

    companion object {
        val None = Entrance()
        fun centered(area: Bounds, scale: Float, dy: Float, alpha: Float) = Entrance(
            scale, (area.x + area.width / 2) * (1f - scale), (area.y + area.height / 2) * (1f - scale) + dy, alpha
        )
    }
}

internal val LocalEntrance = compositionLocalOf { Entrance.None }

@Composable
internal fun pointerPosition() = LocalEntrance.current.local(LocalScene.current.pointer)

/** 直接由 Compose 管理的 Lumin 节点，布局、裁剪和输入共享屏幕坐标。 */
internal class Node {
    val children = ArrayList<Node>()
    var bounds = Bounds(0f, 0f, 0f, 0f)
    var paint: (Render2DScheduler.Canvas.(Bounds) -> Unit)? = null
    var input: Events? = null
    var entrance = Entrance.None

    fun draw(scheduler: Render2DScheduler, parent: Bounds) {
        if (entrance.alpha <= 0f) return
        val clip = parent.intersect(entrance.map(bounds))
        if (clip.width <= 0 || clip.height <= 0) return
        paint?.let {
            val canvas = scheduler.canvas()
            val scissor = LuminRenderSystem.toFramebufferScissor(clip.x, clip.y, clip.width, clip.height)
            canvas.setScissor(scissor.x, scissor.y, scissor.width, scissor.height)
            if (entrance == Entrance.None) it(canvas, bounds)
            else scheduler.recordTransient(canvas.layer(), entrance.properties(), canvas.scissor()) { it(canvas, bounds) }
        }
        for (child in children) child.draw(scheduler, clip)
    }

    fun hit(point: Offset, accept: (Events) -> Boolean): Node? {
        if (entrance.alpha <= 0f || entrance.local(point) !in bounds) return null
        for (i in children.indices.reversed()) children[i].hit(point, accept)?.let { return it }
        return if (input?.let(accept) == true) this else null
    }

    fun findFocus(id: Any): Node? {
        if (input?.focusId === id) return this
        return children.firstNotNullOfOrNull { it.findFocus(id) }
    }

    fun contains(node: Node): Boolean = this === node || children.any { it.contains(node) }
}

internal class Events(
    val focusId: Any? = null,
    val press: ((Offset, Int) -> Unit)? = null,
    val drag: ((Offset, Offset) -> Unit)? = null,
    val release: (() -> Unit)? = null,
    val scroll: ((Float) -> Unit)? = null,
    val key: ((KeyEvent) -> Boolean)? = null,
    val text: ((String) -> Unit)? = null,
    val focus: ((Boolean) -> Unit)? = null,
    val preview: ((Int) -> Boolean)? = null,
    // 未接收该按键的子控件让父级继续命中，避免抢走模块行的右键。
    val acceptsPress: (Int) -> Boolean = { true },
)

@Composable
internal fun Element(
    bounds: Bounds,
    events: Events? = null,
    paint: (Render2DScheduler.Canvas.(Bounds) -> Unit)? = null,
    content: @Composable () -> Unit = {},
) {
    val entrance = LocalEntrance.current
    ComposeNode<Node, DrawApplier>(::Node, {
        set(bounds) { this.bounds = it }
        set(entrance) { this.entrance = it }
        set(events) { input = it }
        set(paint) { this.paint = it }
    }, content)
}

private class DrawApplier(root: Node) : AbstractApplier<Node>(root) {
    override fun insertTopDown(index: Int, instance: Node) = current.children.add(index, instance)
    override fun insertBottomUp(index: Int, instance: Node) = Unit
    override fun remove(index: Int, count: Int) = current.children.remove(index, count)
    override fun move(from: Int, to: Int, count: Int) = current.children.move(from, to, count)
    override fun onClear() = root.children.clear()
}

private class FrameDispatcher : CoroutineDispatcher() {
    private val tasks = ConcurrentLinkedQueue<Runnable>()
    override fun dispatch(context: CoroutineContext, block: Runnable) {
        tasks.add(block)
    }

    fun drain() {
        while (true) (tasks.poll() ?: return).run()
    }
}

/** 游戏设置仍由模块维护。把读取订阅绑定到调用者的 Compose 重组作用域。 */
@Composable
internal fun <T> observe(read: () -> T): T {
    val scope = currentRecomposeScope
    // 作用域由 Compose 管理。将它本身放入 remember 的键槽会在删除设置行时释放父级作用域。
    val observer = remember { StateObservation { scope.invalidate() } }
    DisposableEffect(observer) { onDispose { observer.close() } }
    return observer.observeReads(read)
}

internal class ComposeScene : AutoCloseable {
    val root = Node()
    private val dispatcher = FrameDispatcher()
    private val clock = BroadcastFrameClock()
    private var failure: Throwable? = null
    private val scope = CoroutineScope(dispatcher + clock + CoroutineExceptionHandler { _, error -> failure = error })
    private val recomposer = Recomposer(scope.coroutineContext)
    private val composition = Composition(DrawApplier(root), recomposer)
    var viewport by mutableStateOf(Bounds(0f, 0f, 0f, 0f))
    var pointer by mutableStateOf(Offset(-1f, -1f))
    var focused: Node? = null
        private set
    private var capture: Node? = null
    private var button = -1
    var shortcuts: ((KeyEvent) -> Boolean)? = null
    var typeAhead: ((String) -> Unit)? = null

    init {
        scope.launch(start = CoroutineStart.UNDISPATCHED) { recomposer.runRecomposeAndApplyChanges() }
    }

    fun setContent(content: @Composable () -> Unit) = composition.setContent(content)

    fun frame(time: Long) {
        StateNotifications.drain()
        Snapshot.sendApplyNotifications()
        dispatcher.drain()
        if (clock.hasAwaiters) clock.sendFrame(time)
        dispatcher.drain()
        failure?.let { throw it }
        root.bounds = viewport
        focused?.let { if (!root.contains(it)) focus(null) }
        capture?.let { if (!root.contains(it)) capture = null }
    }

    fun focus(node: Node?) {
        if (focused === node) return
        focused?.input?.focus?.invoke(false)
        focused = node
        node?.input?.focus?.invoke(true)
    }

    fun press(at: Offset, code: Int): Boolean {
        if (focused?.input?.preview?.invoke(code) == true) return true
        val node = root.hit(at) { it.press != null && it.acceptsPress(code) }
        focus(node?.takeIf { it.input?.key != null || it.input?.text != null })
        capture = node
        button = code
        node?.input?.press?.invoke(node.entrance.local(at), code)
        return node != null
    }

    fun drag(at: Offset, delta: Offset, code: Int): Boolean {
        if (code != button) return false
        val node = capture ?: return false
        node.input?.drag?.invoke(node.entrance.local(at), delta / node.entrance.scale) ?: return false
        return true
    }

    fun release(code: Int): Boolean {
        if (code != button) return false
        val target = capture ?: return false
        capture = null
        target.input?.release?.invoke()
        return true
    }

    override fun close() {
        focus(null)
        capture = null
        composition.dispose()
        recomposer.cancel()
        scope.cancel()
        dispatcher.drain()
    }
}

internal val LocalScene = staticCompositionLocalOf<ComposeScene> { error("Missing scene") }
