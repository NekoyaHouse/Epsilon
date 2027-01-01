package com.github.epsilon.gui.screen.notebot

import androidx.compose.runtime.*
import com.github.epsilon.Constants
import com.github.epsilon.assets.i18n.EpsilonTranslations.Notebot as Labels
import com.github.epsilon.assets.i18n.TranslateComponent
import com.github.epsilon.gui.lib.control.UiTextField
import com.github.epsilon.modules.impl.player.notebot.Notebot
import com.mojang.blaze3d.Blaze3D
import net.minecraft.util.Util
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import kotlin.io.path.extension
import kotlin.io.path.name
import kotlin.random.Random

internal enum class SongFilter(val extension: String?, val label: TranslateComponent) {
    All(null, Labels.ALL),
    Nbs("nbs", Labels.NBS),
    Txt("txt", Labels.TXT)
}

internal class SongLibrary {
    val search = UiTextField(255)
    private var query = ""
    private var songs by mutableStateOf<List<Path>>(emptyList(), referentialEqualityPolicy())
    private var lastReport: String? = null
    private var scan by mutableStateOf<CompletableFuture<List<Path>>?>(null)
    val refreshing get() = scan != null
    var folderError by mutableStateOf(false)
        private set
    val total get() = songs.size
    var filter by mutableStateOf(SongFilter.All)
        private set
    var visible by mutableStateOf<List<Path>>(emptyList(), referentialEqualityPolicy())
        private set
    var cursor by mutableIntStateOf(-1)
        private set
    val selected get() = visible.getOrNull(cursor)
    var scroll by mutableFloatStateOf(0f)
        private set
    var rows by mutableIntStateOf(6)
        private set
    var playing by mutableStateOf<Notebot.Playback?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    fun refresh() {
        if (!refreshing) scan = CompletableFuture.supplyAsync(Notebot::scanSongs, Util.nonCriticalIoPool())
    }

    fun close() {
        scan?.cancel(false)
        scan = null
    }

    fun openFolder() = Blaze3D.openPath(Notebot.directory)

    /** 只在客户端线程接收结果。布局变化和输入不会触发磁盘访问。 */
    fun sync() {
        val next = Notebot.playback()
        if (next != null && next.file != playing?.file) {
            val index = visible.indexOf(next.file)
            if (index >= 0) select(index)
        }
        playing = next
        if (lastReport != Notebot.lastError) {
            lastReport = Notebot.lastError
            error = lastReport
        }
        val task = scan
        if (task != null && task.isDone) {
            scan = null
            try {
                songs = task.join()
                folderError = false
            } catch (e: CompletionException) {
                Constants.LOGGER.warn("Could not refresh Notebot songs", e.cause)
                songs = emptyList()
                folderError = true
            }
            rebuild()
        }
        if (search.getText() != query) rebuild()
    }

    fun filterBy(value: SongFilter) {
        filter = value
        rebuild()
    }

    fun resetFilters() {
        search.clear()
        filterBy(SongFilter.All)
    }

    private fun rebuild() {
        val keep = selected ?: playing?.file
        query = search.getText()
        val term = query.trim()
        val extension = filter.extension
        visible = if (term.isEmpty() && extension == null) songs else songs.filter {
            (extension == null || it.extension.equals(extension, true)) && it.name.contains(term, true)
        }
        select(visible.indexOf(keep).coerceAtLeast(0))
    }

    fun setVisibleRows(count: Int) {
        if (rows == count) return
        rows = count
        select(cursor)
    }

    fun select(index: Int) {
        val target = index.coerceAtLeast(0).coerceAtMost(visible.lastIndex)
        if (target != cursor) error = null
        cursor = target
        scroll = if (cursor < 0) 0f else scroll.coerceIn(cursor - rows + 1f, cursor.toFloat())
        scrollBy(0f)
    }

    fun scrollBy(delta: Float) {
        scroll = (scroll + delta).coerceIn(0f, (visible.size - rows).coerceAtLeast(0).toFloat())
    }

    fun play(file: Path, preview: Boolean, restart: Boolean = false) {
        if (!restart && file == playing?.file && preview == playing?.preview) {
            Notebot.setPaused(!Notebot.paused)
        } else {
            Notebot.load(file, preview)
            // 重新尝试时，即使错误文案相同也要在新选中的曲目下显示。
            error = Notebot.lastError
        }
        sync()
    }

    fun toggle() {
        val current = playing
        if (current != null) play(current.file, current.preview)
        else selected?.let { play(it, false) }
    }

    fun skip(delta: Int) {
        if (visible.isEmpty()) return
        val index = visible.indexOf(playing?.file)
        val target = if (index >= 0) index + delta else if (playing == null) cursor + delta else cursor
        select(target.mod(visible.size))
        playing?.let { play(visible[cursor], it.preview) }
    }

    fun shuffle() {
        if (visible.isEmpty()) return
        val current = visible.indexOf(playing?.file)
        val index = if (current >= 0 && visible.size > 1) {
            (current + Random.nextInt(1, visible.size)).mod(visible.size)
        } else Random.nextInt(visible.size)
        select(index)
        play(visible[index], playing?.preview == true, restart = true)
    }

    fun stop() {
        Notebot.stop()
        sync()
    }
}
