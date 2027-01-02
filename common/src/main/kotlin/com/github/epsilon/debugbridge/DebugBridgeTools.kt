package com.github.epsilon.debugbridge

import com.github.epsilon.debugbridge.control.GameStateInspector
import com.github.epsilon.debugbridge.control.InputController
import com.github.epsilon.debugbridge.control.ModuleController
import com.github.epsilon.debugbridge.control.ScreenshotCapture
import com.github.epsilon.debugbridge.mcp.*
import com.github.epsilon.debugbridge.recorder.GameRecorder
import com.github.epsilon.debugbridge.recorder.PacketRecorder
import com.github.epsilon.debugbridge.recorder.PacketRecordingOptions
import com.github.epsilon.debugbridge.recorder.RecordingOptions
import com.google.gson.JsonArray
import com.google.gson.JsonObject

/**
 * 注册所有暴露给 MCP Agent 的工具与只读资源。
 */
object DebugBridgeTools {

    fun registerAll(registry: McpToolRegistry) {
        registerInspectionTools(registry)
        registerInputAndControlTools(registry)
        registerModuleTools(registry)
        registerRecorderTools(registry)
        registerPacketRecorderTools(registry)
        registerResources(registry)
    }

    private fun registerInspectionTools(registry: McpToolRegistry) {
        registry.registerTool(
            name = "get_game_state",
            description = "Get current Minecraft & Epsilon client state: FPS, active screen, window dimensions, world/dimension/time, local player vitals/position/velocity/rotations, crosshair target, and enabled modules.",
            inputSchema = mcpSchema(),
        ) {
            McpToolResult.json(GameStateInspector.getGameState())
        }

        registry.registerTool(
            name = "get_screen_info",
            description = "Inspect the currently open GUI screen, window/GUI/framebuffer dimensions, GUI scale, mouse position, and visible clickable widgets with bounding boxes.",
            inputSchema = mcpSchema(),
        ) {
            McpToolResult.json(InputController.getScreenInfo())
        }

        registry.registerTool(
            name = "take_screenshot",
            description = "Capture a PNG screenshot of the live Minecraft game framebuffer and return it directly as an MCP image block (plus metadata JSON). Optionally resize or save to disk.",
            inputSchema = mcpSchema {
                number(
                    "scale",
                    "Uniform scale factor in (0.1, 1.0]. Default 1.0.",
                    minimum = 0.1,
                    maximum = 1.0,
                    default = 1.0
                )
                integer(
                    "maxWidth",
                    "Optional maximum output width in pixels (0 = unlimited).",
                    minimum = 0,
                    default = 0
                )
                integer(
                    "maxHeight",
                    "Optional maximum output height in pixels (0 = unlimited).",
                    minimum = 0,
                    default = 0
                )
                boolean("save", "Whether to save the PNG file to disk. Default false.", default = false)
                string(
                    "savePath",
                    "Optional output PNG path (absolute, or relative to ~/.epsilon/debugbridge/screenshots)."
                )
            },
        ) { args ->
            val shot = ScreenshotCapture.capture(
                scale = args.optDouble("scale", 1.0),
                maxWidth = args.optInt("maxWidth", 0),
                maxHeight = args.optInt("maxHeight", 0),
                saveToDisk = args.optBoolean("save", false),
                savePath = args.optString("savePath"),
            )
            val meta = JsonObject().apply {
                addProperty("ok", true)
                addProperty("width", shot.width)
                addProperty("height", shot.height)
                addProperty("originalWidth", shot.originalWidth)
                addProperty("originalHeight", shot.originalHeight)
                addProperty("bytes", shot.pngBytes.size)
                addProperty("timestampMs", shot.timestampMs)
                shot.savedPath?.let { addProperty("savedPath", it.toString()) }
            }
            McpToolResult(
                content = listOf(
                    McpContent.Image.fromBytes(shot.pngBytes, "image/png"),
                    McpContent.Text(McpJson.compact.toJson(meta)),
                ),
                structuredContent = meta,
            )
        }

        registry.registerTool(
            name = "get_inventory",
            description = "Read the local player's full inventory, armor, offhand, selected hotbar slot, and open container slots, including item IDs, counts, durability, enchantments, and potion contents.",
            inputSchema = mcpSchema {
                boolean(
                    "includeOpenContainer",
                    "Include slots of any currently open container menu. Default true.",
                    default = true
                )
            },
        ) { args ->
            McpToolResult.json(
                GameStateInspector.getInventory(
                    includeOpenContainer = args.optBoolean("includeOpenContainer", true)
                )
            )
        }

        registry.registerTool(
            name = "get_players",
            description = "List visible players in the current world with position, velocity, rotations, pose, action flags, health/effects, ping, gamemode, and equipment durability & enchantments.",
            inputSchema = mcpSchema {
                number(
                    "radius",
                    "Search radius in blocks (0 = all loaded players). Default 256.",
                    minimum = 0.0,
                    default = 256.0
                )
                boolean("includeSelf", "Include local player in the list. Default false.", default = false)
            },
        ) { args ->
            McpToolResult.json(
                GameStateInspector.getPlayers(
                    radius = args.optDouble("radius", 256.0),
                    includeSelf = args.optBoolean("includeSelf", false),
                )
            )
        }

        registry.registerTool(
            name = "get_entities",
            description = "List nearby non-self entities (mobs, projectiles, end crystals, dropped items, etc.) with kinematics, health, owner, and item details.",
            inputSchema = mcpSchema {
                number("radius", "Search radius in blocks. Default 64.", minimum = 0.0, default = 64.0)
                integer(
                    "limit",
                    "Maximum entities returned (1..500). Default 100.",
                    minimum = 1,
                    maximum = 500,
                    default = 100
                )
                string("typeFilter", "Optional substring filter on entity type ID (e.g. 'arrow', 'crystal', 'zombie').")
            },
        ) { args ->
            McpToolResult.json(
                GameStateInspector.getEntities(
                    radius = args.optDouble("radius", 64.0),
                    limit = args.optInt("limit", 100),
                    typeFilter = args.optString("typeFilter"),
                )
            )
        }

        registry.registerTool(
            name = "query_blocks",
            description = "Query block IDs and blockstate properties in a cube around (x, y, z) or around the local player.",
            inputSchema = mcpSchema {
                integer("x", "Center block X (defaults to player X).")
                integer("y", "Center block Y (defaults to player Y).")
                integer("z", "Center block Z (defaults to player Z).")
                integer(
                    "radius",
                    "Cube half-extent in blocks (0..8). Default 2.",
                    minimum = 0,
                    maximum = 8,
                    default = 2
                )
                boolean("includeAir", "Whether to include air blocks. Default false.", default = false)
            },
        ) { args ->
            McpToolResult.json(
                GameStateInspector.queryBlocks(
                    centerX = args.optIntOrNull("x"),
                    centerY = args.optIntOrNull("y"),
                    centerZ = args.optIntOrNull("z"),
                    radius = args.optInt("radius", 2),
                    includeAir = args.optBoolean("includeAir", false),
                )
            )
        }
    }

