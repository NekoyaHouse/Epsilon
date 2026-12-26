package com.github.epsilon.modules.impl.combat.automace

import com.github.epsilon.assets.i18n.EpsilonTranslateComponent
import com.github.epsilon.assets.i18n.I18NFileGenerator
import com.github.epsilon.assets.i18n.I18NJson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AutoMaceSettingsTest {
    @Test
    fun translationsCoverEverySettingAndMode() {
        val root = JsonObject()
        val module = EpsilonTranslateComponent.create("modules", AutoMace.name.lowercase())
        AutoMace.initI18n(module)
        I18NFileGenerator.addModuleKeys(root, AutoMace)
        val expected = mutableSetOf<String>()
        I18NJson.read(root) { key, _ -> expected.add(key) }
        assertTrue("${module.getFullKey()}.sorting.crosshair" in expected)
        for (language in listOf("en_us", "zh_cn")) {
            val file = checkNotNull(javaClass.getResource("/assets/epsilon/i18n/$language.json"))
            val resources = JsonParser.parseString(file.readText()).asJsonObject
            val actual = mutableSetOf<String>()
            I18NJson.read(resources) { key, value ->
                if (key in expected) {
                    assertTrue(value.asJsonPrimitive.isString && value.asString.isNotBlank(), "$language $key")
                    actual.add(key)
                }
            }
            assertEquals(expected, actual, language)
        }
    }
}
