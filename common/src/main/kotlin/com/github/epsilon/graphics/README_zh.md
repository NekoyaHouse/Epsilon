# Lumin Graphics

[English](README.md) | **简体中文**

Lumin Graphics 是一个为现代 Minecraft 模组开发设计的轻量化、高性能渲染框架。

## 统一 2D 管线

Compose 通过 `Canvas2D` 直接录制。HUD、世界标签、聊天、计分板和保留式 UI 通过 `LayerQueue2D` 按图层和提交顺序整理 CPU 记录。
`flushLayer` 只消费指定层，`flush` 消费剩余记录。两条入口都由 `Renderer2D` 向当前颜色目标提交实例。 HUD 与 GUI
各自持有缓冲页。每个场景独立管理上一笔成功提交的快照，包括 HUD 编辑器中的模块预览。

`DrawWriter` 每页连续写入 2048 个 128 字节实例。实例保存边界、图元参数、像素裁剪、四角颜色、仿射变换、乘色及材质细节。
变换和矩形裁剪不拆批。图集和图片共用八个纹理与采样器槽。换页、槽位耗尽或特效 uniform 改变时开始新批次。
`ui_instance` 同时实现形状、圆弧、阴影、旋转图片、MSDF 及文字特效。原版字形使用同一源码的 `VANILLA_GLYPH` 变体。

在渲染线程创建、使用并关闭场景。每个实例缓冲管理器的 GPU 预算为 64 MiB。内容相同的页直接复用，变化页在打开 pass 前上传一次。
旧页用 fence 非阻塞回收。`Renderer2DStats` 记录最近一次成功提交的 draw、实例上传、复用率和各阶段耗时。
`TextMetrics` 只做 CPU 测量，字形排版由 `TextLayoutCache` 缓存。

## 世界标签共享渲染

`Render2DEvent.Level` 内部延迟创建一个共享 `LayerQueue2D`。Crystal Aura、TNT Timer、Logout Spots、 Name Tags 和 ESP 2D
共用字体度量、几何与绘制后端。事件总线管理渲染作用域，在返回 `MixinGuiRenderer` 进行原版世界 GUI 绘制前统一提交；提交异常时也执行当帧清理。调度器的
GPU 资源由 `RendererManager` 在退出时销毁。

在 `safeEventHandler<Render2DEvent.Level> { event -> ... }` 中使用 `event.textMetrics` 测量，使用 `event.canvas` 提交。
每次读取 `event.canvas` 都分配后续图层，保持模块和标签的提交顺序；相关图元复用同一个 canvas，需要更晚图层时再读取。 这些 API
仅在对应事件派发期间有效。模块不得清空或关闭共享后端。 模糊、目标切换、原版或外部绘制前调用 `event.flush()`；Name Tags
的背景模糊保留了这一顺序屏障。 HUD 与界面 UI 继续使用各自的渲染作用域。

## Canvas 物品与方块预览

使用 `canvas.addItem(stack, x, y, size = 16f)` 或 `canvas.addBlock(block, x, y, size = 16f)`；UI DSL 对应
`Item(...)` 和 `Block(...)`。位置与尺寸使用 Canvas 坐标，物品与形状、文字遵循同样的图层、仿射变换、乘色和裁剪。
`owner`、`seed` 保留依赖实体的物品模型；`decorations = true` 添加原版位置的耐久条、冷却遮罩和带阴影的 Canvas 字体数量，
`countText` 可覆盖数量文字。方块使用背包物品模型并遵循资源包定义；无物品形态的方块不绘制，不用于任意世界 BlockState 渲染。

命令在录制时复制堆栈，持久 UI 需在堆栈、组件或数量改变时重新组合。每次 flush 都通过 `ItemModelResolver` 的 GUI 上下文
重新解析模型，在 Canvas pass 打开前使用原版 `GuiItemAtlas` 或 `OversizedItemRenderer` 准备纹理；栅格分辨率跟随本批次
最大的物品目标尺寸，放大后的 Canvas 物品不会从固定 16px 纹理拉伸。保留原版附魔光效与动画。图集 UV 不进入持久几何缓存，
着色器将预乘 alpha 纹理转换为标准透明度，并正确处理 Canvas 的乘色和淡出。资源重载、GUI 缩放变化及目标栅格尺寸变化会使纹理
缓存失效，调度器在销毁时释放这些资源。Inventory HUD、Target HUD 装备、注册表物品/方块预览及灵动岛搭路图标均使用该路径，不再
延迟到 `GuiGraphicsExtractor` 物品 overlay 阶段。

### 延迟属性与几何

DSL 从 `com.github.epsilon.gui.lib` 导入，变换类型从 `graphics.render2d` 导入：

```kotlin
scene.LuminUIScene(bounds, key = "list") {
    Clip({ UiRect(0f, 0f, size.width, size.height) }) {
        Transform({ Render2DTransform.translation(0f, -scroll.value) }) {
            Paint({ foreground.value }) {
                CacheDraw { Text(label.value, 4f, 4f, 7.4f, Color.WHITE) }
            }
        }
    }
}
```

`Transform`、`Clip` 和 `Paint` 中的状态读取仅使对应属性阶段失效。`CacheDraw` 单独观察几何依赖，只允许图元和绘制容器，不能声明
composition、输入或视口。直接在组合中读取状态仍触发正常重组。`Paint` 对每个图元做 RGBA
乘色，不代表离屏合成后的组透明度。输入使用逆变换命中，几何复用时动画时钟与帧回调仍继续运行。

## 开源协议

* **Lumin Graphics** 采用 [GNU General Public License v3.0](LICENSE) 协议。

---

Copyright © 2026 NekoyaHouse.
