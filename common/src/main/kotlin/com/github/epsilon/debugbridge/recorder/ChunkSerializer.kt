package com.github.epsilon.debugbridge.recorder

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import net.minecraft.commands.arguments.blocks.BlockStateParser
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.chunk.LevelChunkSection
import java.util.LinkedHashMap

/**
 * 区块体素数据序列化器。
 *
 * 采用「调色板 + RLE（游程编码）」格式存储每个非空 16×16×16 `LevelChunkSection`，
 * 既大幅减小 JSONL 体积、避免主线程卡顿，又便于 Python / PyTorch 管线无损解码为 3D 体素张量。
 *
 * 块索引顺序：`index = (y << 8) | (z << 4) | x`，其中 `x, y, z ∈ [0, 15]`，共 4096 格。
 */
object ChunkSerializer {

    const val SECTION_VOLUME: Int = 16 * 16 * 16

    data class EncodedSection(
        val palette: List<String>,
        val rle: List<Pair<Int, Int>>,
    )

    fun serializeChunk(
        chunk: LevelChunk,
        epochMs: Long,
        relMs: Long,
        gameTime: Long,
        reason: String,
        includeBlockProperties: Boolean = true,
    ): JsonObject {
        val pos = chunk.pos
        val sections = chunk.sections

        val sectionsArr = JsonArray()
        for (sectionIndex in sections.indices) {
            val section = sections[sectionIndex]
            if (section.hasOnlyAir()) continue
            val sectionY = chunk.getSectionYFromSectionIndex(sectionIndex)
            val encoded = encodeSection(section, includeBlockProperties)
            sectionsArr.add(JsonObject().apply {
                addProperty("sectionY", sectionY)
                val paletteArr = JsonArray()
                for (name in encoded.palette) {
                    paletteArr.add(name)
                }
                add("palette", paletteArr)

                val rleArr = JsonArray()
                for ((paletteIdx, runLen) in encoded.rle) {
                    rleArr.add(JsonArray().apply {
                        add(paletteIdx)
                        add(runLen)
                    })
                }
                add("rle", rleArr)
            })
        }

        return JsonObject().apply {
            addProperty("epochMs", epochMs)
            addProperty("relMs", relMs)
            addProperty("gameTime", gameTime)
            addProperty("reason", reason)
            addProperty("chunkX", pos.x())
            addProperty("chunkZ", pos.z())
            addProperty("minY", chunk.minY)
            addProperty("height", chunk.height)
            addProperty("minSectionY", chunk.minSectionY)
            addProperty("sectionsCount", sections.size)
            addProperty("nonEmptySections", sectionsArr.size())
            addProperty("order", "yzx")
            add("sections", sectionsArr)
        }
    }

    private fun encodeSection(section: LevelChunkSection, includeBlockProperties: Boolean): EncodedSection {
        val blockKeys = ArrayList<String>(SECTION_VOLUME)
        for (y in 0 until 16) {
            for (z in 0 until 16) {
                for (x in 0 until 16) {
                    val state = section.getBlockState(x, y, z)
                    val key = if (includeBlockProperties) {
                        BlockStateParser.serialize(state)
                    } else {
                        BuiltInRegistries.BLOCK.getKey(state.block).toString()
                    }
                    blockKeys.add(key)
                }
            }
        }
        return encodePaletteRle(blockKeys)
    }

    /**
     * 对任意长度为 N 的字符串序列执行「调色板 + RLE」无损压缩。
     */
    fun encodePaletteRle(blocks: List<String>): EncodedSection {
        if (blocks.isEmpty()) {
            return EncodedSection(emptyList(), emptyList())
        }
        val paletteIndex = LinkedHashMap<String, Int>()
        val palette = ArrayList<String>()
        val rle = ArrayList<Pair<Int, Int>>()

        var currentIdx = -1
        var runLength = 0

        for (block in blocks) {
            val idx = paletteIndex.getOrPut(block) {
                val next = palette.size
                palette.add(block)
                next
            }
            if (idx == currentIdx) {
                runLength++
            } else {
                if (runLength > 0) {
                    rle.add(currentIdx to runLength)
                }
                currentIdx = idx
                runLength = 1
            }
        }
        if (runLength > 0) {
            rle.add(currentIdx to runLength)
        }
        return EncodedSection(palette, rle)
    }

    /**
     * 将「调色板 + RLE」无损解码回原始方块序列。
     */
    fun decodePaletteRle(encoded: EncodedSection): List<String> {
        val total = encoded.rle.sumOf { it.second }
        val result = ArrayList<String>(total)
        for ((idx, count) in encoded.rle) {
            val label = encoded.palette[idx]
            repeat(count) { result.add(label) }
        }
        return result
    }

}
