package com.github.epsilon.modules.impl.player.notebot

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.nameWithoutExtension
import kotlin.math.roundToInt

internal enum class Instrument {
    HARP,
    BASEDRUM,
    SNARE,
    HAT,
    BASS,
    FLUTE,
    BELL,
    GUITAR,
    CHIME,
    XYLOPHONE,
    IRON_XYLOPHONE,
    COW_BELL,
    DIDGERIDOO,
    BIT,
    BANJO,
    PLING,
    TRUMPET,
    TRUMPET_EXPOSED,
    TRUMPET_OXIDIZED,
    TRUMPET_WEATHERED,
    NONE;

    override fun toString(): String = name.replace('_', ' ')
}

internal data class Note(val instrument: Instrument?, val pitch: Int)

internal data class Song(
    val title: String,
    val author: String,
    val notes: Map<Int, Set<Note>>,
    val requirements: Set<Note>,
    val skipped: Int,
) {
    val lastTick = notes.keys.max()
}

/** 加载前在客户端线程复制设置；空映射保留原乐器，null 表示仅匹配音高。 */
internal data class SongOptions(
    val instruments: Map<Instrument, Instrument>? = emptyMap(),
    val transpose: Boolean = false,
    val polyphonic: Boolean = true,
)

internal object SongDecoder {
    private const val MAX_BYTES = 16 * 1024 * 1024
    private const val MAX_NOTES = 500_000

    // NBS 的贝斯、打击乐与吉他序号与 TXT 不同，不能直接使用枚举下标。
    private val nbsInstruments = listOf(
        Instrument.HARP, Instrument.BASS, Instrument.BASEDRUM, Instrument.SNARE,
        Instrument.HAT, Instrument.GUITAR, Instrument.FLUTE, Instrument.BELL,
        Instrument.CHIME, Instrument.XYLOPHONE, Instrument.IRON_XYLOPHONE, Instrument.COW_BELL,
        Instrument.DIDGERIDOO, Instrument.BIT, Instrument.BANJO, Instrument.PLING,
    )

    private val extensions = setOf("nbs", "txt")

    fun supports(path: Path): Boolean = path.extension.lowercase() in extensions &&
            Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)

    fun read(path: Path, options: SongOptions): Song {
        require(supports(path)) { "Unsupported song file" }
        val data = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { it.readNBytes(MAX_BYTES + 1) }
        require(data.size <= MAX_BYTES) { "Song file exceeds 16 MiB" }
        val song = Builder(path.nameWithoutExtension, options)
        when (path.extension.lowercase()) {
            "txt" -> song.readText(data.toString(Charsets.UTF_8).removePrefix("\uFEFF"))
            "nbs" -> song.readNbs(ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN))
        }
        return song.build()
    }

    private class Builder(private val fileName: String, private val options: SongOptions) {
        private var title = ""
        private var author = ""
        private var skipped = 0
        private var count = 0
        private val notes = linkedMapOf<Int, MutableSet<Note>>()
        private val requirements = linkedSetOf<Note>()

        fun build(): Song {
            require(notes.isNotEmpty()) { "No playable notes" }
            return Song(title.ifBlank { fileName }.take(128), author.take(128), notes, requirements, skipped)
        }

        private fun add(tick: Int, pitch: Int, instrument: Instrument?) {
            if (tick < 0 || tick == Int.MAX_VALUE || instrument == null || instrument == Instrument.NONE ||
                (pitch !in 0..24 && !options.transpose)
            ) {
                skipped++
                return
            }
            val level = when {
                pitch < 0 -> Math.floorMod(pitch, 12)
                pitch > 24 -> 13 + (pitch - 13) % 12
                else -> pitch
            }
            val mapped = options.instruments?.let { map ->
                map[instrument]?.takeUnless { it == Instrument.NONE } ?: instrument
            }
            val chord = notes.getOrPut(tick) { linkedSetOf() }
            if (!options.polyphonic && chord.isNotEmpty()) return
            val note = Note(mapped, level)
            if (chord.add(note)) {
                require(++count <= MAX_NOTES) { "Too many notes" }
                requirements.add(note)
            }
        }

        fun readText(text: String) {
            for (raw in text.lineSequence()) {
                val line = raw.trim()
                when {
                    line.startsWith("// Name:") -> title = line.substringAfter(':').trim()
                    line.startsWith("// Author:") -> author = line.substringAfter(':').trim()
                    line.isBlank() || line.startsWith("//") -> continue
                    else -> {
                        val parts = line.split(':', limit = 4)
                        val tick = parts[0].trim().toIntOrNull()
                        val pitch = parts.getOrNull(1)?.trim()?.toIntOrNull()
                        val id = if (parts.size == 2) 0 else parts.getOrNull(2)?.trim()?.toIntOrNull()
                        if (tick == null || pitch == null || id == null || parts.size > 3) {
                            skipped++
                            continue
                        }
                        add(tick, pitch, Instrument.entries.getOrNull(id))
                    }
                }
            }
        }

        // https://opennbs.org/nbs — 旧格式以曲长开头，新格式先写 0、版本和首个自定义乐器编号。
        fun readNbs(input: ByteBuffer) = with(input) {
            val version = if (u16() == 0) u8() else 0
            require(version in 0..5) { "Unsupported NBS version" }
            val firstCustom = if (version > 0) u8() else 10
            if (version >= 3) u16() // 曲长
            u16() // 层数
            title = readString()
            author = readString()
            skipString() // 原作者
            skipString() // 描述
            val tempo = u16()
            require(tempo > 0) { "Invalid NBS tempo" }
            skip(3 + 5 * Int.SIZE_BYTES) // 自动保存、拍号、编辑统计
            skipString() // 导入文件名
            if (version >= 4) skip(4) // 循环设置

            var tick = -1L
            while (true) {
                val jump = u16()
                if (jump == 0) break
                tick += jump
                val gameTick = (tick * 2000.0 / tempo).roundToInt()
                while (u16() != 0) {
                    val instrument = u8()
                    val pitch = u8() - 33
                    if (version >= 4) skip(4) // 力度、声像、微调
                    add(gameTick, pitch, if (instrument < firstCustom) nbsInstruments.getOrNull(instrument) else null)
                }
            }
        }

        private fun ByteBuffer.u8() = get().toInt() and 0xff

        private fun ByteBuffer.u16() = short.toInt() and 0xffff

        private fun ByteBuffer.skip(bytes: Int) {
            require(bytes in 0..remaining()) { "Invalid NBS field length" }
            position(position() + bytes)
        }

        private fun ByteBuffer.skipString() = skip(int)

        private fun ByteBuffer.readString(): String {
            val length = int
            require(length in 0..remaining()) { "Invalid NBS string length" }
            val result = String(array(), position(), length, Charsets.UTF_8)
            skip(length)
            return result.replace('\r', ' ').replace('\n', ' ').trim()
        }
    }
}
