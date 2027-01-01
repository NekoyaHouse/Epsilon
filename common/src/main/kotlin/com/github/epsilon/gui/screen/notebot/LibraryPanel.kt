package com.github.epsilon.gui.screen.notebot

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.assets.i18n.TranslateComponent
import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.gui.lib.compose.*
import com.mojang.blaze3d.platform.InputConstants
import java.awt.Color
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.nameWithoutExtension
import com.github.epsilon.assets.i18n.EpsilonTranslations.Notebot as Labels
import com.github.epsilon.graphics.text.IconMapping as Icons
import com.github.epsilon.gui.theme.MD3Theme as Theme

@Composable
internal fun LibraryPanel(library: SongLibrary, compact: Boolean, close: () -> Unit) {
    SideEffect { library.setVisibleRows(if (compact) 4 else 6) }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().height(if (compact) 76.dp else 84.dp).padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SongButton(Icons.ARROW_BACK, Labels.BACK, action = close)
            Text(Labels.LIBRARY.getTranslatedName(), if (compact) 22f else 26f, Theme.TEXT_PRIMARY)
            val count = library.visible.size
            Text(
                if (compact || count == library.total) "$count" else "$count / ${library.total}",
                14f, Theme.ON_SECONDARY_CONTAINER,
                Modifier.height(26.dp).background(Theme.SECONDARY_CONTAINER, 13.dp),
                horizontalInset = 10.dp
            )
            Spacer(Modifier.weight(1f))
            SongButton(
                Icons.FOLDER_OPEN, Labels.FOLDER, showLabel = !compact, background = Theme.SECONDARY_CONTAINER,
                foreground = Theme.ON_SECONDARY_CONTAINER, action = library::openFolder
            )
            SongButton(Icons.REFRESH, Labels.REFRESH, enabled = !library.refreshing, action = library::refresh)
        }
        if (compact) {
            Column(Modifier.fillMaxWidth().weight(1f).padding(20.dp, 0.dp, 20.dp, 20.dp)) {
                Browser(library, Modifier.fillMaxWidth().weight(1f), compact = true)
                Spacer(Modifier.height(16.dp))
                Player(library, Modifier.fillMaxWidth().height(136.dp), compact = true)
            }
        } else {
            Row(
                Modifier.fillMaxWidth().weight(1f).padding(24.dp, 0.dp, 24.dp, 24.dp),
                horizontalArrangement = Arrangement.spacedBy(28.dp)
            ) {
                Browser(library, Modifier.weight(1f).fillMaxHeight(), compact = false)
                Player(library, Modifier.width(344.dp).fillMaxHeight(), compact = false)
            }
        }
    }
}

@Composable
private fun Browser(library: SongLibrary, modifier: Modifier, compact: Boolean) {
    Column(modifier) {
        SearchBar(library)
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.fillMaxWidth().height(36.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            for (filter in SongFilter.entries) {
                val selected = filter == library.filter
                SongButton(
                    if (selected) Icons.CHECK else null, filter.label, Modifier.height(36.dp),
                    showLabel = true, iconSize = 18f, chip = true,
                    background = if (selected) Theme.SECONDARY_CONTAINER else null,
                    foreground = if (selected) Theme.ON_SECONDARY_CONTAINER else Theme.TEXT_SECONDARY
                ) { library.filterBy(filter) }
            }
            Spacer(Modifier.weight(1f))
            val label = if (library.playing?.preview == true) Labels.RANDOM_PREVIEW else Labels.RANDOM
            SongButton(
                Icons.SHUFFLE, label, Modifier.height(36.dp), showLabel = true, iconSize = 20f,
                foreground = Theme.PRIMARY, enabled = library.visible.isNotEmpty(), action = library::shuffle
            )
        }
        Spacer(Modifier.height(if (compact) 12.dp else 16.dp))
        val files = library.visible
        if (files.isEmpty() || library.folderError) {
            EmptyState(library)
        } else {
            FixedLazyColumn(
                Modifier.fillMaxWidth().weight(1f),
                count = files.size, visibleCount = library.rows, itemHeight = 64.dp, gap = 4.dp,
                scroll = library.scroll, scrollBy = library::scrollBy, itemKey = { files[it] }
            ) { index -> SongRow(library, index, files[index]) }
        }
    }
}

