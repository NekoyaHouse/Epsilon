package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.graphics.render2d.Canvas2D
import com.github.epsilon.kernel.state.StateNotifications
import com.github.epsilon.kernel.state.StateObservation
import kotlinx.coroutines.*
import net.minecraft.client.input.KeyEvent
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext

/** 入场只影响绘制与命中，布局和保存的坐标始终使用 Lumin 逻辑单位。 */
internal data class Entrance(val scale: Float = 1f, val x: Float = 0f, val y: Float = 0f, val alpha: Float = 1f) {
    fun map(b: Bounds) =
        if (this == None) b else Bounds(b.x * scale + x, b.y * scale + y, b.width * scale, b.height * scale)

    fun local(p: Offset) = if (this == None) p else Offset((p.x - x) / scale, (p.y - y) / scale)

    companion object {
        val None = Entrance()
        fun centered(area: Bounds, scale: Float, dy: Float, alpha: Float) = Entrance(
            scale, (area.x + area.width / 2) * (1f - scale), (area.y + area.height / 2) * (1f - scale) + dy, alpha
        )
    }
}

internal val LocalEntrance = compositionLocalOf { Entrance.None }

/** 遮挡范围使用屏幕坐标，避免底层控件的局部变换影响悬停判定。 */
internal val LocalHoverBlocker = compositionLocalOf<Bounds?> { null }

@Composable
internal fun pointerPosition(): Offset {
    val pointer = LocalScene.current.pointer
    if (LocalHoverBlocker.current?.contains(pointer) == true) return Offset.Infinite
    return LocalEntrance.current.local(pointer)
}

/** 直接由 Compose 管理的 Lumin 节点，布局、裁剪和输入共享屏幕坐标。 */
internal class Node : Measurable {
    var parent: Node? = null
    private var layoutDirty = true
    private var lastLimits: Limits? = null
    private var lastMeasured: Measured? = null
    private var lastArea: Bounds? = null
    private var dependsOnAnchor = false
    private var hoverDirty = false
    private var hasHover = false
    private var hasHoverInSubtree = false
    var policy: MeasurePolicy = Fill
    private var refresh = false
    private var clipBounds: Bounds? = null

    private fun requestRefresh() {
        if (parent == null) refresh = true else parent?.requestRefresh()
    }

    fun consumeRefresh(): Boolean = refresh.also { refresh = false }
    override var modifier: Modifier = Modifier
        private set
    private var decorations: ArrayList<Node>? = null
    private var foreground = false
    private var interactions: ArrayList<Node>? = null
    private var decorationCount = 0
    private var interactionCount = 0
    val children = ArrayList<Node>()
    var bounds = Bounds(0f, 0f, 0f, 0f)
    var paint: (Canvas2D.(Bounds) -> Unit)? = null
    var input: Events? = null
    var entrance = Entrance.None
        set(value) {
            field = value
            if (hasHoverInSubtree) requestHover()
            decorations?.forEach { it.entrance = value }
            interactions?.forEach { it.entrance = value }
        }

    /** 缓存的放置闭包只持有层标记。原地更换回调，保留层相对 padding 和 clip 的位置与拖动捕获。 */
    fun updateModifier(value: Modifier) {
        var draws = 0
        var inputs = 0
        val geometry = if (value.any { it is Decoration || it is Interaction }) {
            value.foldIn<Modifier>(Modifier) { chain, element ->
                when (element) {
                    is Decoration -> {
                        val list = decorations ?: ArrayList<Node>().also { decorations = it }
                        val layer = list.layerAt(draws++)
                        layer.paint = element.paint
                        layer.foreground = element.foreground
                        chain.then(DrawLayer)
                    }

                    is Interaction -> {
                        val list = interactions ?: ArrayList<Node>().also { interactions = it }
                        list.layerAt(inputs++).input = element.events
                        chain.then(InputLayer)
                    }

                    else -> chain.then(element)
                }
            }
        } else value
        decorations?.trimLayers(draws)
        interactions?.trimLayers(inputs)
        if (modifier != geometry) {
            modifier = geometry
            requestLayout()
        }
    }

    /** 只有约束、子项结构和布局属性改变时才向上标记。单独更新 paint 不重新测量。 */
    fun requestLayout() {
        if (layoutDirty) return
        layoutDirty = true
        parent?.requestLayout()
    }

    fun requestHover() {
        if (parent == null) hoverDirty = true else parent?.requestHover()
    }

