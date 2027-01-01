package com.github.epsilon.gui.screen.notebot

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.graphics.render2d.Canvas2D
import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.modules.impl.player.notebot.Notebot
import net.minecraft.SharedConstants.TICKS_PER_SECOND
import java.awt.Color
import kotlin.io.path.extension
import kotlin.io.path.nameWithoutExtension
import kotlin.math.cos
import kotlin.math.sin
import com.github.epsilon.assets.i18n.EpsilonTranslations.Notebot as Labels
import com.github.epsilon.graphics.text.IconMapping as Icons
import com.github.epsilon.gui.theme.MD3Theme as Theme

@Composable
internal fun Player(library: SongLibrary, modifier: Modifier, compact: Boolean) {
    val current = library.playing
    val file = current?.file ?: library.selected
    val paused = current?.state == Labels.PAUSED
    val preview = current?.preview == true
    val background = if (Theme.isLightTheme()) Theme.SURFACE_CONTAINER_LOWEST else Theme.SURFACE_CONTAINER
    val surface = modifier.background(background, 24.dp)
    val title = current?.title ?: file?.nameWithoutExtension ?: Labels.IDLE.getTranslatedName()
    val subtitle = listOfNotNull(current?.author?.takeIf { it.isNotBlank() }, file?.extension?.uppercase())
        .joinToString(" · ")
    val error = library.error

    @Composable
    fun Metadata(modifier: Modifier) {
        val alignment = if (compact) Alignment.CenterStart else Alignment.Center
        Column(modifier) {
            MarqueeText(
                Modifier.fillMaxWidth().height(34.dp), title, if (compact) 18f else 24f, Theme.TEXT_PRIMARY,
                fontLoader = StaticFontLoader.DEFAULT_BOLD, alignment = alignment
            )
            MarqueeText(
                Modifier.fillMaxWidth().height(26.dp).descriptionTooltip(library, error),
                error ?: subtitle, 15f, if (error == null) Theme.TEXT_SECONDARY else Theme.ERROR, alignment = alignment
            )
        }
    }

    @Composable
    fun Transport() {
        val files = library.visible
        val enabled = files.size > 1 || (current != null && files.size == 1 && files.first() != file)
        SongButton(Icons.SKIP_PREVIOUS, Labels.PREVIOUS, enabled = enabled) { library.skip(-1) }
        val pause = current != null && !paused
        val label = if (pause) Labels.PAUSE else if (paused) Labels.RESUME else Labels.PLAY
        SongButton(
            if (pause) Icons.PAUSE else Icons.PLAY_ARROW, label,
            if (compact) Modifier.size(56.dp) else Modifier.size(84.dp, 68.dp),
            iconSize = if (compact) 30f else 38f, background = Theme.PRIMARY,
            foreground = Theme.ON_PRIMARY, enabled = file != null, action = library::toggle
        )
        SongButton(Icons.SKIP_NEXT, Labels.NEXT, enabled = enabled) { library.skip(1) }
    }

    @Composable
    fun SwitchMode(modifier: Modifier = Modifier) {
        SongButton(
            if (preview) Icons.PIANO else Icons.HEADPHONES,
            if (preview) Labels.PLAY_BLOCKS else Labels.PREVIEW,
            modifier,
            showLabel = !compact,
            iconSize = 21f,
            background = if (compact) null else Theme.SECONDARY_CONTAINER,
            foreground = if (compact) Theme.TEXT_SECONDARY else Theme.ON_SECONDARY_CONTAINER,
            enabled = file != null
        ) { if (file != null) library.play(file, !preview) }
    }

    @Composable
    fun Stop(modifier: Modifier = Modifier) {
        SongButton(
            Icons.STOP, Labels.STOP, modifier, showLabel = !compact,
            background = if (compact) null else Theme.SURFACE_CONTAINER_HIGHEST,
            enabled = current != null, action = library::stop
        )
    }

    if (compact) {
        Column(surface.padding(16.dp, 12.dp)) {
            Row(Modifier.fillMaxWidth().height(68.dp), verticalAlignment = Alignment.CenterVertically) {
                Metadata(Modifier.weight(1f).padding(0.dp, 0.dp, 8.dp, 0.dp))
                SwitchMode()
                Transport()
                Stop()
            }
            Timeline(current, file != null && error == null)
        }
    } else {
        Column(surface.padding(20.dp)) {
            val playing = current?.state == Labels.PLAYING || current?.state == Labels.PREVIEWING
            val arm = motion(if (playing || paused) 1f else 0f, 360L)
            Canvas(Modifier.fillMaxWidth().weight(1f)) { turntable(it, arm, Notebot.elapsedTicks) }
            Spacer(Modifier.height(16.dp))
            Metadata(Modifier.fillMaxWidth())
            Spacer(Modifier.height(12.dp))
            Timeline(current, file != null && error == null)
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth().height(72.dp),
                Arrangement.spacedBy(22.dp, Alignment.CenterHorizontally), Alignment.CenterVertically
            ) { Transport() }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().height(40.dp), Arrangement.spacedBy(12.dp)) {
                SwitchMode(Modifier.weight(1.55f))
                Stop(Modifier.weight(1f))
            }
        }
    }
}

private fun timestamp(seconds: Int) = "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"