    private fun registerInputAndControlTools(registry: McpToolRegistry) {
        registry.registerTool(
            name = "mouse_click",
            description = "Click, press, release, or double-click any mouse button in an open GUI screen or in-world. Supports gui, pixel (screenshot coordinates), screen, and normalized (0..1) coordinate spaces.",
            inputSchema = mcpSchema {
                string(
                    "button",
                    "Mouse button: left, right, middle, mouse4..mouse8 (or SDL 1..8). Default 'left'.",
                    default = "left"
                )
                string(
                    "action",
                    "Mouse action: click, press, release, or double_click. Default 'click'.",
                    enumValues = listOf("click", "press", "release", "double_click"),
                    default = "click",
                )
                number("x", "Optional target X coordinate (in coordSpace).")
                number("y", "Optional target Y coordinate (in coordSpace).")
                string(
                    "coordSpace",
                    "Coordinate system for x/y: gui (GUI scaled), pixel (screenshot/framebuffer pixels), screen (window coords), normalized (0..1). Default 'gui'.",
                    enumValues = listOf("gui", "pixel", "screen", "normalized"),
                    default = "gui",
                )
                integer("modifiers", "Optional SDL key modifier bitmask. Default 0.", default = 0)
                integer(
                    "holdTicks",
                    "Number of ticks to hold button for click/press (0 = hold indefinitely on press). Default 1.",
                    minimum = 0,
                    default = 1
                )
                boolean("doubleClick", "Flag click as double-click on GUI screens. Default false.", default = false)
            },
        ) { args ->
            McpToolResult.json(
                InputController.mouseClick(
                    buttonName = args.optString("button", "left") ?: "left",
                    action = args.optString("action", "click") ?: "click",
                    x = args.optDoubleOrNull("x"),
                    y = args.optDoubleOrNull("y"),
                    coordSpace = args.optString("coordSpace", "gui") ?: "gui",
                    modifiers = args.optInt("modifiers", 0),
                    holdTicks = args.optInt("holdTicks", 1),
                    doubleClick = args.optBoolean("doubleClick", false),
                )
            )
        }

        registry.registerTool(
            name = "mouse_move",
            description = "Move the virtual mouse cursor to (x, y) in GUI, pixel (screenshot), screen, or normalized coordinates.",
            inputSchema = mcpSchema {
                number("x", "Target X coordinate.", required = true)
                number("y", "Target Y coordinate.", required = true)
                string(
                    "coordSpace",
                    "Coordinate space: gui, pixel, screen, or normalized. Default 'gui'.",
                    enumValues = listOf("gui", "pixel", "screen", "normalized"),
                    default = "gui",
                )
            },
        ) { args ->
            val x = args.optDoubleOrNull("x") ?: throw IllegalArgumentException("Missing required parameter 'x'")
            val y = args.optDoubleOrNull("y") ?: throw IllegalArgumentException("Missing required parameter 'y'")
            McpToolResult.json(
                InputController.mouseMove(
                    x = x,
                    y = y,
                    coordSpace = args.optString("coordSpace", "gui") ?: "gui",
                )
            )
        }

        registry.registerTool(
            name = "mouse_drag",
            description = "Drag the mouse from (fromX, fromY) to (toX, toY) on an open GUI screen (useful for sliders, ClickGUI panels, HUD editor).",
            inputSchema = mcpSchema {
                number("fromX", "Start X coordinate.", required = true)
                number("fromY", "Start Y coordinate.", required = true)
                number("toX", "End X coordinate.", required = true)
                number("toY", "End Y coordinate.", required = true)
                string("button", "Mouse button (left/right/middle). Default 'left'.", default = "left")
                string(
                    "coordSpace",
                    "Coordinate space: gui, pixel, screen, or normalized. Default 'gui'.",
                    enumValues = listOf("gui", "pixel", "screen", "normalized"),
                    default = "gui",
                )
                integer("steps", "Interpolation steps (1..64). Default 8.", minimum = 1, maximum = 64, default = 8)
            },
        ) { args ->
            val fromX = args.optDoubleOrNull("fromX") ?: throw IllegalArgumentException("Missing 'fromX'")
            val fromY = args.optDoubleOrNull("fromY") ?: throw IllegalArgumentException("Missing 'fromY'")
            val toX = args.optDoubleOrNull("toX") ?: throw IllegalArgumentException("Missing 'toX'")
            val toY = args.optDoubleOrNull("toY") ?: throw IllegalArgumentException("Missing 'toY'")
            McpToolResult.json(
                InputController.mouseDrag(
                    fromX = fromX,
                    fromY = fromY,
                    toX = toX,
                    toY = toY,
                    buttonName = args.optString("button", "left") ?: "left",
                    coordSpace = args.optString("coordSpace", "gui") ?: "gui",
                    steps = args.optInt("steps", 8),
                )
            )
        }

        registry.registerTool(
            name = "mouse_scroll",
            description = "Send a mouse scroll wheel event to the open GUI screen or hotbar.",
            inputSchema = mcpSchema {
                number("deltaY", "Vertical scroll amount (positive = up, negative = down).", required = true)
                number("deltaX", "Horizontal scroll amount. Default 0.", default = 0.0)
                number("x", "Optional cursor X coordinate before scrolling.")
                number("y", "Optional cursor Y coordinate before scrolling.")
                string(
                    "coordSpace",
                    "Coordinate space for x/y: gui, pixel, screen, or normalized. Default 'gui'.",
                    enumValues = listOf("gui", "pixel", "screen", "normalized"),
                    default = "gui",
                )
            },
        ) { args ->
            val deltaY = args.optDoubleOrNull("deltaY") ?: throw IllegalArgumentException("Missing 'deltaY'")
            McpToolResult.json(
                InputController.mouseScroll(
                    deltaY = deltaY,
                    deltaX = args.optDouble("deltaX", 0.0),
                    x = args.optDoubleOrNull("x"),
                    y = args.optDoubleOrNull("y"),
                    coordSpace = args.optString("coordSpace", "gui") ?: "gui",
                )
            )
        }

        registry.registerTool(
            name = "key_input",
            description = "Tap, press, hold for N ticks, or release a keyboard key (e.g. 'w', 'space', 'escape', 'enter', 'rcontrol', 'f3', 'key.keyboard.e', or raw SDL scancode).",
            inputSchema = mcpSchema {
                string("key", "Key name (e.g. 'w', 'space', 'escape', 'rcontrol') or SDL scancode.", required = true)
                string(
                    "action",
                    "Action: tap, press, hold, or release. Default 'tap'.",
                    enumValues = listOf("tap", "press", "hold", "release"),
                    default = "tap",
                )
                integer("modifiers", "Optional SDL modifier mask. Default 0.", default = 0)
                integer(
                    "holdTicks",
                    "Duration in client ticks for tap/hold (0 = indefinite for press). Default 1.",
                    minimum = 0,
                    default = 1
                )
            },
        ) { args ->
            McpToolResult.json(
                InputController.pressKey(
                    keyName = args.reqString("key"),
                    action = args.optString("action", "tap") ?: "tap",
                    modifiers = args.optInt("modifiers", 0),
                    holdTicks = args.optInt("holdTicks", 1),
                )
            )
        }

        registry.registerTool(
            name = "type_text",
            description = "Type Unicode text into the currently active GUI screen / input box / chat.",
            inputSchema = mcpSchema {
                string("text", "Text to type.", required = true)
                boolean("pressEnter", "Press Enter after typing. Default false.", default = false)
            },
        ) { args ->
            McpToolResult.json(
                InputController.typeText(
                    text = args.optString("text") ?: throw IllegalArgumentException("Missing 'text'"),
                    pressEnter = args.optBoolean("pressEnter", false),
                )
            )
        }

        registry.registerTool(
            name = "release_all_inputs",
            description = "Release all virtually held keys and mouse buttons triggered through DebugBridge.",
            inputSchema = mcpSchema(),
        ) {
            McpToolResult.json(InputController.releaseAllInputs())
        }

        registry.registerTool(
            name = "set_look",
            description = "Set or adjust the local player's camera yaw and pitch angles (in degrees).",
            inputSchema = mcpSchema {
                number("yaw", "Target yaw angle (or delta if relative=true).")
                number("pitch", "Target pitch angle in [-90, 90] (or delta if relative=true).")
                boolean(
                    "relative",
                    "Add yaw/pitch to current rotation instead of setting absolute values. Default false.",
                    default = false
                )
            },
        ) { args ->
            McpToolResult.json(
                InputController.setLook(
                    yaw = args.optDoubleOrNull("yaw")?.toFloat(),
                    pitch = args.optDoubleOrNull("pitch")?.toFloat(),
                    relative = args.optBoolean("relative", false),
                )
            )
        }

        registry.registerTool(
            name = "select_hotbar_slot",
            description = "Select a hotbar slot (0..8) for the local player.",
            inputSchema = mcpSchema {
                integer("slot", "Hotbar slot index 0..8.", required = true, minimum = 0, maximum = 8)
            },
        ) { args ->
            val slot = args.optIntOrNull("slot") ?: throw IllegalArgumentException("Missing 'slot'")
            McpToolResult.json(InputController.selectHotbarSlot(slot))
        }

        registry.registerTool(
            name = "open_screen",
            description = "Open or close a game/Epsilon GUI screen ('clickgui', 'hud_editor', 'inventory', 'pause', 'chat', or 'close').",
            inputSchema = mcpSchema {
                string(
                    "target",
                    "Target screen: clickgui, hud_editor, inventory, pause, chat, or close.",
                    required = true,
                    enumValues = listOf("clickgui", "hud_editor", "inventory", "pause", "chat", "close"),
                )
            },
        ) { args ->
            McpToolResult.json(InputController.openScreen(args.reqString("target")))
        }

        registry.registerTool(
            name = "send_chat_or_command",
            description = "Send a chat message, run a server /command, or execute an Epsilon client command (e.g. '.module KillAura true').",
            inputSchema = mcpSchema {
                string("message", "Chat message or command string.", required = true)
                string(
                    "mode",
                    "Execution mode: auto, client (Epsilon command), server_command, or chat. Default 'auto'.",
                    enumValues = listOf("auto", "client", "server_command", "chat"),
                    default = "auto",
                )
            },
        ) { args ->
            McpToolResult.json(
                InputController.sendChatOrCommand(
                    message = args.reqString("message"),
                    mode = args.optString("mode", "auto") ?: "auto",
                )
            )
        }
    }

