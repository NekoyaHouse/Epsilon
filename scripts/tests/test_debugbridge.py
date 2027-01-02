"""Unit tests for the scripts.debugbridge Python SDK and GameTest harness."""

from __future__ import annotations

import base64
import contextlib
import gzip
import http.server
import io
import json
import math
import tempfile
import threading
import unittest
from pathlib import Path
from typing import Any

from scripts.debugbridge import (
    BridgeConnectionError,
    DebugBridge,
    GameTestAssertionError,
    GameTestContext,
    GameTestSuite,
    GameTestTimeoutError,
    McpProtocolError,
    PacketRecordingOptions,
    PacketRecordingSession,
    RecordingOptions,
    RecordingSession,
    ToolExecutionError,
    connect,
    decode_section,
    decode_section_3d,
    gametest,
)

# Minimal valid 1x1 PNG bytes for screenshot tests
FAKE_PNG = base64.b64decode(
    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
)


class _FakeBridgeState:
    """In-memory mock mimicking DebugBridgeTools.kt + McpHttpServer.kt + GameRecorder.kt."""

    def __init__(self, recordings_root: Path) -> None:
        self.recordings_root = recordings_root
        self.game_time = 1000
        self.in_world = True
        self.player_x = 0.0
        self.player_y = 64.0
        self.player_z = 0.0
        self.player_yaw = 0.0
        self.player_pitch = 0.0
        self.crouching = False
        self.screen_class = ""
        self.screen_title = ""
        self.widgets: list[dict[str, Any]] = []
        self.selected_slot = 0
        self.held_keys: list[str] = []
        self.calls: list[tuple[str, dict[str, Any]]] = []
        self.deleted_sessions: list[str] = []
        self.modules: dict[str, dict[str, Any]] = {
            "Sprint": {
                "name": "Sprint",
                "translatedName": "Sprint",
                "category": "movement",
                "isHud": False,
                "enabled": False,
                "hidden": False,
                "favorite": False,
                "keyBind": 0,
                "keyBindLabel": "NONE",
                "bindMode": "TOGGLE",
                "settingCount": 3,
                "settings": [
                    {"name": "Mode", "displayName": "Mode", "type": "enum", "value": "Legit", "options": ["Legit", "Omni"], "visible": True, "supported": True},
                    {"name": "Accent", "displayName": "Accent", "type": "color", "hex": "#FF112233", "argb": -15654349, "rainbow": False, "rainbowSpeed": 1.0, "allowAlpha": True, "visible": True, "supported": True},
                    {"name": "Reset", "displayName": "Reset", "type": "button", "visible": True, "supported": True},
                ],
            },
            "KillAura": {
                "name": "KillAura",
                "translatedName": "Kill Aura",
                "category": "combat",
                "isHud": False,
                "enabled": True,
                "hidden": False,
                "favorite": False,
                "keyBind": 0,
                "keyBindLabel": "NONE",
                "bindMode": "TOGGLE",
                "settingCount": 1,
                "settings": [
                    {"name": "Range", "displayName": "Range", "type": "number", "value": 3.5, "min": 1.0, "max": 6.0, "step": 0.1, "visible": True, "supported": True},
                ],
            },
        }
        self.active_recording: dict[str, Any] | None = None
        self.active_packet_recording: dict[str, Any] | None = None
        self.session_counter = 0

    def handle_tool(self, name: str, args: dict[str, Any]) -> dict[str, Any]:
        self.calls.append((name, dict(args)))

        if name == "get_game_state":
            self.game_time += 2
            payload = {
                "timestampMs": 1700000000000,
                "epsilonVersion": "2027.1.1",
                "fps": 120,
                "paused": False,
                "inWorld": self.in_world,
                "windowActive": True,
                "mouseGrabbed": not bool(self.screen_class),
                "screenClass": self.screen_class,
                "screenTitle": self.screen_title,
                "guiScaledWidth": 640,
                "guiScaledHeight": 360,
                "framebufferWidth": 1280,
                "framebufferHeight": 720,
                "guiScale": 2,
                "singleplayer": True,
                "serverAddress": "singleplayer",
                "serverName": "",
                "accountName": "TestAgent",
                "dimension": "minecraft:overworld",
                "gameTime": self.game_time,
                "clockTime": 6000,
                "loadedChunks": 49,
                "playerCount": 1,
                "enabledModules": [m["name"] for m in self.modules.values() if m["enabled"]],
            }
            if self.in_world:
                payload["player"] = {
                    "entityId": 1,
                    "uuid": "00000000-0000-0000-0000-000000000001",
                    "name": "TestAgent",
                    "x": self.player_x,
                    "y": self.player_y,
                    "z": self.player_z,
                    "dx": 0.0,
                    "dy": 0.0,
                    "dz": 0.0,
                    "vx": 0.0,
                    "vy": 0.0,
                    "vz": 0.0,
                    "speed": 0.0,
                    "horizontalSpeed": 0.0,
                    "yaw": self.player_yaw,
                    "pitch": self.player_pitch,
                    "headYaw": self.player_yaw,
                    "bodyYaw": self.player_yaw,
                    "onGround": True,
                    "pose": "STANDING",
                    "sprinting": False,
                    "crouching": self.crouching,
                    "swimming": False,
                    "fallFlying": False,
                    "inWater": False,
                    "inLava": False,
                    "health": 20.0,
                    "maxHealth": 20.0,
                    "absorption": 0.0,
                    "armor": 0,
                    "food": 20,
                    "saturation": 5.0,
                    "hurtTime": 0,
                    "attackCooldown": 1.0,
                    "swinging": False,
                    "isUsingItem": False,
                    "isBlocking": False,
                    "creative": True,
                    "spectator": False,
                    "effects": [],
                    "equipment": {},
                }
            return _ok_json(payload)

        if name == "get_screen_info":
            return _ok_json(
                {
                    "hasScreen": bool(self.screen_class),
                    "screenClass": self.screen_class,
                    "screenSimpleName": self.screen_class.split(".")[-1] if self.screen_class else "",
                    "screenTitle": self.screen_title,
                    "windowActive": True,
                    "mouseGrabbed": not bool(self.screen_class),
                    "guiScaledWidth": 640,
                    "guiScaledHeight": 360,
                    "screenWidth": 1280,
                    "screenHeight": 720,
                    "framebufferWidth": 1280,
                    "framebufferHeight": 720,
                    "guiScale": 2,
                    "mouseGuiX": 320.0,
                    "mouseGuiY": 180.0,
                    "widgets": self.widgets,
                }
            )

        if name == "take_screenshot":
            meta = {
                "ok": True,
                "width": 1,
                "height": 1,
                "originalWidth": 1280,
                "originalHeight": 720,
                "bytes": len(FAKE_PNG),
                "timestampMs": 1700000000000,
            }
            return {
                "content": [
                    {"type": "image", "data": base64.b64encode(FAKE_PNG).decode("ascii"), "mimeType": "image/png"},
                    {"type": "text", "text": json.dumps(meta)},
                ],
                "structuredContent": meta,
            }

        if name == "get_inventory":
            return _ok_json(
                {
                    "selectedSlot": self.selected_slot,
                    "equipment": {},
                    "items": [
                        {
                            "slot": 0,
                            "id": "minecraft:netherite_sword",
                            "count": 1,
                            "displayName": "Netherite Sword",
                            "damageable": True,
                            "damage": 10,
                            "maxDamage": 2031,
                            "remainingDurability": 2021,
                            "durabilityRatio": 2021 / 2031,
                            "enchantments": [{"id": "minecraft:sharpness", "level": 5}],
                        },
                        {
                            "slot": 1,
                            "id": "minecraft:golden_apple",
                            "count": 16,
                            "displayName": "Golden Apple",
                            "damageable": False,
                            "isFood": True,
                        },
                    ],
                }
            )

        if name == "get_players":
            return _ok_json({"timestampMs": 1700000000000, "count": 0, "players": []})

        if name == "get_entities":
            return _ok_json({"timestampMs": 1700000000000, "totalMatched": 0, "returned": 0, "entities": []})

        if name == "query_blocks":
            cx = int(args.get("x", 0))
            cy = int(args.get("y", 63))
            cz = int(args.get("z", 0))
            return _ok_json(
                {
                    "centerX": cx,
                    "centerY": cy,
                    "centerZ": cz,
                    "radius": int(args.get("radius", 2)),
                    "count": 1,
                    "blocks": [{"x": cx, "y": cy, "z": cz, "id": "minecraft:grass_block", "state": "minecraft:grass_block[snowy=false]"}],
                }
            )

        if name in ("mouse_click", "mouse_move", "mouse_drag", "mouse_scroll"):
            return _ok_json({"ok": True, **args})

        if name == "key_input":
            key = str(args.get("key", ""))
            action = str(args.get("action", "tap"))
            if action in ("press", "hold"):
                self.held_keys.append(key)
                if key == "w":
                    self.player_z += 3.0
            elif action == "release" and key in self.held_keys:
                self.held_keys.remove(key)
            return _ok_json({"ok": True, "key": key, "action": action})

        if name == "release_all_inputs":
            count = len(self.held_keys)
            self.held_keys.clear()
            return _ok_json({"ok": True, "releasedCount": count})

        if name == "type_text":
            return _ok_json({"ok": True, "length": len(str(args.get("text", "")))})

        if name == "set_look":
            if "yaw" in args:
                self.player_yaw = (self.player_yaw + float(args["yaw"])) if args.get("relative") else float(args["yaw"])
            if "pitch" in args:
                raw_p = (self.player_pitch + float(args["pitch"])) if args.get("relative") else float(args["pitch"])
                self.player_pitch = max(-90.0, min(90.0, raw_p))
            return _ok_json({"ok": True, "yaw": self.player_yaw, "pitch": self.player_pitch})

        if name == "select_hotbar_slot":
            self.selected_slot = int(args["slot"])
            return _ok_json({"ok": True, "selectedSlot": self.selected_slot, "item": "Netherite Sword"})

        if name == "open_screen":
            target = str(args["target"])
            if target == "close":
                self.screen_class = ""
                self.screen_title = ""
                self.widgets = []
            else:
                self.screen_class = f"com.github.epsilon.{target.title()}Screen"
                self.screen_title = target
                self.widgets = [
                    {
                        "type": "Button",
                        "message": "Confirm",
                        "x": 100,
                        "y": 50,
                        "width": 80,
                        "height": 20,
                        "centerX": 140.0,
                        "centerY": 60.0,
                        "active": True,
                        "visible": True,
                    }
                ]
            return _ok_json({"ok": True, "screenClass": self.screen_class or "none", "screenTitle": self.screen_title})

        if name == "send_chat_or_command":
            return _ok_json({"ok": True, "executedAs": args.get("mode", "auto"), "message": args.get("message", "")})

        if name == "list_modules":
            mods = list(self.modules.values())
            if args.get("enabledOnly") is not None:
                mods = [m for m in mods if m["enabled"] == bool(args["enabledOnly"])]
            return _ok_json({"count": len(mods), "modules": mods})

        if name == "get_module":
            mod = self._find_mod(str(args["name"]))
            if mod is None:
                return _err(f"Module '{args['name']}' not found.")
            return _ok_json(mod)

        if name == "get_module_debug_data":
            return _ok_json(
                {
                    "timestampMs": 1700000000000,
                    "active": True,
                    "moduleCount": 1,
                    "modules": {"Elytra Mace": {"stage": "DIVE", "fallDistance": 9.5}},
                    "recentEvents": [{"epochMs": 1700000000000, "module": "Elytra Mace", "event": "stage_change", "data": {"from": "CLIMB", "to": "DIVE"}}],
                }
            )

        if name == "set_module_state":
            mod = self._find_mod(str(args["name"]))
            if mod is None:
                return _err(f"Module '{args['name']}' not found.")
            prev = mod["enabled"]
            if args.get("toggle") or "enabled" not in args:
                mod["enabled"] = not prev
            else:
                mod["enabled"] = bool(args["enabled"])
            return _ok_json({"ok": True, "name": mod["name"], "previousEnabled": prev, "enabled": mod["enabled"]})

        if name == "set_module_setting":
            mod = self._find_mod(str(args["module"]))
            if mod is None:
                return _err(f"Module '{args['module']}' not found.")
            setting = next((s for s in mod["settings"] if s["name"].lower() == str(args["setting"]).lower()), None)
            if setting is None:
                return _err(f"Setting '{args['setting']}' not found.")
            if setting["type"] == "color" and isinstance(args.get("value"), dict):
                setting.update(args["value"])
            elif setting["type"] != "button":
                setting["value"] = args.get("value")
            return _ok_json({"ok": True, "module": mod["name"], "setting": setting})

        if name == "manage_config":
            return _ok_json({"ok": True, "action": args["action"], "activeConfig": args.get("name") or "default", "configs": ["default"]})

        if name == "recorder_start":
            self.session_counter += 1
            sid = f"rec_test_{self.session_counter}_{args.get('sessionName', 'session')}"
            out_root = Path(args["outputDir"]) if args.get("outputDir") else self.recordings_root
            sdir = out_root / sid
            sdir.mkdir(parents=True, exist_ok=True)
            compress = bool(args.get("compress", False))
            ext = "jsonl.gz" if compress else "jsonl"
            self.active_recording = {
                "sessionId": sid,
                "sessionDir": str(sdir),
                "compress": compress,
                "ext": ext,
                "options": args,
            }
            return _ok_json({"recording": True, "sessionId": sid, "sessionDir": str(sdir), "options": args})

        if name == "recorder_stop":
            if self.active_recording is None:
                return _ok_json({"ok": False, "recording": False, "message": "No active recording session."})
            rec = self.active_recording
            self.active_recording = None
            sdir = Path(rec["sessionDir"])
            ext = rec["ext"]
            compress = rec["compress"]
            opener = gzip.open if compress else open

            tick_line = {
                "seq": 1,
                "epochMs": 1700000000000,
                "relMs": 50,
                "relNano": 50_000_000,
                "gameTime": self.game_time,
                "self": {"name": "TestAgent", "x": 1.0, "y": 64.0, "z": 2.0, "dx": 0.2, "dy": 0.0, "dz": 0.0, "yaw": 0.0, "pitch": 0.0, "onGround": True, "sprinting": True, "crouching": False, "health": 20.0, "swinging": False, "isUsingItem": False},
                "players": [{"name": "Rival", "x": 4.0, "y": 64.0, "z": 2.0, "dx": 0.0, "dy": 0.0, "dz": 0.1, "yaw": 90.0, "pitch": 0.0, "onGround": True, "sprinting": False, "crouching": False, "health": 18.0, "swinging": True, "isUsingItem": False}],
            }
            event_line = {
                "seq": 1,
                "epochMs": 1700000000050,
                "relMs": 100,
                "relNano": 100_000_000,
                "gameTime": self.game_time,
                "type": "self_attack",
                "actor": "self",
                "targetEntityId": 42,
            }
            with opener(sdir / f"ticks.{ext}", "wt", encoding="utf-8") as f:
                f.write(json.dumps(tick_line) + "\n")
            with opener(sdir / f"events.{ext}", "wt", encoding="utf-8") as f:
                f.write(json.dumps(event_line) + "\n")

            manifest = {
                "schemaVersion": 1,
                "sessionId": rec["sessionId"],
                "completed": True,
                "stopReason": "mcp_stop",
                "sessionDir": str(sdir),
                "durationMs": 250,
                "options": rec["options"],
                "stats": {"tickCount": 1, "eventCount": 1, "chunkSnapshotCount": 0},
                "files": {"manifest": "manifest.json", "ticks": f"ticks.{ext}", "events": f"events.{ext}"},
            }
            (sdir / "manifest.json").write_text(json.dumps(manifest), encoding="utf-8")
            return _ok_json({**manifest, "ok": True, "recording": False})

        if name == "recorder_status":
            if self.active_recording:
                return _ok_json({"recording": True, "sessionId": self.active_recording["sessionId"]})
            return _ok_json({"recording": False, "defaultRecordingsDir": str(self.recordings_root)})

        if name == "recorder_snapshot_chunks":
            return _ok_json({"ok": True, "chunksCaptured": 9})

        if name == "recorder_list_sessions":
            return _ok_json({"recordingsDir": str(self.recordings_root), "count": 0, "sessions": []})

        if name == "recorder_inspect_session":
            return _ok_json({"sessionId": args["sessionId"], "manifest": {"sessionId": args["sessionId"]}})

        if name == "packet_recorder_start":
            self.session_counter += 1
            sid = f"pkt_test_{self.session_counter}_{args.get('sessionName', 'packets')}"
            out_root = Path(args["outputDir"]) if args.get("outputDir") else (self.recordings_root.parent / "packet_recordings")
            sdir = out_root / sid
            sdir.mkdir(parents=True, exist_ok=True)
            compress = bool(args.get("compress", False))
            ext = "jsonl.gz" if compress else "jsonl"
            self.active_packet_recording = {
                "sessionId": sid,
                "sessionDir": str(sdir),
                "compress": compress,
                "ext": ext,
                "options": args,
            }
            return _ok_json({"recording": True, "sessionId": sid, "sessionDir": str(sdir), "options": args})

        if name == "packet_recorder_stop":
            if self.active_packet_recording is None:
                return _ok_json({"ok": False, "recording": False, "message": "No active packet recording session."})
            rec = self.active_packet_recording
            self.active_packet_recording = None
            sdir = Path(rec["sessionDir"])
            ext = rec["ext"]
            opener = gzip.open if rec["compress"] else open
            packets = [
                {
                    "seq": 1, "epochMs": 1700000000000, "relMs": 10, "relNano": 10_000_000, "gameTime": self.game_time,
                    "direction": "send", "cancelled": False,
                    "packetName": "ServerboundMovePlayerPacket.PosRot", "packetType": "minecraft:move_player_pos_rot",
                    "packetFlow": "serverbound", "packetClass": "net.minecraft.network.protocol.game.ServerboundMovePlayerPacket$PosRot",
                    "fields": {"x": 1.0, "y": 64.0, "z": 2.0, "onGround": True},
                },
                {
                    "seq": 2, "epochMs": 1700000000020, "relMs": 30, "relNano": 30_000_000, "gameTime": self.game_time,
                    "direction": "send", "cancelled": True,
                    "packetName": "ServerboundAttackPacket", "packetType": "minecraft:attack",
                    "packetFlow": "serverbound", "packetClass": "net.minecraft.network.protocol.game.ServerboundAttackPacket",
                    "fields": {"entityId": 42},
                },
            ]
            with opener(sdir / f"packets.{ext}", "wt", encoding="utf-8") as f:
                for p in packets:
                    f.write(json.dumps(p) + "\n")
            manifest = {
                "schemaVersion": 1, "recorder": "packet_recorder", "sessionId": rec["sessionId"],
                "completed": True, "stopReason": "mcp_stop", "sessionDir": str(sdir), "durationMs": 50,
                "options": rec["options"],
                "stats": {"recordedCount": 2, "sendCount": 2, "receiveCount": 0, "cancelledCount": 1, "filteredOutCount": 5},
                "countsByPacket": {"send:ServerboundMovePlayerPacket.PosRot": 1, "send:ServerboundAttackPacket": 1},
                "files": {"manifest": "manifest.json", "packets": f"packets.{ext}"},
            }
            (sdir / "manifest.json").write_text(json.dumps(manifest), encoding="utf-8")
            return _ok_json({**manifest, "ok": True, "recording": False})

        if name == "packet_recorder_status":
            if self.active_packet_recording:
                return _ok_json({"recording": True, "sessionId": self.active_packet_recording["sessionId"]})
            return _ok_json({"recording": False, "seenPacketTypeCount": 2})

        if name == "packet_recorder_list_sessions":
            return _ok_json({"packetRecordingsDir": str(self.recordings_root.parent / "packet_recordings"), "count": 0, "sessions": []})

        if name == "packet_recorder_inspect_session":
            return _ok_json({"sessionId": args["sessionId"], "samplePackets": []})

        if name == "packet_recorder_list_seen_types":
            return _ok_json(
                {
                    "totalMatched": 2,
                    "returned": 2,
                    "resetApplied": bool(args.get("reset", False)),
                    "packetTypes": [
                        {"direction": "send", "packetName": "ServerboundMovePlayerPacket.PosRot", "packetType": "minecraft:move_player_pos_rot", "count": 20},
                        {"direction": "send", "packetName": "ServerboundAttackPacket", "packetType": "minecraft:attack", "count": 3},
                    ],
                }
            )

        return _err(f"Unknown tool: {name}")

    def _find_mod(self, name: str) -> dict[str, Any] | None:
        for mod in self.modules.values():
            if mod["name"].lower() == name.lower():
                return mod
        return None