@Composable
private fun SearchBar(library: SongLibrary) {
    val field = library.search
    val host = LocalScene.current
    val focused = observe { field.isFocused() }
    val empty = observe { field.isEmpty() }
    val hover = rememberHoverState()
    val background = Theme.hoverSurface(Theme.SURFACE_CONTAINER_HIGH, Theme.ON_SURFACE, if (hover.hovered) 1f else 0f)
    Row(
        Modifier.fillMaxWidth().height(52.dp).hoverable(hover)
            .events(
                Events(
                    focusId = field, press = { _, _ -> },
                    focus = { if (it) field.focus() else field.blur() },
                    key = field::keyPressed, text = field::insertText,
                )
            )
            .background(background, 26.dp)
            .then(if (focused) Modifier.border(2.dp, Theme.PRIMARY, 26.dp) else Modifier)
            .padding(16.dp, 0.dp, 6.dp, 0.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.SEARCH, 23f, if (focused) Theme.PRIMARY else Theme.TEXT_SECONDARY)
        Canvas(Modifier.weight(1f).fillMaxHeight()) { line ->
            val text = field.getText()
            val caret = textMetrics.getWidth(text.take(field.safeCursor()), 17f)
            val offset = if (focused) (caret + 2f - line.width).coerceAtLeast(0f) else 0f
            val start = line.x - offset
            val hintInset = if (focused && text.isEmpty()) 4f else 0f
            val display = text.ifEmpty { Labels.SEARCH.getTranslatedName() }
            caption(
                line.copy(x = start + hintInset, width = line.width + offset - hintInset), display, 17f,
                if (text.isEmpty()) Theme.TEXT_SECONDARY else Theme.TEXT_PRIMARY, Alignment.CenterStart
            )
            if (focused) addRect(start + caret, line.y + 15f, 1.8f, 22f, Theme.PRIMARY)
        }
        if (!empty) SongButton(Icons.CLOSE, Labels.CLEAR_SEARCH) {
            field.clear()
            host.focus(host.root.findFocus(field))
        }
    }
}

@Composable
private fun EmptyState(library: SongLibrary) {
    val empty = library.total == 0
    val title = when {
        library.refreshing -> Labels.LOADING
        library.folderError -> Labels.FOLDER_ERROR
        empty -> Labels.EMPTY_TITLE
        else -> Labels.NO_MATCH
    }
    Column(
        Modifier.fillMaxWidth().weight(1f),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(if (empty) Icons.LIBRARY_MUSIC else Icons.SEARCH_OFF, 52f, Theme.PRIMARY)
        Text(title.getTranslatedName(), 21f, Theme.TEXT_PRIMARY)
        when {
            library.refreshing -> Unit
            library.folderError -> SongButton(
                Icons.REFRESH,
                Labels.REFRESH,
                showLabel = true,
                action = library::refresh
            )

            empty -> {
                Text(Labels.EMPTY.getTranslatedName(), 15f, Theme.TEXT_SECONDARY)
                SongButton(
                    Icons.FOLDER_OPEN, Labels.FOLDER, showLabel = true, background = Theme.PRIMARY,
                    foreground = Theme.ON_PRIMARY, action = library::openFolder
                )
            }

            else -> SongButton(
                Icons.CLOSE, Labels.CLEAR_FILTERS, showLabel = true, foreground = Theme.PRIMARY,
                action = library::resetFilters
            )
        }
    }
}

