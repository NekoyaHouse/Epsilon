package com.github.epsilon.modules.impl.render

import com.github.epsilon.assets.i18n.EpsilonTranslateComponent
import com.github.epsilon.assets.i18n.I18NFileGenerator
import com.github.epsilon.kernel.render.animation.Easing
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import net.minecraft.client.renderer.texture.OverlayTexture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class HitColorTest {

    @Test
    fun `packCustomOverlay avoids vanilla red and white overlay rows`() {
        assertEquals(OverlayTexture.NO_OVERLAY, HitColor.packCustomOverlay(0.0f))
        assertEquals(OverlayTexture.NO_OVERLAY, HitColor.packCustomOverlay(0.001f))

        val seen = HashSet<Int>()
        for (step in 1..HitColor.CUSTOM_OPACITY_STEPS) {
            val opacity = step.toFloat() / HitColor.CUSTOM_OPACITY_STEPS.toFloat()
            val packed = HitColor.packCustomOverlay(opacity)
            val u = packed and 0xFFFF
            val v = (packed ushr 16) and 0xFFFF

            assertTrue(u in 0..15, "u out of bounds: $u")
            assertTrue(v in 0..7, "v must stay in lower half of overlay texture: $v")
            assertNotEquals(OverlayTexture.RED_OVERLAY_V, v, "v must not collide with vanilla RED_OVERLAY_V")
            assertFalse(HitColor.isVanillaRedOverlay(packed))
            seen.add(packed)
        }

        assertEquals(HitColor.CUSTOM_OPACITY_STEPS, seen.size)
    }

    @Test
    fun `computeFadeFactor handles fade out and own damage filtering`() {
        val ownRecord = HitColor.HitRecord(timestamp = 1_000L, isOwnDamage = true)
        val otherRecord = HitColor.HitRecord(timestamp = 1_000L, isOwnDamage = false)

        // Start of fade-out
        assertEquals(
            1.0f,
            HitColor.computeFadeFactor(ownRecord, 10, 0, true, 500L, Easing.LINEAR, false, 1_000L),
            0.0001f,
        )
        // Midpoint of linear fade-out
        assertEquals(
            0.5f,
            HitColor.computeFadeFactor(ownRecord, 5, 0, true, 500L, Easing.LINEAR, false, 1_250L),
            0.0001f,
        )
        // Past end of fade-out
        assertEquals(
            0.0f,
            HitColor.computeFadeFactor(ownRecord, 0, 0, true, 500L, Easing.LINEAR, false, 1_500L),
            0.0001f,
        )
        // Only own damage rejects non-own record
        assertEquals(
            0.0f,
            HitColor.computeFadeFactor(otherRecord, 10, 0, true, 500L, Easing.LINEAR, true, 1_100L),
            0.0001f,
        )
        // Non-fade with onlyOwnDamage accepts own record while hurt, rejects non-own
        assertEquals(
            1.0f,
            HitColor.computeFadeFactor(ownRecord, 10, 0, false, 500L, Easing.LINEAR, true, 1_100L),
            0.0001f,
        )
        assertEquals(
            0.0f,
            HitColor.computeFadeFactor(otherRecord, 10, 0, false, 500L, Easing.LINEAR, true, 1_100L),
            0.0001f,
        )
        // Non-fade without onlyOwnDamage follows vanilla hurtTime
        assertEquals(
            1.0f,
            HitColor.computeFadeFactor(null, 5, 0, false, 500L, Easing.LINEAR, false, 2_000L),
            0.0001f,
        )
    }

    @Test
    fun `hit color i18n keys exist and are translated in en_us and zh_cn`() {
        HitColor.initI18n(EpsilonTranslateComponent.create("modules", HitColor.name.lowercase()))
        val template = JsonObject()
        I18NFileGenerator.addModuleKeys(template, HitColor)
        val expectedKeys = flattenKeys(template)
        assertTrue(expectedKeys.isNotEmpty())

        for (lang in listOf("en_us.json", "zh_cn.json")) {
            val stream = HitColorTest::class.java.classLoader.getResourceAsStream("assets/epsilon/i18n/$lang")
            assertNotNull(stream, "Missing i18n resource: assets/epsilon/i18n/$lang")
            val json = JsonParser.parseString(stream.bufferedReader(Charsets.UTF_8).use { it.readText() }).asJsonObject
            val actual = flattenValues(json)
            for (key in expectedKeys) {
                val value = actual[key]
                assertTrue(!value.isNullOrBlank(), "Missing or blank i18n value for $key in $lang")
            }
        }
    }

    private fun flattenKeys(root: JsonObject): Set<String> = flattenValues(root).keys

    private fun flattenValues(node: JsonElement, prefix: String = "", out: MutableMap<String, String> = LinkedHashMap()): Map<String, String> {
        if (node.isJsonObject) {
            for ((k, v) in node.asJsonObject.entrySet()) {
                val next = if (k == "_value") prefix else if (prefix.isEmpty()) k else "$prefix.$k"
                flattenValues(v, next, out)
            }
        } else if (node.isJsonPrimitive && node.asJsonPrimitive.isString) {
            out[prefix] = node.asString
        }
        return out
    }
}