    private fun registerModuleTools(registry: McpToolRegistry) {
        registry.registerTool(
            name = "list_modules",
            description = "List Epsilon modules and HUD elements with their enabled state, category, keybind, and setting counts.",
            inputSchema = mcpSchema {
                string("category", "Optional category filter: combat, player, movement, render, hud, client.")
                boolean("enabledOnly", "Optional filter: true = enabled only, false = disabled only.")
                string("search", "Optional case-insensitive substring filter on module name or translated name.")
                boolean("includeHud", "Include HUD elements. Default true.", default = true)
            },
        ) { args ->
            McpToolResult.json(
                ModuleController.listModules(
                    category = args.optString("category"),
                    enabledOnly = args.optBooleanOrNull("enabledOnly"),
                    search = args.optString("search"),
                    includeHud = args.optBoolean("includeHud", true),
                )
            )
        }

        registry.registerTool(
            name = "get_module",
            description = "Inspect a specific Epsilon module or HUD element, including all its settings, types, values, ranges, and enum options.",
            inputSchema = mcpSchema {
                string("name", "Module or HUD element name (exact, translated, or spaceless).", required = true)
            },
        ) { args ->
            McpToolResult.json(ModuleController.getModuleDetail(args.reqString("name")))
        }

        registry.registerTool(
            name = "set_module_state",
            description = "Enable, disable, or toggle one or multiple Epsilon modules / HUD elements.",
            inputSchema = mcpSchema {
                string("name", "Single module or HUD element name (alternative to 'modules').")
                stringArray("modules", "Batch list of module names to update with the same enabled/toggle action.")
                boolean(
                    "enabled",
                    "Target enabled state (true = enable, false = disable). Omit or set toggle=true to toggle."
                )
                boolean("toggle", "Toggle current enabled state. Default false.", default = false)
            },
        ) { args ->
            val enabled = args.optBooleanOrNull("enabled")
            val toggle = args.optBoolean("toggle", false)
            val batch = args.optStringList("modules")
            if (!batch.isNullOrEmpty()) {
                val results = JsonArray()
                for (modName in batch) {
                    results.add(ModuleController.setModuleState(modName, enabled, toggle))
                }
                McpToolResult.json(JsonObject().apply {
                    addProperty("ok", true)
                    addProperty("count", results.size())
                    add("results", results)
                })
            } else {
                McpToolResult.json(ModuleController.setModuleState(args.reqString("name"), enabled, toggle))
            }
        }

        registry.registerTool(
            name = "set_module_setting",
            description = "Update any setting on an Epsilon module or HUD element (boolean, integer, number, enum, string, keybind, color, string_list, registry_list, or trigger button).",
            inputSchema = mcpSchema {
                string("module", "Module or HUD element name.", required = true)
                string("setting", "Setting name or display name.", required = true)
                any("value", "New setting value (omit for button settings).")
            },
        ) { args ->
            McpToolResult.json(
                ModuleController.setSettingValue(
                    moduleName = args.reqString("module"),
                    settingName = args.reqString("setting"),
                    value = args.get("value"),
                )
            )
        }

        registry.registerTool(
            name = "get_module_debug_data",
            description = "Read custom live debug telemetry and recent debug events published by modules via Module.collectDebugData / updateDebugData / emitDebugEvent.",
            inputSchema = mcpSchema {
                string(
                    "module",
                    "Optional module or debug provider name (omit to return all modules exposing debug data)."
                )
                boolean(
                    "includeDisabled",
                    "Include disabled modules when querying all modules. Default false.",
                    default = false
                )
                boolean("includeEvents", "Include recent discrete module debug events. Default true.", default = true)
                integer(
                    "eventLimit",
                    "Maximum recent events to return (0..256). Default 50.",
                    minimum = 0,
                    maximum = 256,
                    default = 50
                )
            },
        ) { args ->
            McpToolResult.json(
                ModuleController.getModuleDebugData(
                    moduleName = args.optString("module"),
                    includeDisabled = args.optBoolean("includeDisabled", false),
                    includeEvents = args.optBoolean("includeEvents", true),
                    eventLimit = args.optInt("eventLimit", 50),
                )
            )
        }

        registry.registerTool(
            name = "manage_config",
            description = "List, save, save_as, switch, reload, or create Epsilon configuration profiles.",
            inputSchema = mcpSchema {
                string(
                    "action",
                    "Config operation: list, save, save_as, switch, reload, or new.",
                    required = true,
                    enumValues = listOf("list", "save", "save_as", "switch", "reload", "new"),
                )
                string("name", "Config profile name (required for save_as, switch, new).")
            },
        ) { args ->
            McpToolResult.json(
                ModuleController.manageConfig(
                    action = args.reqString("action"),
                    name = args.optString("name"),
                )
            )
        }
    }

