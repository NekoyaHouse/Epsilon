package com.github.epsilon.command.commands

import com.github.epsilon.assets.i18n.EpsilonLanguageManager
import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.assets.i18n.I18NFileGenerator
import com.github.epsilon.assets.i18n.I18NJson
import com.github.epsilon.command.CommandFeedback
import com.github.epsilon.command.CommandHandler
import com.github.epsilon.command.CommandKeybindParser
import com.github.epsilon.command.brigadier.CommandException
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.managers.CommandManager
import com.github.epsilon.managers.ModuleManager
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.ClientSetting
import com.github.epsilon.modules.impl.combat.KillAura
import com.google.gson.JsonParser
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.SharedConstants
import net.minecraft.commands.suggestions.SuggestionContext
import net.minecraft.resources.Identifier
import net.minecraft.server.Bootstrap
import net.minecraft.server.packs.PackResources
import net.minecraft.server.packs.resources.Resource
import net.minecraft.server.packs.resources.ResourceManager
import java.lang.reflect.Proxy
import java.nio.file.Files
import kotlin.test.*

class BindCommandTest {

    private val dummyContext: SuggestionContext = Proxy.newProxyInstance(
        SuggestionContext::class.java.classLoader,
        arrayOf(SuggestionContext::class.java),
    ) { _, method, _ ->
        when (method.returnType) {
            Boolean::class.javaPrimitiveType -> false
            Int::class.javaPrimitiveType -> 0
            else -> null
        }
    } as SuggestionContext

    private val outputs = ArrayList<String>()

    @BeforeTest
    fun setUp() {
        ensureBootstrapped()
        if (ModuleManager.getModules().isEmpty()) {
            ModuleManager.initModules()
        }
        CommandManager.initCommands()
        outputs.clear()
        CommandFeedback.outputSink = { outputs.add(it.string) }

        ClientSetting.keyBind = KeybindUtils.NONE
        ClientSetting.bindMode = Module.BindMode.Toggle
        ClientSetting.guiKeybindSetting.reset()
        KillAura.keyBind = KeybindUtils.NONE
        KillAura.bindMode = Module.BindMode.Toggle
    }

    @AfterTest
    fun tearDown() {
        CommandFeedback.outputSink = null
        ClientSetting.keyBind = KeybindUtils.NONE
        ClientSetting.bindMode = Module.BindMode.Toggle
        ClientSetting.guiKeybindSetting.reset()
        KillAura.keyBind = KeybindUtils.NONE
        KillAura.bindMode = Module.BindMode.Toggle
    }

    @Test
    fun suggestionsIncludeClickGuiAndExcludeClientSetting() {
        val parse = CommandHandler.dispatcher.parse("bind ", dummyContext)
        val suggestions = CommandHandler.dispatcher.getCompletionSuggestions(parse).join()
        val texts = suggestions.list.map { it.text }

        assertTrue("ClickGUI" in texts, "Expected ClickGUI in suggestions, got: $texts")
        assertTrue("KillAura" in texts, "Expected KillAura in suggestions")
        assertFalse("ClientSetting" in texts, "ClientSetting must not appear in bind suggestions")
    }

    @Test
    fun clientSettingCannotBeBoundOrInspected() {
        val inspectError = assertFailsWith<CommandException> {
            CommandHandler.executeRaw("bind ClientSetting", dummyContext)
        }
        assertTrue(inspectError.info.string.contains("cannot be bound"), inspectError.info.string)

        assertFailsWith<CommandException> {
            CommandHandler.executeRaw("bind ClientSetting r", dummyContext)
        }
        assertFailsWith<CommandException> {
            CommandHandler.executeRaw("bind ClientSetting none", dummyContext)
        }
        assertFailsWith<CommandException> {
            CommandHandler.executeRaw("bind ClientSetting mode hold", dummyContext)
        }

        assertEquals(KeybindUtils.NONE, ClientSetting.keyBind)
        assertEquals(Module.BindMode.Toggle, ClientSetting.bindMode)
    }

    @Test
    fun clickGuiKeybindCanBeBoundClearedAndInspected() {
        CommandHandler.executeRaw("bind ClickGUI rshift", dummyContext)
        assertEquals(InputConstants.KEY_RSHIFT, ClientSetting.guiKeybind)

        CommandHandler.executeRaw("bind clickgui mouse4", dummyContext)
        assertEquals(KeybindUtils.encodeMouseButton(InputConstants.MOUSE_BUTTON_4), ClientSetting.guiKeybind)

        outputs.clear()
        CommandHandler.executeRaw("bind ClickGUI", dummyContext)
        assertEquals(1, outputs.size)
        assertTrue(outputs.single().contains("ClickGUI: key=Mouse 4"), outputs.single())

        CommandHandler.executeRaw("bind gui none", dummyContext)
        assertEquals(KeybindUtils.NONE, ClientSetting.guiKeybind)

        val modeError = assertFailsWith<CommandException> {
            CommandHandler.executeRaw("bind ClickGUI mode hold", dummyContext)
        }
        assertTrue(modeError.info.string.contains("does not support changing bind mode"), modeError.info.string)
    }

