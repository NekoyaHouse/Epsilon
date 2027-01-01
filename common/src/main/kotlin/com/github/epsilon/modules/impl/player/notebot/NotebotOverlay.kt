package com.github.epsilon.modules.impl.player.notebot

import com.github.epsilon.events.impl.Render2DEvent
import com.github.epsilon.events.impl.Render3DEvent
import com.github.epsilon.kernel.render.WorldToScreen
import com.github.epsilon.settings.SettingHost
import com.github.epsilon.settings.group
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.NoteBlock
import net.minecraft.world.phys.Vec3
import java.awt.Color

internal class NotebotOverlay(host: SettingHost) {
    private val render = host.settingGroup("Render")
    private val renderText by host.boolSetting("Render Text", true).group(render)
    private val scale by host.doubleSetting("Note Text Scale", 1.5, 0.1..4.0, 0.1, { renderText }).group(render)
    private val renderBoxes by host.boolSetting("Render Boxes", true).group(render)
    private val showScanned by host.boolSetting("Show Scanned Noteblocks", false, { renderBoxes }).group(render)

    private inner class Colors(host: SettingHost, name: String, color: Color, scanned: Boolean = false) {
        val sides by host.colorSetting(
            "$name Side Color",
            Color(color.red, color.green, color.blue, if (scanned) 30 else 10)
        ).group(render)
        val lines by host.colorSetting("$name Line Color", color).group(render)
    }

    private val untuned = Colors(host, "Untuned", Color(204, 0, 0))
    private val tuned = Colors(host, "Tuned", Color(0, 204, 0))
    private val hit = Colors(host, "Hit", Color(255, 153, 0))
    private val scanned = Colors(host, "Scanned", Color.YELLOW, true)

    fun boxes(event: Render3DEvent, level: ClientLevel, plan: NoteBlockPlan, targets: List<BlockPos>) {
        if (!renderBoxes) return
        if (showScanned) {
            for (pos in plan.scanned.keys) {
                if (level.getBlockState(pos).block == Blocks.NOTE_BLOCK) drawBox(event, pos, scanned)
            }
            return
        }
        for ([target, pos] in plan.blocks) {
            val state = level.getBlockState(pos)
            if (state.block != Blocks.NOTE_BLOCK) continue
            val colors = when {
                pos in targets -> hit
                state.getValue(NoteBlock.NOTE) == target.pitch -> tuned
                else -> untuned
            }
            drawBox(event, pos, colors)
        }
    }

    private fun drawBox(event: Render3DEvent, pos: BlockPos, colors: Colors) {
        event.renderer.box(pos, colors.sides, colors.lines)
    }

    fun labels(event: Render2DEvent.Level, level: ClientLevel, plan: NoteBlockPlan) {
        if (!renderText) return
        val canvas = event.canvas
        val metrics = event.textMetrics
        for (pos in plan.blocks.values) {
            val state = level.getBlockState(pos)
            if (state.block != Blocks.NOTE_BLOCK) continue
            val anchor = Vec3.atCenterOf(pos)
            val projected = WorldToScreen.calcWorld2Screen(anchor) ?: continue
            val size = WorldToScreen.calcScale(anchor) * scale.toFloat() * 3.2f
            if (!projected.x.isFinite() || !projected.y.isFinite() || !size.isFinite() || size <= 0f) continue
            val pitch = state.getValue(NoteBlock.NOTE).toString()
            val hits = plan.remaining[pos]?.let { " -$it" }.orEmpty()
            val pitchWidth = metrics.getWidth(pitch, size)
            val x = projected.x - (pitchWidth + metrics.getWidth(hits, size)) * 0.5f
            val y = projected.y - metrics.getHeight(size) * 0.5f
            canvas.addText(pitch, x, y, size, Color.GREEN)
            if (hits.isNotEmpty()) canvas.addText(hits, x + pitchWidth, y, size, Color.RED)
        }
    }
}