def _ok_json(obj: dict[str, Any]) -> dict[str, Any]:
    return {"content": [{"type": "text", "text": json.dumps(obj)}], "structuredContent": obj}


def _err(msg: str) -> dict[str, Any]:
    return {"content": [{"type": "text", "text": msg}], "isError": True}


def _start_mock_server(state: _FakeBridgeState) -> tuple[http.server.ThreadingHTTPServer, int]:
    class Handler(http.server.BaseHTTPRequestHandler):
        def log_message(self, format: str, *args: Any) -> None:  # noqa: A002
            return

        def do_GET(self) -> None:
            if self.path == "/health":
                payload = {
                    "name": "epsilon-debug-bridge",
                    "epsilonVersion": "2027.1.1",
                    "toolCount": 29,
                    "recording": state.active_recording is not None,
                    "running": True,
                    "host": "127.0.0.1",
                    "port": self.server.server_port,
                    "mcpEndpoint": f"http://127.0.0.1:{self.server.server_port}/mcp",
                    "sseEndpoint": f"http://127.0.0.1:{self.server.server_port}/sse",
                    "protocolVersions": ["2025-06-18", "2025-03-26", "2024-11-05"],
                }
                self._send_json(200, payload)
            else:
                self._send_json(404, {"error": "Not Found"})

        def do_DELETE(self) -> None:
            sid = self.headers.get("Mcp-Session-Id")
            if sid:
                state.deleted_sessions.append(sid)
            self.send_response(204)
            self.end_headers()

        def do_POST(self) -> None:
            length = int(self.headers.get("Content-Length", "0"))
            raw = self.rfile.read(length).decode("utf-8")
            req = json.loads(raw)
            method = req.get("method")
            sid = self.headers.get("Mcp-Session-Id") or "mock-session-1"

            if "id" not in req:
                self.send_response(202)
                self.send_header("Mcp-Session-Id", sid)
                self.end_headers()
                return

            req_id = req["id"]
            params = req.get("params") or {}
            if method == "initialize":
                result = {"protocolVersion": "2025-06-18", "serverInfo": {"name": "epsilon-debug-bridge", "version": "2027.1.1"}}
            elif method == "ping":
                result = {}
            elif method == "tools/list":
                result = {"tools": [{"name": "get_game_state"}]}
            elif method == "resources/list":
                result = {"resources": [{"uri": "epsilon://status"}]}
            elif method == "resources/read":
                result = {"contents": [{"uri": params["uri"], "mimeType": "application/json", "text": json.dumps({"ok": True})}]}
            elif method == "tools/call":
                result = state.handle_tool(params["name"], params.get("arguments") or {})
            else:
                self._send_json(200, {"jsonrpc": "2.0", "id": req_id, "error": {"code": -32601, "message": f"Method not found: {method}"}}, sid=sid)
                return

            self._send_json(200, {"jsonrpc": "2.0", "id": req_id, "result": result}, sid=sid)

        def _send_json(self, status: int, obj: dict[str, Any], *, sid: str | None = None) -> None:
            body = json.dumps(obj).encode("utf-8")
            self.send_response(status)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            if sid:
                self.send_header("Mcp-Session-Id", sid)
            self.end_headers()
            self.wfile.write(body)

    server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    return server, server.server_port