    @Test
    fun regularModuleBindAndModeStillWork() {
        CommandHandler.executeRaw("bind KillAura r", dummyContext)
        assertEquals(InputConstants.KEY_R, KillAura.keyBind)

        CommandHandler.executeRaw("bind KillAura mode hold", dummyContext)
        assertEquals(Module.BindMode.Hold, KillAura.bindMode)

        CommandHandler.executeRaw("bind KillAura none", dummyContext)
        assertEquals(KeybindUtils.NONE, KillAura.keyBind)
    }

    @Test
    fun keybindParserRejectsRawNumericScancodes() {
        assertEquals(InputConstants.KEY_0, CommandKeybindParser.parse("0"))
        assertEquals(InputConstants.KEY_RSHIFT, CommandKeybindParser.parse("rshift"))
        assertEquals(KeybindUtils.encodeMouseButton(InputConstants.MOUSE_BUTTON_4), CommandKeybindParser.parse("mouse4"))
        assertEquals(KeybindUtils.NONE, CommandKeybindParser.parse("none"))
        assertNull(CommandKeybindParser.parse("10"))
        assertNull(CommandKeybindParser.parse("-1"))
        assertNull(CommandKeybindParser.parse("99999"))
    }

    @Test
    fun bindI18nKeysPresentInTemplateAndBundles() {
        val temp = Files.createTempFile("epsilon-empty-i18n-", ".json")
        try {
            I18NFileGenerator.generate(temp.toAbsolutePath().toString())
            val templateKeys = HashSet<String>()
            I18NJson.read(JsonParser.parseString(Files.readString(temp)).asJsonObject) { key, _ ->
                templateKeys.add(key)
            }

            val requiredKeys = listOf(
                EpsilonTranslations.Command.DESC_BIND.getFullKey(),
                EpsilonTranslations.Command.BIND_CURRENT.getFullKey(),
                EpsilonTranslations.Command.BIND_CURRENT_KEY.getFullKey(),
                EpsilonTranslations.Command.BIND_UPDATED.getFullKey(),
                EpsilonTranslations.Command.BIND_CLEARED.getFullKey(),
                EpsilonTranslations.Command.BIND_UNKNOWN_KEY.getFullKey(),
                EpsilonTranslations.Command.BIND_INVALID_MODE.getFullKey(),
                EpsilonTranslations.Command.BIND_MODE_UPDATED.getFullKey(),
                EpsilonTranslations.Command.BIND_NOT_BINDABLE.getFullKey(),
                EpsilonTranslations.Command.BIND_MODE_UNSUPPORTED.getFullKey(),
            )

            for (key in requiredKeys) {
                assertTrue(key in templateKeys, "Missing key in generated i18n template: $key")
            }

            for (lang in listOf("en_us", "zh_cn")) {
                val url = checkNotNull(BindCommandTest::class.java.classLoader.getResource("assets/epsilon/i18n/$lang.json"))
                val translations = HashMap<String, String>()
                I18NJson.read(JsonParser.parseString(url.readText()).asJsonObject) { key, value ->
                    translations[key] = value.asString
                }
                for (key in requiredKeys) {
                    val text = translations[key]
                    assertFalse(text.isNullOrBlank(), "Missing or blank translation for $key in $lang.json")
                }
            }
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    private companion object {
        @Volatile
        private var bootstrapped = false

        fun ensureBootstrapped() {
            if (!bootstrapped) {
                SharedConstants.tryDetectVersion()
                Bootstrap.bootStrap()
                loadEnglishTranslations()
                bootstrapped = true
            }
        }

        private fun loadEnglishTranslations() {
            val pack = Proxy.newProxyInstance(
                PackResources::class.java.classLoader,
                arrayOf(PackResources::class.java),
            ) { _, method, _ ->
                if (method.name == "packId") "test" else null
            } as PackResources
            val manager = Proxy.newProxyInstance(
                ResourceManager::class.java.classLoader,
                arrayOf(ResourceManager::class.java),
            ) { _, method, args ->
                when (method.name) {
                    "getNamespaces" -> setOf("epsilon")
                    "getResourceStack" -> {
                        val id = args[0] as Identifier
                        val path = "assets/${id.namespace}/${id.path}"
                        val url = BindCommandTest::class.java.classLoader.getResource(path)
                        if (url != null) listOf(Resource(pack) { url.openStream() }) else emptyList()
                    }
                    else -> null
                }
            } as ResourceManager
            EpsilonLanguageManager.reload(manager)
        }
    }
}