    override fun measure(limits: Limits): Measured {
        if (!layoutDirty && limits == lastLimits) return checkNotNull(lastMeasured)
        layoutDirty = false
        lastArea = null
        refresh = false
        val content = modifier.measureChain(limits, ::addLayer) { inner ->
            val measured = policy.measure(inner, children)
            Measured(measured.size) { area ->
                bounds = area
                measured.place(area)
            }
        }
        dependsOnAnchor = policy.dependsOnAnchor || children.any { it.dependsOnAnchor }
        hasHover = modifier.any { it is HoverState }
        lastLimits = limits
        val measured = Measured(content.size) { area ->
            if (!dependsOnAnchor && lastArea == area) return@Measured
            lastArea = area
            clipBounds = null
            decorationCount = 0
            interactionCount = 0
            content.place(area)
            hasHoverInSubtree = hasHover || children.any { it.hasHoverInSubtree }
        }
        lastMeasured = measured
        return measured
    }

    private fun ArrayList<Node>.trimLayers(count: Int) {
        while (size > count) removeAt(lastIndex)
    }

    // 悬停、按下或聚焦可能插入背景层。输入节点单独复用，避免拖动捕获和焦点转移到背景。
    private fun addLayer(element: Modifier.Element, area: Bounds) {
        if (element is HoverState) {
            element.area = clipBounds?.intersect(area) ?: area
            return
        }
        if (element === Clip) {
            clipBounds = clipBounds?.intersect(area) ?: area
            return
        }
        if (element is Placement) {
            if (element.update(area)) requestRefresh()
            return
        }
        val layer = when (element) {
            DrawLayer -> checkNotNull(decorations)[decorationCount++]
            InputLayer -> checkNotNull(interactions)[interactionCount++]
            else -> error("Unexpected layer $element")
        }
        layer.clipBounds = clipBounds
        layer.bounds = area
        layer.entrance = entrance
    }

    private fun ArrayList<Node>.layerAt(index: Int) = getOrNull(index) ?: Node().also { add(it) }

    fun layoutChildren() {
        if (!layoutDirty) return
        layoutDirty = false
        hoverDirty = true
        val limits = Limits(bounds.width.coerceAtLeast(0f), bounds.height.coerceAtLeast(0f))
        for (child in children) {
            val measured = child.measure(limits)
            measured.place(Bounds(bounds.x, bounds.y, measured.size.width, measured.size.height))
        }
    }

    /** 根节点仅在指针、变换、遮挡或布局改变后检查含悬停控件的分支。 */
    fun collectHover(point: Offset, result: MutableSet<HoverState>): Boolean {
        if (!hoverDirty) return false
        hoverDirty = false
        for (child in children) child.visitHover(point, result)
        return true
    }

    private fun visitHover(point: Offset, result: MutableSet<HoverState>) {
        if (!hasHoverInSubtree || entrance.alpha <= 0f) return
        val local = entrance.local(point)
        if (hasHover) modifier.foldIn(Unit) { _, element ->
            if (element is HoverState && local in element.area && element.blocker?.contains(point) != true) {
                result.add(element)
            }
        }
        if (clipBounds?.contains(local) != false) {
            for (child in children) child.visitHover(point, result)
        }
    }

    /** 遍历结果使用屏幕裁剪区，绘制回调仍接收变换前的布局区域。 */
    fun visitDraw(parent: Bounds, draw: (Node, Bounds) -> Unit) {
        if (entrance.alpha <= 0f) return
        decorations?.forEach { if (!it.foreground) it.visitDraw(parent, draw) }
        val childClip = clipBounds?.let { parent.intersect(entrance.map(it)) } ?: parent
        if (childClip.width > 0 && childClip.height > 0) {
            if (paint != null) {
                val own = childClip.intersect(entrance.map(bounds))
                if (own.width > 0 && own.height > 0) draw(this, own)
            }
            for (child in children) child.visitDraw(childClip, draw)
        }
        // 外层描边最后绘制，沿用它在修饰符链中所在位置的裁剪区。
        decorations?.let { layers ->
            for (i in layers.indices.reversed()) {
                val layer = layers[i]
                if (layer.foreground) layer.visitDraw(parent, draw)
            }
        }
    }

    fun draw(canvas: Canvas2D, parent: Bounds) = visitDraw(parent) { node, clip ->
        val scissor = LuminRenderSystem.toFramebufferScissor(clip.x, clip.y, clip.width, clip.height)
        val transform = node.entrance
        canvas.setState(
            scissor.x, scissor.y, scissor.width, scissor.height,
            transform.scale, transform.x, transform.y, transform.alpha
        )
        node.paint?.invoke(canvas, node.bounds)
    }

