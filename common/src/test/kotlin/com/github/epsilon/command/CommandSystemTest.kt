package com.github.epsilon.command

import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.command.CommandFeedback.findSimilarStrings
import com.github.epsilon.command.CommandFeedback.levenshteinDistance
import com.github.epsilon.command.CommandFeedback.toCommandName
import com.github.epsilon.command.CommandFeedback.toCompactKey
import com.github.epsilon.command.brigadier.CommandBuilder
import com.github.epsilon.command.brigadier.CommandException
import com.github.epsilon.command.brigadier.CommandResult
import com.github.epsilon.command.brigadier.argument.boolean
import com.github.epsilon.command.brigadier.argument.coordinates
import com.github.epsilon.command.brigadier.argument.hexColor
import com.github.epsilon.command.brigadier.argument.identifier
import com.github.epsilon.command.brigadier.argument.integer
import com.github.epsilon.command.brigadier.argument.literal
import com.github.epsilon.command.brigadier.argument.resolveBlockPos
import com.github.epsilon.command.brigadier.argument.resolvePosition
import com.github.epsilon.command.brigadier.argument.string
import com.github.epsilon.command.brigadier.argument.time
import com.github.epsilon.command.brigadier.argument.uuid
import com.github.epsilon.command.brigadier.argument.value
import com.github.epsilon.command.brigadier.argument.vec3
import com.github.epsilon.command.brigadier.argument.word
import com.github.epsilon.command.brigadier.execute
import com.github.epsilon.command.brigadier.executeWithResult
import com.github.epsilon.command.brigadier.get
import com.github.epsilon.command.brigadier.optional
import com.github.epsilon.command.brigadier.register
import com.github.epsilon.command.brigadier.required
import com.github.epsilon.command.commands.CalcCommand
import com.github.epsilon.command.commands.ConfigCommand
import com.github.epsilon.command.commands.ResetCommand
import com.github.epsilon.gui.dropdown.DropdownLayoutState
import com.github.epsilon.gui.dropdown.DropdownPanel
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.group
import androidx.compose.ui.geometry.Offset
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.mojang.blaze3d.platform.InputConstants
import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.exceptions.CommandSyntaxException
import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import net.minecraft.commands.suggestions.SuggestionContext
import net.minecraft.core.BlockPos
import net.minecraft.core.HolderLookup
import net.minecraft.core.Registry
import net.minecraft.resources.Identifier
import net.minecraft.resources.ResourceKey
import net.minecraft.server.MinecraftServer
import net.minecraft.server.permissions.PermissionSet
import net.minecraft.world.entity.Entity
import net.minecraft.world.flag.FeatureFlagSet
import net.minecraft.world.level.Level
import net.minecraft.world.phys.Vec2
import net.minecraft.world.phys.Vec3
import java.awt.Color
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.function.Predicate
import java.util.stream.Stream
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CommandSystemTest {

    private class DummySuggestionContext : SuggestionContext {
        override fun onlinePlayerNames(): Collection<String> = listOf("Steve", "Alex")
        override fun allTeams(): Collection<String> = emptyList()
        override fun availableSounds(): Stream<Identifier> = Stream.empty()
        override fun availablePostEffects(): Stream<Identifier> = Stream.empty()
        override fun server(): MinecraftServer? = null
        override fun level(): Level? = null
        override fun levels(): Set<ResourceKey<Level>> = emptySet()
        override fun entity(): Entity? = null
        override fun position(): Vec3 = Vec3.ZERO
        override fun holderLookups(): HolderLookup.Provider =
            throw UnsupportedOperationException("No holder lookups in dummy context")
        override fun suggestObjectiveNames(
            context: CommandContext<*>,
            builder: SuggestionsBuilder,
        ): CompletableFuture<Suggestions> = builder.buildFuture()
        override fun customSuggestion(context: CommandContext<*>): CompletableFuture<Suggestions> =
            Suggestions.empty()
        override fun <E : Any> suggestRegistryElements(
            context: CommandContext<*>,
            key: ResourceKey<out Registry<out E>>,
            elements: SuggestionContext.ElementSuggestionType,
            builder: SuggestionsBuilder,
            filter: Predicate<E>,
        ): CompletableFuture<Suggestions> = builder.buildFuture()
        override fun enabledFeatures(): FeatureFlagSet = FeatureFlagSet.of()
        override fun permissions(): PermissionSet = PermissionSet.NO_PERMISSIONS
    }

    @Test
    fun brigadierDslHandlesRequiredOptionalAndResultExecution() {
        val dispatcher = CommandDispatcher<SuggestionContext>()
        val source = DummySuggestionContext()
        var captured = ""

        dispatcher.register("demo") {
            required(word("target"), integer("count", min = 1, max = 10)) { target, count ->
                optional(boolean("loud")) { loud ->
                    executeWithResult {
                        val name = this[target].value()
                        val amount = this[count].value()
                        val isLoud = this[loud]?.value() ?: false
                        if (name == "fail") {
                            return@executeWithResult CommandResult.failure("explicit failure")
                        }
                        captured = "$name:$amount:$isLoud"
                        CommandResult.success(amount)
                    }
                }
            }
        }

        assertEquals(3, dispatcher.execute("demo stone 3", source))
        assertEquals("stone:3:false", captured)

        assertEquals(5, dispatcher.execute("demo obsidian 5 true", source))
        assertEquals("obsidian:5:true", captured)

        val ex = assertFailsWith<CommandException> {
            dispatcher.execute("demo fail 2", source)
        }
        assertEquals("explicit failure", ex.info.string)

        assertFailsWith<CommandSyntaxException> {
            dispatcher.execute("demo stone 99", source)
        }
    }

    @Test
    fun brigadierDslSupportsMinecraftArgumentsAndCoordinates() {
        val dispatcher = CommandDispatcher<SuggestionContext>()
        val source = DummySuggestionContext()

        var parsedId: Identifier? = null
        var parsedUuid: UUID? = null
        var parsedTicks = 0
        var parsedColor = 0
        var parsedVec: Vec3? = null
        var parsedBlock: BlockPos? = null

        dispatcher.register("args") {
            required(literal("id"), identifier("value")) { _, idArg ->
                execute { parsedId = idArg().value() }
            }
            required(literal("uuid"), uuid("value")) { _, uuidArg ->
                execute { parsedUuid = uuidArg().value() }
            }
            required(literal("time"), time("value")) { _, timeArg ->
                execute { parsedTicks = timeArg().value() }
            }
            required(literal("color"), hexColor("value")) { _, colorArg ->
                execute { parsedColor = colorArg().value() }
            }
            required(literal("pos"), vec3("value")) { _, posArg ->
                execute {
                    val coords = posArg().coordinates()
                    parsedVec = coords.resolvePosition(Vec3(10.0, 64.0, -5.0), Vec2.ZERO)
                    parsedBlock = coords.resolveBlockPos(Vec3(10.0, 64.0, -5.0), Vec2.ZERO)
                }
            }
        }

        val sampleUuid = UUID.fromString("dd12be42-52a9-4a91-a8a1-11c01849e498")
        dispatcher.execute("args id minecraft:obsidian", source)
        dispatcher.execute("args uuid $sampleUuid", source)
        dispatcher.execute("args time 2s", source)
        dispatcher.execute("args color FF00AA", source)
        dispatcher.execute("args pos ~2 ~-4 10", source)

        assertEquals(Identifier.parse("minecraft:obsidian"), parsedId)
        assertEquals(sampleUuid, parsedUuid)
        assertEquals(40, parsedTicks)
        assertEquals(0xFF00AA, parsedColor and 0xFFFFFF)
        assertEquals(Vec3(12.0, 60.0, 10.0), parsedVec)
        assertEquals(BlockPos(12, 60, 10), parsedBlock)
    }

    @Test
    fun epsilonCommandRegistersAliasesHelpAndSuggestions() {
        val dispatcher = CommandDispatcher<SuggestionContext>()
        val source = DummySuggestionContext()
        var ranWith = ""

        val sample = object : Command(
            name = "greet",
            aliases = setOf("hi"),
            usage = "greet <name>",
            description = "Greets a target",
            examples = listOf("greet Steve"),
        ) {
            override fun CommandBuilder.create() {
                required(string("name")) { nameArg ->
                    suggests { ctx, builder ->
                        SuggestionContext.suggest(ctx.source.onlinePlayerNames(), builder)
                    }
                    execute {
                        ranWith = nameArg().value()
                    }
                }
            }
        }

        sample.register(dispatcher)

        dispatcher.execute("greet Steve", source)
        assertEquals("Steve", ranWith)

        dispatcher.execute("hi Alex", source)
        assertEquals("Alex", ranWith)

        assertNotNull(dispatcher.root.getChild("greet")?.getChild("help"))
        assertNotNull(dispatcher.root.getChild("hi")?.getChild("help"))

        val parse = dispatcher.parse("greet St", source)
        val suggestions = dispatcher.getCompletionSuggestions(parse).join()
        assertEquals(listOf("Steve"), suggestions.list.map { it.text })
    }

    @Test
    fun prefixNormalizationAndValidationRules() {
        assertEquals('.', CommandHandler.normalizePrefix("."))
        assertEquals(';', CommandHandler.normalizePrefix(";"))
        assertEquals('#', CommandHandler.normalizePrefix(" # "))
        assertNull(CommandHandler.normalizePrefix("/"))
        assertNull(CommandHandler.normalizePrefix("a"))
        assertNull(CommandHandler.normalizePrefix(".."))
        assertNull(CommandHandler.normalizePrefix(""))
        assertNull(CommandHandler.normalizePrefix(" "))
    }

    @Test
    fun feedbackMatchingAndKeybindParsing() {
        assertEquals("KillAura", "Kill Aura".toCommandName())
        assertEquals("killaura", "Kill_Aura".toCompactKey())
        assertEquals(1, "killaura".levenshteinDistance("killaur"))

        val matches = "KillArua".findSimilarStrings(listOf("KillAura", "AutoCrystal", "Fullbright"), threshold = 3)
        assertEquals(listOf("KillAura"), matches)

        assertEquals(KeybindUtils.NONE, CommandKeybindParser.parse("none"))
        assertEquals(KeybindUtils.NONE, CommandKeybindParser.parse("clear"))
        assertEquals(KeybindUtils.encodeMouseButton(InputConstants.MOUSE_BUTTON_4), CommandKeybindParser.parse("mouse4"))
        assertEquals(InputConstants.KEY_R, CommandKeybindParser.parse("r"))
        assertEquals(InputConstants.KEY_LSHIFT, CommandKeybindParser.parse("lshift"))
        assertEquals(InputConstants.KEY_RCONTROL, CommandKeybindParser.parse("rctrl"))
        assertNull(CommandKeybindParser.parse("totally_invalid_key"))
    }

    @Test
    fun calcCommandEvaluatesExpressionsAndFormatsResults() {
        assertEquals(1728.0, CalcCommand.evaluate("64 * 27"))
        assertEquals(5312.0, CalcCommand.evaluate("3 * shulker + 2 * stack"))
        assertEquals(512.0, CalcCommand.evaluate("2 ^ 3 ^ 2"))
        assertEquals(-9.0, CalcCommand.evaluate("-3^2"))
        assertEquals(5.0, CalcCommand.evaluate("sqrt(x^2 + z^2)", mapOf("x" to 3.0, "z" to 4.0)))
        assertEquals(4.0, CalcCommand.evaluate("round(3.6)"))
        assertEquals(10.0, CalcCommand.evaluate("max(min(12, 10), 4)"))
        assertTrue(abs(CalcCommand.evaluate("sin(pi / 2)") - 1.0) < 1e-9)
        assertEquals("0", CalcCommand.format(-0.00000001))
        assertEquals("12.5", CalcCommand.format(12.5))

        assertFailsWith<ArithmeticException> {
            CalcCommand.evaluate("1 / 0")
        }
        assertFailsWith<IllegalArgumentException> {
            CalcCommand.evaluate("2 + (3 * 4")
        }
        assertFailsWith<IllegalArgumentException> {
            CalcCommand.evaluate("unknown_var + 1")
        }
    }

    @Test
    fun configCommandParsesHexColors() {
        assertEquals(Color(255, 0, 0), ConfigCommand.parseHexColor("#F00", allowAlpha = false))
        assertEquals(Color(18, 52, 86), ConfigCommand.parseHexColor("123456", allowAlpha = false))
        assertEquals(Color(0x80, 0x12, 0x34, 0x56).let { Color(0x12, 0x34, 0x56, 0x80) }, ConfigCommand.parseHexColor("#80123456", allowAlpha = true))
        assertNull(ConfigCommand.parseHexColor("ZZZZZZ", allowAlpha = false))
        assertNull(ConfigCommand.parseHexColor("1234", allowAlpha = false))
    }

    @Test
    fun resetCommandResetsDropdownLayoutModuleSettingAndAll() {
        val dispatcher = CommandDispatcher<SuggestionContext>()
        val source = DummySuggestionContext()
        ResetCommand.register(dispatcher)

        val messages = mutableListOf<String>()
        CommandFeedback.outputSink = { messages.add(it.string) }

        val mainPanel = DropdownPanel("main").apply {
            position = Offset(120f, 80f)
            isOpened = false
            isVisible = true
        }
        val combatPanel = DropdownPanel("combat").apply {
            position = Offset(300f, 40f)
            isOpened = true
            isVisible = true
        }
        val dummyModule = object : Module("Reset Test Mod", Category.COMBAT) {
            private val sgGeneral = settingGroup("General")
            val rangeSetting = doubleSetting("Range", 3.5, 1.0..6.0, 0.1).group(sgGeneral)
            val flagSetting = boolSetting("Flag", true).group(sgGeneral)
        }
        combatPanel.toggleModule(dummyModule)
        DropdownLayoutState.attach(listOf(mainPanel, combatPanel))

        try {
            // 1. reset gui resets live panels back to default layout
            dispatcher.execute("reset gui", source)
            assertNull(mainPanel.position)
            assertTrue(mainPanel.isOpened)
            assertTrue(mainPanel.isVisible)
            assertNull(combatPanel.position)
            assertFalse(combatPanel.isOpened)
            assertFalse(combatPanel.isVisible)
            assertTrue(combatPanel.expandedModules.isEmpty())

            // 2. reset single setting via ResetCommand.resetSetting and ConfigCommand.findSetting
            dummyModule.rangeSetting.value = 5.5
            dummyModule.flagSetting.value = false
            val foundByPath = ConfigCommand.findSetting(dummyModule, "General->Range")
            assertNotNull(foundByPath)
            ResetCommand.resetSetting(dummyModule, foundByPath)
            assertEquals(3.5, dummyModule.rangeSetting.value)
            assertFalse(dummyModule.flagSetting.value)

            // 4. reset whole module restores all settings & state
            dummyModule.rangeSetting.value = 4.5
            dummyModule.keyBind = InputConstants.KEY_R
            ResetCommand.resetModule(dummyModule)
            assertEquals(3.5, dummyModule.rangeSetting.value)
            assertTrue(dummyModule.flagSetting.value)
            assertEquals(KeybindUtils.NONE, dummyModule.keyBind)

            // 4. reset module all resets modules without touching dropdown panel positions
            combatPanel.position = Offset(15f, 25f)
            dispatcher.execute("reset module all", source)
            assertEquals(Offset(15f, 25f), combatPanel.position)

            // 5. reset all executes cleanly and also resets dropdown panels
            combatPanel.position = Offset(10f, 20f)
            dispatcher.execute("reset all", source)
            assertNull(combatPanel.position)

            // 6. top-level reset only accepts gui/all/module/help; unknown module under `reset module` fails with CommandException
            assertFailsWith<CommandSyntaxException> {
                dispatcher.execute("reset NoSuchModuleXYZ", source)
            }
            assertFailsWith<CommandException> {
                dispatcher.execute("reset module NoSuchModuleXYZ", source)
            }

            // 7. tab completion includes only expected top-level subcommands
            val parse = dispatcher.parse("reset ", source)
            val suggestions = dispatcher.getCompletionSuggestions(parse).join().list.map { it.text }.toSet()
            assertEquals(setOf("gui", "all", "module", "help"), suggestions)

            val moduleParse = dispatcher.parse("reset module ", source)
            val moduleSuggestions = dispatcher.getCompletionSuggestions(moduleParse).join().list.map { it.text }.toSet()
            assertTrue("all" in moduleSuggestions)
            assertTrue(messages.isNotEmpty())
        } finally {
            DropdownLayoutState.detach(listOf(mainPanel, combatPanel))
            CommandFeedback.outputSink = null
        }
    }

    @Test
    fun allCommandTranslationsExistAndAreNonEmptyInBothLocales() {
        val en = loadFlattened("/assets/epsilon/i18n/en_us.json")
        val zh = loadFlattened("/assets/epsilon/i18n/zh_cn.json")

        val requiredKeys = EpsilonTranslations.Command.all().map { it.getFullKey() } +
            "epsilon.modules.client setting.command prefix"

        for (key in requiredKeys) {
            val enVal = en[key]
            val zhVal = zh[key]
            assertNotNull(enVal, "Missing en_us.json key: $key")
            assertNotNull(zhVal, "Missing zh_cn.json key: $key")
            assertFalse(enVal.isBlank(), "Empty en_us.json value for key: $key")
            assertFalse(zhVal.isBlank(), "Empty zh_cn.json value for key: $key")
        }
    }

    private fun loadFlattened(resourcePath: String): Map<String, String> {
        val stream = requireNotNull(CommandSystemTest::class.java.getResourceAsStream(resourcePath)) {
            "Missing classpath resource: $resourcePath"
        }
        val text = stream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
        val root = JsonParser.parseString(text).asJsonObject
        val out = LinkedHashMap<String, String>()
        fun visit(obj: JsonObject, prefix: String) {
            for ((key, element) in obj.entrySet()) {
                if (key == "_value") {
                    out[prefix] = element.asString
                } else {
                    val next = if (prefix.isEmpty()) key else "$prefix.$key"
                    if (element.isJsonObject) {
                        visit(element.asJsonObject, next)
                    } else {
                        out[next] = element.asString
                    }
                }
            }
        }
        visit(root, "")
        return out
    }
}
