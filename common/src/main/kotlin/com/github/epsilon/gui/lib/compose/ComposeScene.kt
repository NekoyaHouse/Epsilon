package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import com.github.epsilon.gui.lib.*
import com.github.epsilon.gui.lib.render.UiRenderBatch
import com.github.epsilon.gui.lib.scene.LayerOffset
import com.github.epsilon.gui.lib.scene.UiLayer
import com.github.epsilon.gui.lib.scene.UiScene
import com.github.epsilon.gui.lib.state.LuminComposition
import com.github.epsilon.gui.lib.state.LuminFrameTask
import com.github.epsilon.gui.lib.state.LuminRuntime
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.*

/** 当前场景的根布局信息。外部游戏状态使整层失效时，子组件需要重新订阅这些读取。 */
val LocalSceneScope = staticCompositionLocalOf<ComposeScope> { error("Missing ComposeScope") }

/** Compose 维护节点顺序和身份。只有提交成功后才把节点写进当前帧的 Lumin 渲染树。 */
internal class DrawNode {
    val children = ArrayList<DrawNode>()
    lateinit var draw: UiScope.(DrawNode) -> Unit

    fun drawChildren(scope: UiScope) {
        for (child in children) child.draw(scope, child)
    }
}

private class DrawApplier(root: DrawNode) : AbstractApplier<DrawNode>(root) {
    override fun insertTopDown(index: Int, instance: DrawNode) = current.children.add(index, instance)
    override fun insertBottomUp(index: Int, instance: DrawNode) = Unit
    override fun remove(index: Int, count: Int) = current.children.remove(index, count)
    override fun move(from: Int, to: Int, count: Int) = current.children.move(from, to, count)
    override fun onClear() = root.children.clear()
}

@Composable
internal fun Draw(draw: UiScope.(DrawNode) -> Unit, content: @Composable () -> Unit = {}) {
    ComposeNode<DrawNode, DrawApplier>(
        factory = ::DrawNode,
        update = { set(draw) { this.draw = it } },
        content = content
    )
}

/** 协程可从其他线程唤醒，但重组、帧回调和资源释放都由游戏的 UI 线程执行。 */
private class FrameDispatcher : CoroutineDispatcher() {
    private val tasks = ConcurrentLinkedQueue<Runnable>()
    override fun dispatch(context: CoroutineContext, block: Runnable) {
        tasks.add(block)
    }

    fun drain() {
        while (true) (tasks.poll() ?: return).run()
    }
}

/**
 * 每个稳定的场景入口拥有一个 Composition。Lumin 继续观察游戏状态、复用几何并管理输入。
 * Compose 快照变化和 withFrameNanos 请求也会唤醒对应入口，无需每帧重建静态界面。
 */
internal class ComposeHost(private val owner: LuminComposition) : LuminFrameTask, AutoCloseable {
    private val root = DrawNode()
    private val dispatcher = FrameDispatcher()
    private val clock = BroadcastFrameClock()
    private var failure: Throwable? = null
    private val scope = CoroutineScope(dispatcher + clock + CoroutineExceptionHandler { _, error -> failure = error })
    private val recomposer = Recomposer(scope.coroutineContext)
    private val composition = Composition(DrawApplier(root), recomposer)
    private var content by mutableStateOf<@Composable () -> Unit>({}, neverEqualPolicy())
    private var started = false

    init {
        scope.launch(start = CoroutineStart.UNDISPATCHED) { recomposer.runRecomposeAndApplyChanges() }
        owner.clock.register(this)
    }

    private fun drain() {
        dispatcher.drain()
        failure?.let { throw it }
    }

    override fun advance(nowNanos: Long): Boolean {
        drain()
        if (clock.hasAwaiters) owner.markDirty()
        return true
    }

    fun render(scope: UiScope, block: @Composable ComposeScope.() -> Unit) {
        // 每次缓存失效重新收集业务状态依赖。新作用域也使读取非快照状态的控件重新执行。
        val receiver = ComposeScope(scope.metrics, scope.origin, scope.layer)
        content = {
            CompositionLocalProvider(LocalSceneScope provides receiver) { LocalSceneScope.current.block() }
        }
        if (!started) {
            started = true
            composition.setContent { content() }
        }
        Snapshot.sendApplyNotifications()
        drain()
        if (clock.hasAwaiters) {
            clock.sendFrame(owner.clock.nowNanos)
            drain()
        }
        root.drawChildren(scope)
    }

    override fun close() {
        owner.clock.unregister(this)
        composition.dispose()
        recomposer.cancel()
        scope.cancel()
        dispatcher.drain()
    }
}

internal fun UiScope.compose(block: @Composable ComposeScope.() -> Unit) {
    val owner = checkNotNull(LuminRuntime.currentComposition)
    owner.retain(ComposeHost::class) { ComposeHost(owner) }.render(this, block)
}

fun UiRenderBatch.ComposeScene(
    bounds: UiRect, baseLayer: Int = 0, key: Any, retainPosition: Boolean = false,
    block: @Composable ComposeScope.() -> Unit,
) {
    LuminUIScene(bounds, baseLayer, key, retainPosition) { compose(block) }
}

fun UiScene.ComposeScene(
    bounds: UiRect, layer: UiLayer = UiLayer.CONTENT, relative: LayerOffset = LayerOffset.Same, key: Any,
    block: @Composable ComposeScope.() -> Unit,
) {
    LuminUIScene(bounds, layer, relative, key) { compose(block) }
}
