package com.github.epsilon.modules.impl.render

import com.github.epsilon.assets.i18n.EpsilonTranslateComponent
import com.github.epsilon.assets.i18n.I18NFileGenerator
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ESP2DTest {

    @Test
    fun `intersectCrosshairDistanceSq detects aimed boxes and prefers closer targets`() {
        val origin = Vec3(0.0, 1.62, 0.0)
        val end = Vec3(0.0, 1.62, 100.0)

        val nearBox = AABB(-0.3, 0.0, 5.0, 0.3, 1.8, 5.6)
        val farBox = AABB(-0.3, 0.0, 15.0, 0.3, 1.8, 15.6)
        val offAxisBox = AABB(3.0, 0.0, 5.0, 3.6, 1.8, 5.6)
        val behindBox = AABB(-0.3, 0.0, -6.0, 0.3, 1.8, -5.4)
        val enclosingBox = AABB(-1.0, 0.0, -1.0, 1.0, 2.0, 1.0)

        val nearDist = ESP2D.intersectCrosshairDistanceSq(nearBox, origin, end)
        val farDist = ESP2D.intersectCrosshairDistanceSq(farBox, origin, end)

        assertNotNull(nearDist)
        assertNotNull(farDist)
        assertEquals(25.0, nearDist, 0.0001)
        assertEquals(225.0, farDist, 0.0001)
        assertTrue(nearDist < farDist)
        assertNull(ESP2D.intersectCrosshairDistanceSq(offAxisBox, origin, end))
        assertNull(ESP2D.intersectCrosshairDistanceSq(behindBox, origin, end))
        assertEquals(0.0, ESP2D.intersectCrosshairDistanceSq(enclosingBox, origin, end))
    }

    @Test
    fun `esp 2d i18n keys match exactly and are translated in en_us and zh_cn`() {
        ESP2D.initI18n(EpsilonTranslateComponent.create("modules", ESP2D.name.lowercase()))
        val template = JsonObject()
        I18NFileGenerator.addModuleKeys(template, ESP2D)
        val expectedKeys = flattenValues(template).keys
        assertTrue(expectedKeys.contains("epsilon.modules.esp 2d.crosshair highlight"))
        assertTrue(expectedKeys.contains("epsilon.modules.esp 2d.crosshair color"))

        for (lang in listOf("en_us.json", "zh_cn.json")) {
            val stream = ESP2DTest::class.java.classLoader.getResourceAsStream("assets/epsilon/i18n/$lang")
            assertNotNull(stream, "Missing i18n resource: assets/epsilon/i18n/$lang")
            val json = JsonParser.parseString(stream.bufferedReader(Charsets.UTF_8).use { it.readText() }).asJsonObject
            val actual = flattenValues(json)
            val actualEspKeys = actual.keys.filter { it == "epsilon.modules.esp 2d" || it.startsWith("epsilon.modules.esp 2d.") }.toSet()
            assertEquals(expectedKeys, actualEspKeys, "ESP 2D i18n keys mismatch in $lang")
            for (key in expectedKeys) {
                assertTrue(!actual[key].isNullOrBlank(), "Blank i18n value for $key in $lang")
            }
        }
    }

    private fun flattenValues(
        node: JsonElement,
        prefix: String = "",
        out: MutableMap<String, String> = LinkedHashMap(),
    ): Map<String, String> {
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