    fun hit(point: Offset, accept: (Events) -> Boolean): Node? {
        if (entrance.alpha <= 0f) return null
        val local = entrance.local(point)
        val inside = local in bounds
        if (clipBounds?.contains(local) != false) {
            for (i in children.indices.reversed()) children[i].hit(point, accept)?.let { return it }
            if (inside && input?.let(accept) == true) return this
        }
        interactions?.let { for (i in it.indices.reversed()) it[i].hit(point, accept)?.let { hit -> return hit } }
        return null
    }

    fun findFocus(id: Any): Node? {
        if (input?.focusId === id) return this
        return interactions?.firstOrNull { it.input?.focusId === id }
            ?: children.firstNotNullOfOrNull { it.findFocus(id) }
    }

    fun contains(node: Node): Boolean =
        this === node || interactions?.contains(node) == true || children.any { it.contains(node) }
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
    // 编辑器内的操作可保留焦点，避免在点击生效前因失焦而提交草稿。
    val keepFocusOnPress: Boolean = false,
    // 仅在松开时仍命中按下的控件时触发。拖动收尾继续使用 release。
    val click: (() -> Unit)? = null,
)

internal class DrawApplier(root: Node) : AbstractApplier<Node>(root) {
    override fun insertTopDown(index: Int, instance: Node) {
        instance.parent = current
        current.children.add(index, instance)
        current.requestLayout()
    }

    override fun insertBottomUp(index: Int, instance: Node) = Unit
    override fun remove(index: Int, count: Int) {
        for (i in index until index + count) current.children[i].parent = null
        current.children.remove(index, count)
        current.requestLayout()
    }

    override fun move(from: Int, to: Int, count: Int) {
        current.children.move(from, to, count)
        current.requestLayout()
    }

    override fun onClear() {
        root.children.forEach { it.parent = null }
        root.children.clear()
        root.requestLayout()
    }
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
    private var lastPointer = Offset.Infinite
    private var hovered = HashSet<HoverState>()
    private var nextHovered = HashSet<HoverState>()

    private fun updateHover(): Boolean {
        if (!root.collectHover(pointer, nextHovered)) return false
        val changed = hovered != nextHovered
        if (changed) {
            for (state in hovered) if (state !in nextHovered) state.hovered = false
            for (state in nextHovered) if (state !in hovered) state.hovered = true
            val previous = hovered
            hovered = nextHovered
            nextHovered = previous
        }
        nextHovered.clear()
        return changed
    }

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
        if (pointer != lastPointer) {
            lastPointer = pointer
            root.requestHover()
            updateHover()
        }
        Snapshot.sendApplyNotifications()
        dispatcher.drain()
        if (clock.hasAwaiters) clock.sendFrame(time)
        dispatcher.drain()
        failure?.let { throw it }
        if (root.bounds != viewport) {
            root.bounds = viewport
            root.requestLayout()
        }
        root.layoutChildren()
        // 可见区和自适应控件只在测量结果改变时更新。使用同一帧时间，让输入和绘制看到同一棵树。
        var pass = 0
        while (root.consumeRefresh() or updateHover()) {
            check(++pass <= 16) { "Layout did not converge after 16 passes" }
            Snapshot.sendApplyNotifications()
            dispatcher.drain()
            if (!clock.hasAwaiters) break
            clock.sendFrame(time)
            dispatcher.drain()
            failure?.let { throw it }
            root.layoutChildren()
        }
        focused?.let { if (!root.contains(it)) focus(null) }
        capture?.let { if (!root.contains(it)) capture = null }
    }

    fun focus(node: Node?) {
        if (focused === node) return
        focused?.input?.focus?.invoke(false)
        focused = node
        node?.input?.focus?.invoke(true)
    }

    private fun pressTarget(at: Offset, code: Int) =
        root.hit(at) { (it.press != null || it.click != null) && it.acceptsPress(code) }

    fun press(at: Offset, code: Int): Boolean {
        if (focused?.input?.preview?.invoke(code) == true) return true
        val node = pressTarget(at, code)
        if (node?.input?.keepFocusOnPress != true) {
            focus(node?.takeIf { it.input?.key != null || it.input?.text != null })
        }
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

    fun release(at: Offset, code: Int): Boolean {
        if (code != button) return false
        val target = capture ?: return false
        capture = null
        target.input?.release?.invoke()
        target.input?.click?.let { if (pressTarget(at, code) === target) it() }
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
