package com.github.epsilon.modules.impl.player.notebot

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertTrue

class NotebotTest {
    private fun text(value: String, options: SongOptions = SongOptions()) =
        SongDecoder.decode("txt", value.encodeToByteArray(), options)

    @Test
    fun textFiltersBadLinesAndRespectsMinecraftInstrumentOrder() {
        val song = text("\uFEFF// Name: test\n0:0\n0:24:1\n-1:3\n0:25\nbroken\n2:3:999\n2:4:19")
        assertEquals(setOf(Note(Instrument.HARP, 0), Note(Instrument.BASEDRUM, 24)), song.frames[0])
        assertEquals(setOf(Note(Instrument.TRUMPET_WEATHERED, 4)), song.frames[2])
        assertEquals(2, song.lastTick)
        assertEquals(3, song.requirements.size)
        assertFails { text("bad\n10:-1") }
    }

    @Test
    fun mappingMuteTransposeAndDeduplication() {
        val options = SongOptions(
            transpose = true,
            mapping = mapOf(Instrument.HARP to Instrument.BASS, Instrument.SNARE to Instrument.NONE),
        )
        val song = text("0:-13\n0:11:4\n0:36\n1:25\n2:2:2", options)
        assertEquals(setOf(Note(Instrument.BASS, 11), Note(Instrument.BASS, 24)), song.frames[0])
        assertEquals(setOf(Note(Instrument.BASS, 13)), song.frames[1])
        assertEquals(1, song.lastTick)
        assertEquals(1, text("0:5:1\n0:5:2", SongOptions(exact = false)).frames.getValue(0).size)
    }

    @Test
    fun legacyAndModernNbsConvertTimeFromAbsoluteTicks() {
        for (version in 0..5) {
            val bytes = nbs(version)
            val song = SongDecoder.decode("NBS", bytes, SongOptions())
            assertEquals(setOf(0, 2, 3), song.frames.keys)
            assertEquals(setOf(Note(Instrument.BASS, 0)), song.requirements)
            assertFails { SongDecoder.decode("nbs", bytes.copyOf(bytes.size - 1), SongOptions()) }
        }
        assertFails { SongDecoder.decode("nbs", nbs(5, 0), SongOptions()) }
        assertFails { SongDecoder.decode("nbs", nbs(6), SongOptions()) }
    }

    // 三个重复测试音与一个自定义乐器，覆盖文件头与各版本的每音符附加字段。
    private fun nbs(version: Int, tempo: Int = 1250): ByteArray {
        val data = ByteBuffer.allocate(160).order(ByteOrder.LITTLE_ENDIAN)
        if (version == 0) data.putShort(3)
        else {
            data.putShort(0).put(version.toByte()).put(10)
            if (version >= 3) data.putShort(3)
        }
        data.putShort(2).put(ByteArray(16)).putShort(tempo.toShort()).put(ByteArray(27))
        if (version >= 4) data.putInt(0)
        repeat(3) {
            data.putShort(1)
            for (index in listOf(1, 10)) {
                data.putShort(1).put(index.toByte()).put(33)
                if (version >= 4) data.putInt(0)
            }
            data.putShort(0)
        }
        data.putShort(0)
        return data.array().copyOf(data.position())
    }

    @Test
    fun assignmentPreservesCorrectBlocksAndSkipsUnavailableInstruments() {
        val available = mapOf(1 to Note(Instrument.HARP, 3), 2 to Note(Instrument.HARP, 24))
        val first = Note(Instrument.HARP, 0)
        val second = Note(Instrument.HARP, 3)
        val plan = NoteBlockPlan(linkedSetOf(first, second, Note(Instrument.BASS, 1)), available)
        assertEquals(mapOf(first to 2, second to 1), plan.positions)
        assertEquals(1, plan.remaining(2))
        plan.tick(1, 1, 2, available::get) { assertEquals(2, it) }
        assertEquals(NoteBlockPlan.State.Waiting, plan.state)
        plan.tick(1, 1, 2, available::get) { error("waiting") }
        assertEquals(NoteBlockPlan.State.Waiting, plan.state)
        plan.tick(1, 1, 2, { if (it == 2) first else second }) { error("checking") }
        assertEquals(NoteBlockPlan.State.Ready, plan.state)
    }

    @Test
    fun parallelTuningHonorsIntervalRechecksAndStopsOnLostBlocks() {
        val available = mapOf(1 to Note(Instrument.HARP, 0), 2 to Note(Instrument.BASS, 0))
        val required = available.values.mapTo(linkedSetOf()) { it.copy(pitch = 2) }
        val plan = NoteBlockPlan(required, available)
        val clicks = mutableListOf<Int>()
        repeat(2) { plan.tick(2, 2, 1, available::get) { clicks.add(it) } }
        assertEquals(listOf(1, 2), clicks)
        repeat(20) { plan.tick(2, 2, 1, available::get) { clicks.add(it) } }
        assertEquals(12, clicks.size)
        assertEquals(NoteBlockPlan.State.Failed, plan.state)
        val removed = NoteBlockPlan(required, available)
        removed.tick(1, 1, 1, { null }) { error("removed block") }
        assertEquals(NoteBlockPlan.State.LostBlock, removed.state)
    }

    @Test
    fun libraryReadsGbkZipWithoutExtractingEntries() {
        val dir = Files.createTempDirectory("notebot")
        try {
            Files.writeString(dir.resolve("single.TXT"), "0:0")
            Files.writeString(dir.resolve("invalid.zip"), "bad")
            ZipOutputStream(Files.newOutputStream(dir.resolve("songs.zip")), Charset.forName("GBK")).use {
                it.putNextEntry(ZipEntry("目录/测试.nbs"))
                it.write(nbs(5))
                it.closeEntry()
                it.putNextEntry(ZipEntry("other.bin"))
            }
            val files = SongFile.list(dir)
            assertEquals(listOf("single.TXT", "songs.zip/目录/测试.nbs"), files.map { it.name })
            assertTrue(files.all { it.load(SongOptions()).requirements.size == 1 })
            assertTrue(Files.notExists(dir.resolve("目录")))
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
