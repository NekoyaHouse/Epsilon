# Lumin Graphics

**English** | [简体中文](README_zh.md)

Lumin Graphics is a lightweight, high-performance rendering framework designed for modern Minecraft modding.

## Unified 2D pipeline

Compose records directly through `Canvas2D`. HUD, world labels, chat, scoreboard and retained UI use
`LayerQueue2D` to order CPU records by layer and submission sequence. `flushLayer` consumes one layer and
`flush` consumes all remaining records. Both paths submit instances to the current color target via `Renderer2D`. HUD
and GUI own separate pages. Each scene keeps its own last successful submission, including the editor preview.

`DrawWriter` packs 2,048 instances per page. Each 128-byte record contains bounds, parameters, pixel clip, four colors,
affine transform, tint and material details. Transforms and rectangular clips preserve batching. Atlases and images
share eight view/sampler slots. Page boundaries, slot overflow and changes to effect uniforms start new batches. The
`ui_instance` shaders cover shapes, arcs, shadows, rotated images, MSDF and text effects. Minecraft glyphs use the same
sources with `VANILLA_GLYPH` and the vanilla vertex format.

Create, use and close scenes on the render thread. Each buffer manager has a 64 MiB GPU budget. Identical pages stay
resident. Changed pages upload once before the pass opens. Fences allow nonblocking retirement.
`Renderer2DStats` reports draws, instance uploads, reuse and CPU timings for the last successful submission.
`TextMetrics` measures on the CPU and `TextLayoutCache` caches glyph layout.

## Shared world labels

`Render2DEvent.Level` owns one lazy shared `LayerQueue2D`. Crystal Aura, TNT Timer, Logout Spots, Name Tags and ESP 2D
share its text metrics, geometry and draw backend. The event bus manages the render scope and flushes before returning
to `MixinGuiRenderer` for vanilla level GUI rendering. Cleanup runs even when submission fails; the scheduler's GPU
resources follow `RendererManager` shutdown.

Within `safeEventHandler<Render2DEvent.Level> { event -> ... }`, use `event.textMetrics` to measure and `event.canvas`
to submit. Each read of `event.canvas` reserves the next layer, preserving module and label order. Keep the returned
canvas for related primitives; read it again for a later layer. These APIs are only valid during that event's dispatch.
Modules must not clear or close the shared backend. Call `event.flush()` before blur, target changes, vanilla or
external draws. Name Tags uses this barrier before its background blur. HUD and screen UI keep their own render scopes.

## Items and block previews on Canvas

Use `canvas.addItem(stack, x, y, size = 16f)` or `canvas.addBlock(block, x, y, size = 16f)`. The UI DSL exposes the same
operations as `Item(...)` and `Block(...)`. Positions and sizes use Canvas coordinates; items follow the same layers,
affine transforms, tint and scissor as shapes and text. `owner` and `seed` preserve entity-dependent item models.
`decorations = true` adds the vanilla durability/cooldown geometry and a Canvas-font count with a shadow; `countText`
optionally overrides the count. Blocks use their inventory item model, including resource-pack overrides; blocks without
an item form produce no icon. This is not an arbitrary world BlockState renderer.

Commands snapshot the stack when recorded. Persistent UI must recompose when the stack/components/count change. Every
flush resolves `ItemModelResolver` in GUI display context, then uses vanilla `GuiItemAtlas` or
`OversizedItemRenderer` to prepare textures before opening the Canvas pass. Raster resolution follows the largest
requested item size in each batch, so enlarged Canvas items are not stretched from a fixed 16px render. Foil and
animated models retain vanilla rendering behavior. Atlas UVs are never stored in retained geometry. The shader converts
premultiplied atlas samples to straight alpha, including Canvas tint/fade. Resource reloads, GUI-scale changes and
requested raster-size changes invalidate item textures; the scheduler closes them at shutdown. Inventory HUD, Target HUD
equipment, registry item/block previews and the island scaffold icon use this path instead of deferred
`GuiGraphicsExtractor` item overlays.

### Deferred properties and geometry

Import the DSL from `com.github.epsilon.gui.lib` and transforms from `graphics.render2d`:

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

Reads in `Transform`, `Clip` and `Paint` invalidate only their property phase. `CacheDraw` observes geometry
dependencies independently and allows primitives and drawing containers, excluding composition, input and viewport
declarations. Reads directly in the composition retain normal recomposition semantics. `Paint` multiplies each
primitive's RGBA; it is not offscreen group opacity. Input uses inverse transforms, and frame callbacks and animation
clocks continue when geometry is reused.

## License

* **Lumin Graphics** is licensed under the [GNU General Public License v3.0](LICENSE).

---

Copyright © 2026 NekoyaHouse.