/** 加载、调音和复查都没有可靠的时间进度。进入演奏后只跟随客户端实际播放的 tick。 */
@Composable
private fun Timeline(current: Notebot.Playback?, hasFile: Boolean) {
    val duration = current?.durationTicks ?: 0
    val state = current?.state
    val waiting = state == Labels.LOADING || state == Labels.TUNING || state == Labels.AIM || state == Labels.CHECKING
    val status = when {
        current == null -> if (hasFile) Labels.READY.getTranslatedName() else ""
        state == Labels.TUNING -> Labels.TUNING_LEFT.getTranslatedName().format(current.remainingBlocks)
        else -> current.state.getTranslatedName()
    }
    val end = if (duration == 0) "–:––" else timestamp(Math.ceilDiv(duration, TICKS_PER_SECOND))
    Canvas(Modifier.fillMaxWidth().height(44.dp)) { box ->
        val track = box.copy(y = box.y + 6f, height = 6f)
        val tick = Notebot.elapsedTicks.coerceIn(0, duration)
        val progress = if (duration > 0) track.width * tick / duration else 0f
        val offset = if (progress > 0f) progress + 4f else 0f
        if (offset < track.width) {
            val rest = track.copy(x = track.x + offset, width = track.width - offset)
            fill(rest, Theme.SURFACE_CONTAINER_HIGHEST, 3f)
        }
        if (waiting) {
            val phase = (System.nanoTime() % 1_600_000_000L) / 1_600_000_000f
            val slide = 0.5f - 0.5f * cos(phase * 2f * Math.PI.toFloat())
            fill(track.copy(x = track.x + slide * track.width * 0.72f, width = track.width * 0.28f), Theme.PRIMARY, 3f)
        } else if (duration > 0) {
            if (progress > 0f) fill(track.copy(width = progress), Theme.PRIMARY, 3f)
            if (offset < track.width - 5f) addRoundRect(track.right() - 5f, track.y + 1f, 4f, 4f, 2f, Theme.PRIMARY)
        }
        val line = box.copy(y = box.y + 20f, height = 24f)
        caption(line, timestamp(tick / TICKS_PER_SECOND), 14f, Theme.TEXT_SECONDARY, Alignment.CenterStart)
        caption(line, status, 15f, Theme.PRIMARY)
        caption(line, end, 14f, Theme.TEXT_SECONDARY, Alignment.CenterEnd)
    }
}

private fun Canvas2D.turntable(area: Bounds, arm: Float, tick: Int) {
    val base = Theme.PRIMARY_CONTAINER
    val accent = Theme.TERTIARY_CONTAINER
    addRoundRectGradient(
        area.x, area.y, area.width, area.height, 18f, 18f, 18f, 18f,
        base, Theme.lerp(base, accent, 0.3f), accent, Theme.lerp(base, accent, 0.7f)
    )
    val x = area.x + area.width * 0.41f
    val y = area.y + area.height * 0.5f
    val r = area.height * 0.415f
    val vinyl = Theme.lerp(Color.BLACK, base, if (Theme.isLightTheme()) 0.14f else 0.36f)
    val ink = Theme.ON_PRIMARY_CONTAINER
    fun disc(cx: Float, cy: Float, radius: Float, color: Color) =
        addRoundRect(cx - radius, cy - radius, 2 * radius, 2 * radius, radius, color)
    addShadow(x - r, y - r + 4f, 2 * r, 2 * r, r, 12f, Theme.shadow(100))
    disc(x, y, r, vinyl)
    val shine = Theme.withAlpha(Color.WHITE, 24)
    for (side in -1..1 step 2) {
        addTriangle(x, y, x + side * r * 0.28f, y - side * r * 0.93f, x + side * r * 0.76f, y - side * r * 0.6f, shine)
    }
    repeat(9) { index ->
        val radius = r * (0.46f + index * 0.06f)
        addOutline(x - radius, y - radius, radius * 2, radius * 2, radius, 1f, shine)
    }
    disc(x, y, r * 0.36f, Theme.PRIMARY)
    caption(Bounds(x - 22f, y - 22f, 44f, 44f), Icons.MUSIC_NOTE, 34f, Theme.ON_PRIMARY, icon = true)
    val angle = tick * (2f * Math.PI.toFloat() / (4 * TICKS_PER_SECOND))
    val marker = if (Theme.isLightTheme()) Theme.TERTIARY_CONTAINER else Theme.TERTIARY
    disc(x + cos(angle) * r * 0.82f, y + sin(angle) * r * 0.82f, 3.5f, marker)

    val pivotX = area.right() - 38f
    val pivotY = area.y + 42f
    val tipX = pivotX - 12f - 70f * arm
    val tipY = pivotY + 122f - 32f * arm
    val rod = if (Theme.isLightTheme()) Theme.SECONDARY else Theme.ON_SECONDARY_CONTAINER
    addTriangle(pivotX - 3f, pivotY, pivotX + 3f, pivotY, tipX - 3f, tipY, rod)
    addTriangle(pivotX + 3f, pivotY, tipX + 3f, tipY, tipX - 3f, tipY, rod)
    disc(pivotX, pivotY, 16f, ink)
    disc(pivotX, pivotY, 8f, accent)
    addRoundRect(tipX - 7f, tipY - 9f, 14f, 21f, 5f, Theme.TERTIARY)
}