    private fun registerRecorderTools(registry: McpToolRegistry) {
        registry.registerTool(
            name = "recorder_start",
            description = "Start a local GameRecorder session to capture timestamped tick frames (local/remote player movement, actions, inventory durability & enchantments, entities), high-frequency operation events, and optional Palette+RLE chunk voxel snapshots for AI dataset modeling.",
            inputSchema = mcpSchema {
                string("sessionName", "Optional label appended to the session folder name.")
                number(
                    "durationSeconds",
                    "Auto-stop after this many seconds (0 = manual stop). Default 0.",
                    minimum = 0.0,
                    default = 0.0
                )
                integer(
                    "maxTicks",
                    "Optional auto-stop after N sampled ticks (0 = unlimited). Default 0.",
                    minimum = 0,
                    default = 0
                )
                integer(
                    "sampleIntervalTicks",
                    "Record 1 tick frame every N ticks (1 = full 20Hz). Default 1.",
                    minimum = 1,
                    maximum = 200,
                    default = 1
                )
                boolean(
                    "recordLocalPlayer",
                    "Record local player kinematics, input, vitals, and crosshair. Default true.",
                    default = true
                )
                boolean(
                    "recordInventory",
                    "Record full local inventory with item durability & enchantments. Default true.",
                    default = true
                )
                boolean(
                    "recordRemotePlayers",
                    "Record opponent/remote players movement, actions, equipment durability & enchantments. Default true.",
                    default = true
                )
                number(
                    "playerRadius",
                    "Max distance in blocks for remote players (0 = all loaded). Default 128.",
                    minimum = 0.0,
                    default = 128.0
                )
                stringArray("targetPlayers", "Optional whitelist of remote player names to record (empty = all).")
                boolean(
                    "recordEntities",
                    "Record nearby non-player entities (projectiles, crystals, items, mobs). Default true.",
                    default = true
                )
                number(
                    "entityRadius",
                    "Max distance in blocks for entities. Default 48.",
                    minimum = 0.0,
                    default = 48.0
                )
                boolean(
                    "recordOperations",
                    "Record timestamped operation/packet events (attacks, swings, item use, equipment changes, damage, totem pops, remote state transitions). Default true.",
                    default = true
                )
                boolean(
                    "recordRawInputs",
                    "Also record raw keyboard & mouse press events. Default false.",
                    default = false
                )
                boolean(
                    "recordChunks",
                    "Enable saving surrounding chunk voxel data (Palette+RLE sections + live block updates). Default false.",
                    default = false
                )
                integer(
                    "chunkRadius",
                    "Chunk snapshot radius around local player (0..12). Default 3.",
                    minimum = 0,
                    maximum = 12,
                    default = 3
                )
                boolean(
                    "chunkIncludeBlockProperties",
                    "Include full blockstate properties in chunk/block data (false = block IDs only). Default true.",
                    default = true
                )
                boolean(
                    "recordBlockChanges",
                    "Record real-time block change packets into events.jsonl. Default true.",
                    default = true
                )
                boolean(
                    "recordActiveModules",
                    "Record active Epsilon modules list per tick. Default true.",
                    default = true
                )
                boolean(
                    "recordModuleDebugData",
                    "Record custom per-module debug snapshots (ticks.jsonl moduleDebug) and debug events (events.jsonl module_debug). Default true.",
                    default = true
                )
                boolean("compress", "Write gzip-compressed .jsonl.gz files. Default false.", default = false)
                string("outputDir", "Optional custom output directory (defaults to ~/.epsilon/recordings).")
            },
        ) { args ->
            val options = RecordingOptions(
                sessionName = args.optString("sessionName"),
                durationSeconds = args.optDouble("durationSeconds", 0.0),
                maxTicks = args.optInt("maxTicks", 0),
                sampleIntervalTicks = args.optInt("sampleIntervalTicks", 1),
                recordLocalPlayer = args.optBoolean("recordLocalPlayer", true),
                recordInventory = args.optBoolean("recordInventory", true),
                recordRemotePlayers = args.optBoolean("recordRemotePlayers", true),
                playerRadius = args.optDouble("playerRadius", 128.0),
                targetPlayers = args.optStringList("targetPlayers")?.toSet() ?: emptySet(),
                recordEntities = args.optBoolean("recordEntities", true),
                entityRadius = args.optDouble("entityRadius", 48.0),
                recordOperations = args.optBoolean("recordOperations", true),
                recordRawInputs = args.optBoolean("recordRawInputs", false),
                recordChunks = args.optBoolean("recordChunks", false),
                chunkRadius = args.optInt("chunkRadius", 3),
                chunkIncludeBlockProperties = args.optBoolean("chunkIncludeBlockProperties", true),
                recordBlockChanges = args.optBoolean("recordBlockChanges", true),
                recordActiveModules = args.optBoolean("recordActiveModules", true),
                recordModuleDebugData = args.optBoolean("recordModuleDebugData", true),
                compress = args.optBoolean("compress", false),
                outputDir = args.optString("outputDir"),
            )
            McpToolResult.json(GameRecorder.start(options))
        }

        registry.registerTool(
            name = "recorder_stop",
            description = "Stop the active local GameRecorder session, flush all buffered JSONL streams, finalize manifest.json, and return stats and file paths.",
            inputSchema = mcpSchema(),
        ) {
            McpToolResult.json(GameRecorder.stop("mcp_stop"))
        }

        registry.registerTool(
            name = "recorder_status",
            description = "Get current GameRecorder status, active session ID, elapsed/remaining duration, tick/event/chunk counters, and output directory.",
            inputSchema = mcpSchema(),
        ) {
            McpToolResult.json(GameRecorder.status())
        }

        registry.registerTool(
            name = "recorder_snapshot_chunks",
            description = "Capture a timestamped chunk voxel snapshot around the local player into the active recording session (or as a standalone JSONL file if not recording).",
            inputSchema = mcpSchema {
                integer("radius", "Chunk radius around local player (0..12).", minimum = 0, maximum = 12)
                boolean("includeBlockProperties", "Include full blockstate properties. Default true.", default = true)
            },
        ) { args ->
            McpToolResult.json(
                GameRecorder.snapshotChunks(
                    radius = args.optIntOrNull("radius"),
                    includeBlockProperties = args.optBooleanOrNull("includeBlockProperties"),
                )
            )
        }

        registry.registerTool(
            name = "recorder_list_sessions",
            description = "List local GameRecorder sessions stored on disk with their manifest metadata and statistics.",
            inputSchema = mcpSchema {
                string("outputDir", "Optional custom recordings root directory.")
                integer(
                    "limit",
                    "Maximum sessions returned (1..200). Default 50.",
                    minimum = 1,
                    maximum = 200,
                    default = 50
                )
            },
        ) { args ->
            McpToolResult.json(
                GameRecorder.listSessions(
                    outputDir = args.optString("outputDir"),
                    limit = args.optInt("limit", 50),
                )
            )
        }

        registry.registerTool(
            name = "recorder_inspect_session",
            description = "Read the manifest and sample ticks/events from a saved local GameRecorder session to verify schema and inspect captured data.",
            inputSchema = mcpSchema {
                string(
                    "sessionId",
                    "Session directory name returned by recorder_list_sessions or recorder_start.",
                    required = true
                )
                integer(
                    "sampleTicks",
                    "Number of initial tick frames to preview (0..50). Default 3.",
                    minimum = 0,
                    maximum = 50,
                    default = 3
                )
                integer(
                    "sampleEvents",
                    "Number of initial operation events to preview (0..100). Default 10.",
                    minimum = 0,
                    maximum = 100,
                    default = 10
                )
                string("outputDir", "Optional custom recordings root directory.")
            },
        ) { args ->
            McpToolResult.json(
                GameRecorder.inspectSession(
                    sessionId = args.reqString("sessionId"),
                    sampleTicks = args.optInt("sampleTicks", 3),
                    sampleEvents = args.optInt("sampleEvents", 10),
                    outputDir = args.optString("outputDir"),
                )
            )
        }
    }

