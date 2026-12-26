package com.github.epsilon.gui

import com.github.epsilon.assets.i18n.EpsilonLanguageManager
import com.github.epsilon.assets.i18n.EpsilonTranslateComponent
import com.github.epsilon.assets.i18n.I18NFileGenerator
import com.github.epsilon.assets.i18n.I18NJson
import com.github.epsilon.gui.lib.compose.TooltipController
import com.github.epsilon.gui.lib.compose.wrapText
import com.github.epsilon.managers.TranslationManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DescriptionSystemTest {

    private enum class SampleMode {
        Fast,
        Strict,
    }

    @Test
    fun i18nJsonReadsModuleDescriptionsWithoutAffectingValues() {
        val json = JsonParser.parseString(
            """
            {
              "epsilon": {
                "modules": {
                  "sample mod": {
                    "_value": "Sample Mod",
                    "_description": "Module description text",
                    "range": "Range"
                  }
                }
              }
            }
            """.trimIndent()
        ).asJsonObject

        val flattened = LinkedHashMap<String, String>()
        I18NJson.read(json) { key, element ->
            flattened[key] = element.asString
        }

        assertEquals("Sample Mod", flattened["epsilon.modules.sample mod"])
        assertEquals("Module description text", flattened["epsilon.modules.sample mod._description"])
        assertEquals("Range", flattened["epsilon.modules.sample mod.range"])
    }

    @Test
    fun moduleDescriptionReturnsNullWhenMissingOrBlank() {
        val withDesc = object : Module("Desc Test Mod", Category.COMBAT) {}
        val withoutDesc = object : Module("No Desc Mod", Category.COMBAT) {}
        val blankDesc = object : Module("Blank Desc Mod", Category.COMBAT) {}
        withDesc.initI18n(EpsilonTranslateComponent.create("modules", withDesc.name.lowercase()))
        withoutDesc.initI18n(EpsilonTranslateComponent.create("modules", withoutDesc.name.lowercase()))
        blankDesc.initI18n(EpsilonTranslateComponent.create("modules", blankDesc.name.lowercase()))

        val field = EpsilonLanguageManager::class.java.getDeclaredField("translations")
        field.isAccessible = true
        val previous = field.get(EpsilonLanguageManager)
        try {
            field.set(
                EpsilonLanguageManager,
                mapOf(
                    "epsilon.modules.desc test mod" to "Desc Test Mod",
                    "epsilon.modules.desc test mod._description" to "Automatically tests descriptions.",
                    "epsilon.modules.no desc mod" to "No Desc Mod",
                    "epsilon.modules.blank desc mod" to "Blank Desc Mod",
                    "epsilon.modules.blank desc mod._description" to "   ",
                ),
            )
            TranslationManager.refresh()

            assertEquals("Automatically tests descriptions.", withDesc.translatedDescription)
            assertNull(withoutDesc.translatedDescription)
            assertNull(blankDesc.translatedDescription)

            // 清空翻译后不应回退为 key 名，必须返回 null
            field.set(EpsilonLanguageManager, emptyMap<String, String>())
            TranslationManager.refresh()

            assertNull(withDesc.translatedDescription)
        } finally {
            field.set(EpsilonLanguageManager, previous)
            TranslationManager.refresh()
        }
    }

    @Test
    fun wrapTextHandlesWordsCjkExplicitNewlinesAndLongTokens() {
        val measure: (String) -> Float = { it.codePointCount(0, it.length) * 10f }

        assertTrue(wrapText("   ", 100f, measure).isEmpty())
        assertEquals(
            listOf("Hello world", "from Epsilon"),
            wrapText("Hello world from Epsilon", 120f, measure),
        )
        assertEquals(
            listOf("First line", "Second line"),
            wrapText("First line\nSecond line", 200f, measure),
        )
        assertEquals(
            listOf("自动攻击附", "近的敌对目", "标实体"),
            wrapText("自动攻击附近的敌对目标实体", 50f, measure),
        )
        assertEquals(
            listOf("abcde", "fghij", "kl"),
            wrapText("abcdefghijkl", 50f, measure),
        )
    }

    @Test
    fun tooltipControllerTracksHoverAndClearsCleanly() {
        val controller = TooltipController()
        val first = Any()
        val second = Any()

        assertNull(controller.current)

        controller.show(first, "Kill Aura", "Attacks nearby targets.")
        assertEquals("Attacks nearby targets.", controller.current?.text)

        controller.show(second, "Auto Crystal", "Places and breaks crystals.")
        assertEquals("Places and breaks crystals.", controller.current?.text)

        controller.hide(second)
        assertEquals("Attacks nearby targets.", controller.current?.text)

        controller.hide(first)
        assertNull(controller.current)
    }

    @Test
    fun i18nFileGeneratorEmitsOnlyModuleDescriptionKeys() {
        val module = object : Module("Gen Mod", Category.COMBAT) {
            val range = doubleSetting("Range", 3.0, 1.0..6.0, 0.1)
            val mode = enumSetting("Mode", SampleMode.Fast)
        }
        module.initI18n(EpsilonTranslateComponent.create("modules", module.name.lowercase()))

        val root = JsonObject()
        I18NFileGenerator.addModuleKeys(root, module)

        val flattened = LinkedHashMap<String, String>()
        I18NJson.read(root) { key, element ->
            flattened[key] = element.asString
        }

        assertEquals("", flattened["epsilon.modules.gen mod"])
        assertEquals("", flattened["epsilon.modules.gen mod._description"])
        assertEquals("", flattened["epsilon.modules.gen mod.range"])
        assertNull(flattened["epsilon.modules.gen mod.range._description"])
        assertEquals("", flattened["epsilon.modules.gen mod.mode"])
        assertNull(flattened["epsilon.modules.gen mod.mode._description"])
        assertEquals("", flattened["epsilon.modules.gen mod.mode.fast"])
        assertEquals("", flattened["epsilon.modules.gen mod.mode.strict"])
    }
}