class DebugBridgeSdkTests(unittest.TestCase):
    def setUp(self) -> None:
        self._tmpdir = tempfile.TemporaryDirectory()
        self.tmp = Path(self._tmpdir.name)
        self.state = _FakeBridgeState(self.tmp / "recordings")
        self.server, self.port = _start_mock_server(self.state)

    def tearDown(self) -> None:
        self.server.shutdown()
        self.server.server_close()
        self._tmpdir.cleanup()

    def test_transport_handshake_health_and_errors(self) -> None:
        with connect("127.0.0.1", self.port, wait_ready=True) as bridge:
            health = bridge.health()
            self.assertTrue(health.running)
            self.assertEqual(health.port, self.port)
            self.assertEqual(health.tool_count, 29)
            self.assertTrue(bridge.is_alive())
            self.assertEqual(bridge.transport.session_id, "mock-session-1")
            self.assertEqual(bridge.read_resource_json("epsilon://status"), {"ok": True})

            with self.assertRaises(ToolExecutionError):
                bridge.get_module("NoSuchModule")

            with self.assertRaises(McpProtocolError):
                bridge.transport.request("nonexistent/method")

        self.assertIn("mock-session-1", self.state.deleted_sessions)

        # Connection failure raises BridgeConnectionError
        dead = DebugBridge("127.0.0.1", 1, timeout=0.3, auto_init=False)
        self.assertFalse(dead.is_alive(timeout=0.3))
        with self.assertRaises(BridgeConnectionError):
            dead.health(timeout=0.3)

    def test_inspection_screenshot_inventory_and_input_helpers(self) -> None:
        with connect("127.0.0.1", self.port) as bridge:
            st = bridge.get_game_state()
            self.assertTrue(st.in_world)
            self.assertIsNotNone(st.player)
            assert st.player is not None
            self.assertEqual(st.player.pos, (0.0, 64.0, 0.0))

            # Screenshot decoding and saving
            shot = bridge.take_screenshot(max_width=640)
            self.assertEqual(shot.png_bytes, FAKE_PNG)
            saved_png = shot.save(self.tmp / "shots" / "test.png")
            self.assertEqual(saved_png.read_bytes(), FAKE_PNG)

            # Inventory helpers
            sword = bridge.find_item("netherite_sword")
            self.assertIsNotNone(sword)
            assert sword is not None
            self.assertEqual(sword.enchantment_level("sharpness"), 5)
            self.assertTrue(sword.has_enchantment("minecraft:sharpness", min_level=5))
            self.assertEqual(bridge.count_item("golden_apple"), 16)

            # Screen widget clicking
            bridge.open_screen("pause")
            bridge.click_widget("confirm")
            click_call = next(args for name, args in self.state.calls if name == "mouse_click")
            self.assertEqual(click_call["x"], 140.0)
            self.assertEqual(click_call["y"], 60.0)
            self.assertEqual(click_call["coordSpace"], "gui")
            bridge.close_screen()

            # look_at math: target directly at +X (10, 65.62, 0) -> yaw = -90, pitch = 0
            look_res = bridge.look_at(10.0, 64.0 + 1.62, 0.0)
            self.assertAlmostEqual(look_res["yaw"], -90.0, places=3)
            self.assertAlmostEqual(look_res["pitch"], 0.0, places=3)

            # holding_keys releases keys even if body raises
            with self.assertRaises(RuntimeError):
                with bridge.holding_keys("w", "space"):
                    self.assertIn("w", self.state.held_keys)
                    raise RuntimeError("boom")
            self.assertEqual(self.state.held_keys, [])

            # wait_ticks advances gameTime
            before_tick = bridge.get_game_state().game_time
            after_state = bridge.wait_ticks(4, poll_interval=0.005)
            assert before_tick is not None and after_state.game_time is not None
            self.assertGreaterEqual(after_state.game_time, before_tick + 4)

    def test_temporary_module_restores_state_and_color_setting(self) -> None:
        with connect("127.0.0.1", self.port) as bridge:
            self.assertFalse(bridge.is_module_enabled("Sprint"))
            self.assertEqual(bridge.get_setting("Sprint", "Mode").value, "Legit")

            with self.assertRaises(ValueError):
                with bridge.temporary_module(
                    "Sprint",
                    enabled=True,
                    settings={"Mode": "Omni", "Accent": {"hex": "#FFFF0000", "rainbow": True}, "Reset": None},
                ):
                    self.assertTrue(bridge.is_module_enabled("Sprint"))
                    self.assertEqual(bridge.get_setting("Sprint", "Mode").value, "Omni")
                    self.assertEqual(bridge.get_setting("Sprint", "Accent").raw["hex"], "#FFFF0000")
                    raise ValueError("abort inside temporary_module")

            # Must be restored back to original state and color!
            self.assertFalse(bridge.is_module_enabled("Sprint"))
            self.assertEqual(bridge.get_setting("Sprint", "Mode").value, "Legit")
            accent = bridge.get_setting("Sprint", "Accent")
            self.assertEqual(accent.raw["hex"], "#FF112233")
            self.assertFalse(accent.raw["rainbow"])

    def test_recorder_context_manager_and_dataset_reading(self) -> None:
        with connect("127.0.0.1", self.port) as bridge:
            with bridge.recorder.record(session_name="smoke", compress=True) as rec:
                self.assertTrue(bridge.recorder.is_recording())
                bridge.hold_key("w", ticks=5)

            self.assertFalse(bridge.recorder.is_recording())
            self.assertIsNotNone(rec.session)
            assert rec.session is not None
            self.assertTrue(rec.session.completed)
            self.assertEqual(len(rec.session.load_ticks()), 1)
            self.assertEqual(rec.session.count_events("self_attack"), 1)
            self.assertEqual(len(rec.session.extract_player_trajectory()), 1)
            self.assertEqual(len(rec.session.extract_player_trajectory("rival")), 1)

    def test_chunk_palette_rle_decoding_and_block_reconstruction(self) -> None:
        # Build a 4096-block section: y=0 all bedrock (256), rest air except (x=3, y=1, z=2) -> obsidian
        idx_obsidian = (1 << 8) | (2 << 4) | 3
        section = {
            "sectionY": 4,
            "palette": ["minecraft:bedrock", "minecraft:air", "minecraft:obsidian"],
            "rle": [
                [0, 256],
                [1, idx_obsidian - 256],
                [2, 1],
                [1, 4096 - idx_obsidian - 1],
            ],
        }
        palette, flat = decode_section(section)
        self.assertEqual(len(flat), 4096)
        self.assertEqual(palette[flat[0]], "minecraft:bedrock")
        self.assertEqual(palette[flat[idx_obsidian]], "minecraft:obsidian")

        _, grid = decode_section_3d(section)
        self.assertEqual(palette[grid[1][2][3]], "minecraft:obsidian")

        # Write a synthetic recording session with chunks + block_update + section_blocks_update
        sdir = self.tmp / "chunk_session"
        sdir.mkdir()
        chunk_obj = {
            "epochMs": 1000,
            "relMs": 10,
            "gameTime": 100,
            "reason": "initial",
            "chunkX": 0,
            "chunkZ": 0,
            "minY": -64,
            "height": 384,
            "minSectionY": -4,
            "sectionsCount": 24,
            "nonEmptySections": 1,
            "order": "yzx",
            "sections": [section],
        }
        events = [
            {"seq": 1, "relMs": 50, "type": "block_update", "actor": "world", "x": 3, "y": 65, "z": 2, "state": "minecraft:air"},
            {"seq": 2, "relMs": 80, "type": "section_blocks_update", "actor": "world", "changes": [{"x": 3, "y": 65, "z": 2, "state": "minecraft:diamond_block"}]},
        ]
        (sdir / "chunks.jsonl").write_text(json.dumps(chunk_obj) + "\n", encoding="utf-8")
        (sdir / "events.jsonl").write_text("\n".join(json.dumps(e) for e in events) + "\n", encoding="utf-8")
        (sdir / "ticks.jsonl").write_text("", encoding="utf-8")
        (sdir / "manifest.json").write_text(
            json.dumps({"sessionId": "chunk_session", "completed": True, "files": {"ticks": "ticks.jsonl", "events": "events.jsonl", "chunks": "chunks.jsonl"}}),
            encoding="utf-8",
        )

        session = RecordingSession(sdir)
        # Before block updates: y = 4*16 + 1 = 65 -> obsidian
        self.assertEqual(session.get_block_at(3, 65, 2, up_to_rel_ms=20), "minecraft:obsidian")
        # After block_update at relMs=50 -> air
        self.assertEqual(session.get_block_at(3, 65, 2, up_to_rel_ms=60), "minecraft:air")
        # Latest (after section_blocks_update at relMs=80) -> diamond_block
        self.assertEqual(session.get_block_at(3, 65, 2), "minecraft:diamond_block")
        # Unmodified bedrock at (0, 64, 0)
        self.assertEqual(session.get_block_at(0, 64, 0), "minecraft:bedrock")

    def test_gametest_suite_isolation_assertions_failure_artifacts_and_cli(self) -> None:
        suite = GameTestSuite("unit_suite")
        cleanup_ran: list[str] = []

        @suite.test("passes_and_restores_mutations", tags=["smoke"], require_world=True, record=True)
        def test_pass(ctx: GameTestContext) -> None:
            ctx.add_cleanup(lambda: cleanup_ran.append("done"))
            origin = ctx.assert_in_world().player.pos  # type: ignore[union-attr]
            ctx.enable_module("Sprint")
            ctx.set_setting("Sprint", "Mode", "Omni")
            ctx.assert_module_enabled("Sprint", True)
            ctx.assert_has_item("netherite_sword", min_count=1)
            ctx.assert_block(0, 63, 0, "grass_block")
            ctx.bridge.hold_key("w", ticks=10)
            dist = ctx.assert_player_moved(origin, min_distance=2.0, horizontal_only=True)
            ctx.assert_true(dist >= 2.0)
            ctx.assert_true(ctx.current_recording is not None, "current_recording should be active")
            ctx.screenshot("moved")

        @suite.test("captures_failure_diagnostics", tags=["negative"])
        def test_fail(ctx: GameTestContext) -> None:
            ctx.enable_module("Sprint")
            ctx.assert_equal(1, 2, "intentional mismatch")

        artifacts_dir = self.tmp / "artifacts"
        report = suite.run(
            host="127.0.0.1",
            port=self.port,
            artifacts_dir=artifacts_dir,
            wait_ready=False,
        )

        self.assertEqual(report.total, 2)
        self.assertEqual(report.passed_count, 1)
        self.assertEqual(report.failed_count, 1)
        self.assertFalse(report.ok)
        self.assertEqual(cleanup_ran, ["done"])

        # Report JSON saved on disk
        self.assertTrue((artifacts_dir / "report.json").is_file())

        # Passed test produced screenshot and recording
        pass_res = report.results[0]
        self.assertTrue(pass_res.passed)
        self.assertEqual(len(pass_res.screenshots), 1)
        self.assertEqual(len(pass_res.recordings), 1)
        rec_session = RecordingSession(pass_res.recordings[0])
        self.assertEqual(rec_session.count_events("self_attack"), 1)

        # Failed test auto-captured failure.png and failure_state.json
        fail_res = report.results[1]
        self.assertFalse(fail_res.passed)
        self.assertEqual(fail_res.error_type, "GameTestAssertionError")
        fail_dir = artifacts_dir / "captures_failure_diagnostics"
        self.assertTrue((fail_dir / "failure.png").is_file())
        self.assertTrue((fail_dir / "failure_state.json").is_file())

        # Mutations from BOTH tests were cleanly reverted and keys released
        self.assertFalse(self.state.modules["Sprint"]["enabled"])
        self.assertEqual(self.state.modules["Sprint"]["settings"][0]["value"], "Legit")
        self.assertEqual(self.state.held_keys, [])

        # CLI runner filter only smoke tag -> exit code 0
        buf = io.StringIO()
        with contextlib.redirect_stdout(buf):
            exit_code = suite.run_cli(
                ["--host", "127.0.0.1", "--port", str(self.port), "--tag", "smoke", "--artifacts-dir", str(self.tmp / "cli_out"), "--json"]
            )
        self.assertEqual(exit_code, 0)
        parsed_cli = json.loads(buf.getvalue())
        self.assertTrue(parsed_cli["ok"])
        self.assertEqual(parsed_cli["total"], 1)

    def test_standalone_gametest_decorator_and_timeout(self) -> None:
        @gametest("quick_check", host="127.0.0.1", port=self.port, artifacts_dir=self.tmp / "quick")
        def quick(ctx: GameTestContext) -> None:
            with self.assertRaises(GameTestTimeoutError):
                ctx.bridge.wait_until(lambda: False, timeout=0.05, interval=0.01, description="never")
            ctx.assert_in_world()

        res = quick()
        self.assertTrue(res.passed)

    def test_cli_probe_module_main(self) -> None:
        from scripts.debugbridge.__main__ import main as probe_main

        buf = io.StringIO()
        with contextlib.redirect_stdout(buf):
            code = probe_main(["--host", "127.0.0.1", "--port", str(self.port), "--json"])
        self.assertEqual(code, 0)
        payload = json.loads(buf.getvalue())
        self.assertTrue(payload["health"]["running"])
        self.assertTrue(payload["gameState"]["inWorld"])
        self.assertFalse(payload["recorder"]["recording"])

    def test_module_debug_data_and_elytra_mace_motion_analysis(self) -> None:
        from scripts.examples.analyze_elytra_mace import analyze_elytra_mace_session

        # 1. Verify live MCP tool wrapper get_module_debug_data
        with connect("127.0.0.1", self.port) as bridge:
            live_dbg = bridge.get_module_debug_data("Elytra Mace")
            self.assertTrue(live_dbg["active"])
            self.assertEqual(live_dbg["modules"]["Elytra Mace"]["stage"], "DIVE")
            self.assertEqual(live_dbg["recentEvents"][0]["event"], "stage_change")

        # 2. Create synthetic multi-cycle Elytra Mace recording on disk and verify analysis
        sdir = self.tmp / "elytra_mace_session"
        sdir.mkdir()
        ticks = [
            # Cycle 1: CLIMB -> DIVE -> fast descent -> mace_hit
            {
                "seq": 1, "relMs": 0, "gameTime": 100,
                "self": {"x": 0.0, "y": 80.0, "z": 0.0, "yaw": 0.0, "pitch": -75.0, "vy": 0.9, "fallDistance": 0.0, "fallFlying": True},
                "moduleDebug": {
                    "Elytra Mace": {
                        "stage": "CLIMB", "fallDistance": 0.0, "vy": 0.9, "horizontalSpeed": 1.1, "fallFlying": True,
                        "lastRotation": {"yaw": 0.0, "pitch": -75.0}, "steerAngularError": 5.0,
                        "target": {"entityId": 2, "name": "Rival", "above": 16.0},
                    }
                },
            },
            {
                "seq": 2, "relMs": 50, "gameTime": 101,
                "self": {"x": 1.0, "y": 78.5, "z": 0.0, "yaw": 30.0, "pitch": 60.0, "vy": -1.5, "fallDistance": 4.5, "fallFlying": True},
                "moduleDebug": {
                    "Elytra Mace": {
                        "stage": "DIVE", "fallDistance": 4.5, "vy": -1.5, "horizontalSpeed": 1.2, "fallFlying": True,
                        "lastRotation": {"yaw": 30.0, "pitch": 60.0}, "steerAngularError": 12.0,
                        "target": {"entityId": 2, "name": "Rival", "above": 12.5},
                    }
                },
            },
            {
                "seq": 3, "relMs": 100, "gameTime": 102,
                "self": {"x": 2.0, "y": 74.0, "z": 0.0, "yaw": 35.0, "pitch": 72.0, "vy": -2.1, "fallDistance": 11.2, "fallFlying": False},
                "moduleDebug": {
                    "Elytra Mace": {
                        "stage": "DIVE", "fallDistance": 11.2, "vy": -2.1, "horizontalSpeed": 1.0, "fallFlying": False,
                        "lastRotation": {"yaw": 35.0, "pitch": 72.0}, "steerAngularError": 4.0,
                        "target": {"entityId": 2, "name": "Rival", "above": 4.0},
                    }
                },
            },
            # Cycle 2: DIVE with slow descent (vy > -0.5) & high steer lag -> syncing abort
            {
                "seq": 4, "relMs": 200, "gameTime": 104,
                "self": {"x": 3.0, "y": 75.0, "z": 0.0, "yaw": 40.0, "pitch": 15.0, "vy": -0.25, "fallDistance": 5.0, "fallFlying": True},
                "moduleDebug": {
                    "Elytra Mace": {
                        "stage": "DIVE", "fallDistance": 5.0, "vy": -0.25, "horizontalSpeed": 1.5, "fallFlying": True,
                        "lastRotation": {"yaw": 40.0, "pitch": 15.0}, "steerAngularError": 42.0,
                        "target": {"entityId": 2, "name": "Rival", "above": 11.0},
                    }
                },
            },
        ]
        events = [
            {"seq": 1, "relMs": 40, "gameTime": 101, "type": "module_debug", "actor": "module", "module": "Elytra Mace", "event": "stage_change", "data": {"from": "CLIMB", "to": "DIVE", "above": 16.0}},
            {"seq": 2, "relMs": 45, "gameTime": 101, "type": "module_debug", "actor": "module", "module": "Elytra Mace", "event": "rocket_boost", "data": {"slot": 8, "stage": "DIVE"}},
            {"seq": 3, "relMs": 80, "gameTime": 101, "type": "module_debug", "actor": "module", "module": "Elytra Mace", "event": "prepare_strike", "data": {"targetId": 2, "swapLeadTicks": 3, "planHitTicks": 2, "latencyTicks": 1, "needsAxe": False}},
            {"seq": 4, "relMs": 120, "gameTime": 102, "type": "module_debug", "actor": "module", "module": "Elytra Mace", "event": "strike_attack", "data": {"targetId": 2, "weapon": "mace", "elapsedTicks": 2, "fallDistance": 11.2, "vy": -2.1}},
            {"seq": 5, "relMs": 180, "gameTime": 104, "type": "module_debug", "actor": "module", "module": "Elytra Mace", "event": "stage_change", "data": {"from": "CLIMB", "to": "DIVE", "above": 11.0}},
            {"seq": 6, "relMs": 210, "gameTime": 104, "type": "module_debug", "actor": "module", "module": "Elytra Mace", "event": "prepare_strike", "data": {"targetId": 2, "swapLeadTicks": 3, "planHitTicks": 3, "latencyTicks": 1, "needsAxe": False}},
            {"seq": 7, "relMs": 240, "gameTime": 105, "type": "module_debug", "actor": "module", "module": "Elytra Mace", "event": "strike_abort", "data": {"targetId": 2, "elapsedTicks": 3, "syncing": True, "fallDistance": 5.0}},
        ]
        (sdir / "ticks.jsonl").write_text("\n".join(json.dumps(t) for t in ticks) + "\n", encoding="utf-8")
        (sdir / "events.jsonl").write_text("\n".join(json.dumps(e) for e in events) + "\n", encoding="utf-8")
        (sdir / "manifest.json").write_text(
            json.dumps({"sessionId": "elytra_mace_session", "completed": True, "files": {"ticks": "ticks.jsonl", "events": "events.jsonl"}}),
            encoding="utf-8",
        )

        session = RecordingSession(sdir)
        self.assertEqual(len(session.load_module_debug("elytramace")), 4)
        self.assertEqual(len(session.load_module_debug_events("Elytra Mace", event_name="prepare_strike")), 2)

        with connect("127.0.0.1", self.port) as bridge:
            with GameTestContext(bridge, "verify_module_debug") as ctx:
                matched = ctx.assert_module_debug_event(session, "Elytra Mace", "strike_attack", min_count=1)
                self.assertEqual(len(matched), 1)

        report = analyze_elytra_mace_session(session)
        self.assertEqual(report.debug_ticks, 4)
        self.assertEqual(report.mace_hit_count, 1)
        self.assertEqual(report.syncing_abort_count, 1)
        self.assertEqual(report.slow_descent_risk_ticks, 1)
        self.assertEqual(report.high_lag_ticks, 1)
        self.assertAlmostEqual(report.max_fall_distance, 11.2, places=2)
        self.assertEqual(len(report.cycles), 2)
        self.assertEqual(report.cycles[0].outcome, "mace_hit")
        self.assertEqual(report.cycles[0].swap_to_outcome_ticks, 2)
        self.assertEqual(report.cycles[1].outcome, "abort_syncing_near_ground")
        self.assertTrue(report.cycles[1].syncing_abort)
        # Expect actionable findings for syncing abort, slow descent, and high steer lag
        self.assertGreaterEqual(len(report.findings), 3)
        self.assertIn("Elytra Mace Motion Analysis", report.format_text())

    def test_packet_recorder_sdk_context_manager_and_gametest_assertion(self) -> None:
        with connect("127.0.0.1", self.port) as bridge:
            seen = bridge.packet_recorder.list_seen_types(direction="send")
            self.assertEqual(len(seen), 2)
            self.assertEqual(seen[0]["packetName"], "ServerboundMovePlayerPacket.PosRot")

            opts = PacketRecordingOptions(
                session_name="selective_move",
                include_packets=["ServerboundMovePlayerPacket", "*Attack*"],
                exclude_packets=["*KeepAlive*"],
                compress=True,
            )
            with bridge.packet_recorder.record(opts) as prec:
                self.assertTrue(bridge.packet_recorder.is_recording())
                bridge.hold_key("w", ticks=5)

            self.assertFalse(bridge.packet_recorder.is_recording())
            self.assertIsNotNone(prec.session)
            assert prec.session is not None
            self.assertIsInstance(prec.session, PacketRecordingSession)
            self.assertEqual(len(prec.session.load_packets()), 2)
            self.assertEqual(len(prec.session.load_packets(packet="*MovePlayer*")), 1)
            self.assertEqual(len(prec.session.load_packets(cancelled=True)), 1)
            self.assertEqual(prec.session.count_by_packet()["send:ServerboundAttackPacket"], 1)

            with GameTestContext(bridge, "packet_test", artifacts_dir=self.tmp / "pkt_art") as ctx:
                with ctx.record_packets("combat", include_packets=["*Attack*"]) as ctx_rec:
                    bridge.hold_key("w", ticks=2)
                assert ctx_rec.session is not None
                matched = ctx.assert_packet_recorded(
                    ctx_rec.session,
                    "ServerboundAttackPacket",
                    direction="send",
                    cancelled=True,
                    predicate=lambda p: p["fields"]["entityId"] == 42,
                )
                self.assertEqual(len(matched), 1)
                self.assertEqual(len(ctx.recordings), 1)


if __name__ == "__main__":
    unittest.main()