    private fun registerPacketRecorderTools(registry: McpToolRegistry) {
        registry.registerTool(
            name = "packet_recorder_start",
            description = "Start a selective PacketRecorder session capturing clientbound and/or serverbound Minecraft packets (filtered by direction, include/exclude packet names, PacketType IDs, or wildcards) with full field serialization to JSONL.",
            inputSchema = mcpSchema {
                string("sessionName", "Optional label appended to the packet recording folder name.")
                number(
                    "durationSeconds",
                    "Auto-stop after this many seconds (0 = manual stop). Default 0.",
                    minimum = 0.0,
                    default = 0.0
                )
                integer(
                    "maxPackets",
                    "Auto-stop after N matched packets (0 = unlimited). Default 0.",
                    minimum = 0,
                    default = 0
                )
                boolean(
                    "recordSend",
                    "Record outgoing serverbound packets (PacketEvent.Send). Default true.",
                    default = true
                )
                boolean(
                    "recordReceive",
                    "Record incoming clientbound packets (PacketEvent.Receive). Default true.",
                    default = true
                )
                stringArray(
                    "includePackets",
                    "Optional whitelist of packet filters (class/superclass name e.g. 'ServerboundMovePlayerPacket', PacketType e.g. 'move_player_pos_rot', or glob e.g. '*Attack*'). Empty = all."
                )
                stringArray(
                    "excludePackets",
                    "Optional blacklist of packet filters applied after includePackets (e.g. '*KeepAlive*', '*Chunk*')."
                )
                boolean(
                    "includeCancelled",
                    "Whether to record packets whose PacketEvent was cancelled by a module. Default true.",
                    default = true
                )
                boolean("includeFields", "Serialize packet field payloads into JSON. Default true.", default = true)
                integer(
                    "maxFieldDepth",
                    "Maximum recursive field serialization depth (1..6). Default 3.",
                    minimum = 1,
                    maximum = 6,
                    default = 3
                )
                integer(
                    "maxCollectionItems",
                    "Maximum elements serialized per collection/map/array (1..256). Default 32.",
                    minimum = 1,
                    maximum = 256,
                    default = 32
                )
                boolean("compress", "Write gzip-compressed packets.jsonl.gz. Default false.", default = false)
                string("outputDir", "Optional custom output directory (defaults to ~/.epsilon/packet_recordings).")
            },
        ) { args ->
            val options = PacketRecordingOptions(
                sessionName = args.optString("sessionName"),
                durationSeconds = args.optDouble("durationSeconds", 0.0),
                maxPackets = args.optInt("maxPackets", 0),
                recordSend = args.optBoolean("recordSend", true),
                recordReceive = args.optBoolean("recordReceive", true),
                includePackets = args.optStringList("includePackets")?.toSet() ?: emptySet(),
                excludePackets = args.optStringList("excludePackets")?.toSet() ?: emptySet(),
                includeCancelled = args.optBoolean("includeCancelled", true),
                includeFields = args.optBoolean("includeFields", true),
                maxFieldDepth = args.optInt("maxFieldDepth", 3),
                maxCollectionItems = args.optInt("maxCollectionItems", 32),
                compress = args.optBoolean("compress", false),
                outputDir = args.optString("outputDir"),
            )
            McpToolResult.json(PacketRecorder.start(options))
        }

        registry.registerTool(
            name = "packet_recorder_stop",
            description = "Stop the active PacketRecorder session, flush buffered packets.jsonl, finalize manifest.json, and return stats and per-packet counts.",
            inputSchema = mcpSchema(),
        ) {
            McpToolResult.json(PacketRecorder.stop("mcp_stop"))
        }

        registry.registerTool(
            name = "packet_recorder_status",
            description = "Get live PacketRecorder status, active session ID, elapsed/remaining duration, packet counters, and countsByPacket.",
            inputSchema = mcpSchema(),
        ) {
            McpToolResult.json(PacketRecorder.status())
        }

        registry.registerTool(
            name = "packet_recorder_list_sessions",
            description = "List saved local PacketRecorder sessions stored on disk.",
            inputSchema = mcpSchema {
                string("outputDir", "Optional custom packet recordings root directory.")
                integer(
                    "limit",
                    "Maximum sessions returned (1..200). Default 50.",
                    minimum = 1,
                    maximum = 200,
                    default = 50
                )
            },
        ) { args ->
            McpToolResult.json(
                PacketRecorder.listSessions(
                    outputDir = args.optString("outputDir"),
                    limit = args.optInt("limit", 50),
                )
            )
        }

        registry.registerTool(
            name = "packet_recorder_inspect_session",
            description = "Read manifest and sample packets from a saved PacketRecorder session, optionally filtering by direction or packet name/type.",
            inputSchema = mcpSchema {
                string(
                    "sessionId",
                    "Session directory name returned by packet_recorder_start or packet_recorder_list_sessions.",
                    required = true
                )
                integer(
                    "limit",
                    "Maximum sample packets to return (1..200). Default 20.",
                    minimum = 1,
                    maximum = 200,
                    default = 20
                )
                string("direction", "Optional direction filter: send, receive, or both.")
                string("packetFilter", "Optional case-insensitive substring filter on packetName or packetType.")
                string("outputDir", "Optional custom packet recordings root directory.")
            },
        ) { args ->
            McpToolResult.json(
                PacketRecorder.inspectSession(
                    sessionId = args.reqString("sessionId"),
                    limit = args.optInt("limit", 20),
                    direction = args.optString("direction"),
                    packetFilter = args.optString("packetFilter"),
                    outputDir = args.optString("outputDir"),
                )
            )
        }

        registry.registerTool(
            name = "packet_recorder_list_seen_types",
            description = "List packet types observed in recent client traffic (with direction, packetName, packetType, and counts) to help construct includePackets/excludePackets filters.",
            inputSchema = mcpSchema {
                string("direction", "Optional filter: send, receive, or both.")
                string("search", "Optional case-insensitive substring filter on packet name or type.")
                integer(
                    "limit",
                    "Maximum packet types returned (1..500). Default 100.",
                    minimum = 1,
                    maximum = 500,
                    default = 100
                )
                boolean("reset", "Clear seen packet counters after reading. Default false.", default = false)
            },
        ) { args ->
            McpToolResult.json(
                PacketRecorder.listSeenTypes(
                    direction = args.optString("direction"),
                    search = args.optString("search"),
                    limit = args.optInt("limit", 100),
                    reset = args.optBoolean("reset", false),
                )
            )
        }
    }