@Composable
private fun SongRow(library: SongLibrary, index: Int, file: Path) {
    val hover = rememberHoverState()
    val selected = library.cursor == index
    val current = library.playing?.takeIf { it.file == file }
    val active = current != null
    val nbs = file.extension.equals("nbs", true)
    val highlight = motion(if (hover.hovered) 1f else 0f, 120L)
    val titleColor = if (selected) Theme.ON_SECONDARY_CONTAINER else Theme.TEXT_PRIMARY
    Row(
        Modifier.fillMaxSize().hoverable(hover).clickable { library.select(index) }
            .drawBehind {
                if (selected) fill(it, Theme.SECONDARY_CONTAINER, 16f)
                if (highlight > 0f) fill(it, Theme.hoverLayer(titleColor, highlight), 16f)
            }
            .padding(12.dp, 0.dp, 8.dp, 0.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val leading = when {
            active -> Icons.EQUALIZER
            nbs -> Icons.PIANO
            else -> Icons.MUSIC_NOTE
        }
        val bg = if (active) Theme.PRIMARY else if (nbs) Theme.PRIMARY_CONTAINER else Theme.TERTIARY_CONTAINER
        val fg = if (active) Theme.ON_PRIMARY else if (nbs) Theme.ON_PRIMARY_CONTAINER else Theme.ON_TERTIARY_CONTAINER
        Icon(leading, 23f, fg, Modifier.size(40.dp).background(bg, 12.dp))
        Spacer(Modifier.width(14.dp))
        val title = file.nameWithoutExtension
        val name = Modifier.weight(1f).fillMaxHeight()
        if (hover.hovered || selected) MarqueeText(name, title, 17f, titleColor)
        else Text(title, 17f, titleColor, name, Alignment.CenterStart, ellipsis = true)
        Text(file.extension.uppercase(), 13f, if (selected) titleColor else Theme.TEXT_SECONDARY, Modifier.width(60.dp))
        for (preview in listOf(true, false)) {
            val thisMode = current?.preview == preview
            val pause = thisMode && current.state != Labels.PAUSED
            val label = when {
                pause -> Labels.PAUSE
                thisMode -> Labels.RESUME
                preview -> Labels.PREVIEW
                else -> Labels.PLAY
            }
            val glyph = if (pause) Icons.PAUSE else if (preview) Icons.HEADPHONES else Icons.PLAY_ARROW
            SongButton(glyph, label, foreground = if (!preview || thisMode) Theme.PRIMARY else titleColor) {
                library.select(index)
                library.play(file, preview)
            }
        }
    }
}

@Composable
internal fun SongButton(
    glyph: String?, label: TranslateComponent,
    modifier: Modifier = Modifier, showLabel: Boolean = false, iconSize: Float = 23f,
    foreground: Color = Theme.TEXT_SECONDARY, background: Color? = null,
    enabled: Boolean = true, chip: Boolean = false, action: () -> Unit
) {
    val hover = rememberHoverState()
    var down by remember { mutableStateOf(false) }
    val title = label.getTranslatedName()
    if (!showLabel) BindTooltip(hover, hover.hovered, title)
    val strength = motion(if (!enabled) 0f else if (down) 1.5f else if (hover.hovered) 1f else 0f, 100L)
    val color = if (enabled) foreground else Theme.withAlpha(Theme.ON_SURFACE, 97)
    val size = if (showLabel) Modifier.height(44.dp) else Modifier.size(44.dp)
    val radius = if (chip) 10f else 50f
    Box(
        modifier.then(size).hoverable(hover).drawBehind { area ->
            if (background != null) fill(
                area,
                if (enabled) background else Theme.withAlpha(Theme.ON_SURFACE, 30),
                radius
            )
            if (chip && background == null) innerOutline(area, radius, 1f, Theme.OUTLINE)
            if (strength > 0f) fill(area, Theme.stateLayer(color, strength / 1.5f, 31), radius)
        },
        contentAlignment = Alignment.Center,
        events = if (!enabled) null else Events(
            acceptsPress = { it == InputConstants.MOUSE_BUTTON_LEFT },
            press = { _, _ -> down = true }, release = { down = false }, click = action
        )
    ) {
        Row(
            Modifier.padding(horizontal = if (!showLabel) 0.dp else if (chip || background == null) 12.dp else 18.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            if (glyph != null) Icon(glyph, iconSize, color)
            if (showLabel) Text(title, 15f, color, fontLoader = StaticFontLoader.DEFAULT_BOLD)
        }
    }
}