    private fun registerResources(registry: McpToolRegistry) {
        registry.registerResource(
            uri = "epsilon://status",
            name = "Epsilon Game & Bridge Status",
            description = "Live status of the Minecraft client, DebugBridge MCP server, and active player.",
        ) {
            McpJson.pretty.toJson(GameStateInspector.getGameState())
        }

        registry.registerResource(
            uri = "epsilon://modules",
            name = "Epsilon Modules & HUD List",
            description = "All registered Epsilon modules and HUD elements with their current enabled state.",
        ) {
            McpJson.pretty.toJson(ModuleController.listModules(includeHud = true))
        }

        registry.registerResource(
            uri = "epsilon://recorder/status",
            name = "GameRecorder Status",
            description = "Live status of the local GameRecorder.",
        ) {
            McpJson.pretty.toJson(GameRecorder.status())
        }

        registry.registerResource(
            uri = "epsilon://recorder/sessions",
            name = "GameRecorder Local Sessions",
            description = "Manifest summaries of saved local recordings.",
        ) {
            McpJson.pretty.toJson(GameRecorder.listSessions())
        }

        registry.registerResource(
            uri = "epsilon://debug/modules",
            name = "Module Custom Debug Telemetry",
            description = "Live custom debug snapshots and recent events published by active Epsilon modules.",
        ) {
            McpJson.pretty.toJson(ModuleController.getModuleDebugData(includeDisabled = false, includeEvents = true))
        }

        registry.registerResource(
            uri = "epsilon://packet_recorder/status",
            name = "PacketRecorder Status",
            description = "Live status of the selective PacketRecorder.",
        ) {
            McpJson.pretty.toJson(PacketRecorder.status())
        }

        registry.registerResource(
            uri = "epsilon://packet_recorder/sessions",
            name = "PacketRecorder Local Sessions",
            description = "Manifest summaries of saved local packet recordings.",
        ) {
            McpJson.pretty.toJson(PacketRecorder.listSessions())
        }
    }

}
