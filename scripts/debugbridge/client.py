"""High-level Epsilon DebugBridge Python client for game automation, recording, and GameTests."""

from __future__ import annotations

import base64
import contextlib
import json
import math
import time
from pathlib import Path
from typing import Any, Callable, Iterator, Sequence, TypeVar

from .exceptions import GameTestTimeoutError, ToolExecutionError
from .models import (
    GameState,
    HealthInfo,
    ItemInfo,
    ModuleDetail,
    ModuleSummary,
    PacketRecordingOptions,
    PlayerState,
    RecordingOptions,
    ScreenInfo,
    Screenshot,
    SettingInfo,
)
from .recording import ActivePacketRecording, ActiveRecording, PacketRecordingSession, RecordingSession
from .transport import McpTransport

T = TypeVar("T")


class RecorderNamespace:
    """Namespace ``bridge.recorder`` wrapping all 6 local GameRecorder MCP tools."""

    def __init__(self, transport: McpTransport) -> None:
        self._transport = transport

    def start(
        self,
        options: RecordingOptions | None = None,
        *,
        session_name: str | None = None,
        duration_seconds: float | None = None,
        max_ticks: int | None = None,
        sample_interval_ticks: int | None = None,
        record_local_player: bool | None = None,
        record_inventory: bool | None = None,
        record_remote_players: bool | None = None,
        player_radius: float | None = None,
        target_players: Sequence[str] | None = None,
        record_entities: bool | None = None,
        entity_radius: float | None = None,
        record_operations: bool | None = None,
        record_raw_inputs: bool | None = None,
        record_chunks: bool | None = None,
        chunk_radius: int | None = None,
        chunk_include_block_properties: bool | None = None,
        record_block_changes: bool | None = None,
        record_active_modules: bool | None = None,
        record_module_debug_data: bool | None = None,
        compress: bool | None = None,
        output_dir: str | Path | None = None,
    ) -> dict[str, Any]:
        """Start a local GameRecorder session."""
        opts = self._build_options(
            options,
            session_name=session_name,
            duration_seconds=duration_seconds,
            max_ticks=max_ticks,
            sample_interval_ticks=sample_interval_ticks,
            record_local_player=record_local_player,
            record_inventory=record_inventory,
            record_remote_players=record_remote_players,
            player_radius=player_radius,
            target_players=target_players,
            record_entities=record_entities,
            entity_radius=entity_radius,
            record_operations=record_operations,
            record_raw_inputs=record_raw_inputs,
            record_chunks=record_chunks,
            chunk_radius=chunk_radius,
            chunk_include_block_properties=chunk_include_block_properties,
            record_block_changes=record_block_changes,
            record_active_modules=record_active_modules,
            record_module_debug_data=record_module_debug_data,
            compress=compress,
            output_dir=output_dir,
        )
        return self._transport.call_tool_json("recorder_start", opts.to_mcp_args())

    def stop(self) -> dict[str, Any]:
        """Stop the active GameRecorder session and finalize ``manifest.json``."""
        return self._transport.call_tool_json("recorder_stop")

    def status(self) -> dict[str, Any]:
        """Return live GameRecorder status."""
        return self._transport.call_tool_json("recorder_status")

    def is_recording(self) -> bool:
        """Return True if a recording session is currently active."""
        return bool(self.status().get("recording", False))

    def snapshot_chunks(
        self,
        *,
        radius: int | None = None,
        include_block_properties: bool | None = None,
    ) -> dict[str, Any]:
        """Capture an immediate Palette+RLE chunk snapshot around the local player."""
        args: dict[str, Any] = {}
        if radius is not None:
            args["radius"] = int(radius)
        if include_block_properties is not None:
            args["includeBlockProperties"] = bool(include_block_properties)
        return self._transport.call_tool_json("recorder_snapshot_chunks", args)

    def list_sessions(
        self,
        *,
        output_dir: str | Path | None = None,
        limit: int = 50,
    ) -> list[dict[str, Any]]:
        """List saved recording session manifests."""
        args: dict[str, Any] = {"limit": int(limit)}
        if output_dir is not None:
            args["outputDir"] = str(output_dir)
        data = self._transport.call_tool_json("recorder_list_sessions", args)
        sessions = data.get("sessions", [])
        return list(sessions) if isinstance(sessions, list) else []

    def inspect_session(
        self,
        session_id: str,
        *,
        sample_ticks: int = 3,
        sample_events: int = 10,
        output_dir: str | Path | None = None,
    ) -> dict[str, Any]:
        """Inspect a saved recording session's manifest and sample ticks/events via MCP."""
        args: dict[str, Any] = {
            "sessionId": session_id,
            "sampleTicks": int(sample_ticks),
            "sampleEvents": int(sample_events),
        }
        if output_dir is not None:
            args["outputDir"] = str(output_dir)
        return self._transport.call_tool_json("recorder_inspect_session", args)

    def open_session(
        self,
        session_id: str,
        *,
        output_dir: str | Path | None = None,
    ) -> RecordingSession:
        """Open a saved recording session directly from disk for local analysis."""
        return RecordingSession.from_id(session_id, output_dir=output_dir)

    def record(
        self,
        options: RecordingOptions | None = None,
        **kwargs: Any,
    ) -> ActiveRecording:
        """Context manager that starts a recording and guarantees stopping & opening it on exit."""
        opts = self._build_options(options, **kwargs)
        return ActiveRecording(self, opts)

    @staticmethod
    def _build_options(options: RecordingOptions | None, **overrides: Any) -> RecordingOptions:
        base = RecordingOptions(**vars(options)) if options is not None else RecordingOptions()
        for key, value in overrides.items():
            if value is None:
                continue
            if not hasattr(base, key):
                raise TypeError(f"Unknown RecordingOptions parameter: '{key}'")
            setattr(base, key, value)
        return base


class PacketRecorderNamespace:
    """Namespace ``bridge.packet_recorder`` wrapping all 6 selective PacketRecorder MCP tools."""

    def __init__(self, transport: McpTransport) -> None:
        self._transport = transport

    def start(
        self,
        options: PacketRecordingOptions | None = None,
        *,
        session_name: str | None = None,
        duration_seconds: float | None = None,
        max_packets: int | None = None,
        record_send: bool | None = None,
        record_receive: bool | None = None,
        include_packets: Sequence[str] | None = None,
        exclude_packets: Sequence[str] | None = None,
        include_cancelled: bool | None = None,
        include_fields: bool | None = None,
        max_field_depth: int | None = None,
        max_collection_items: int | None = None,
        compress: bool | None = None,
        output_dir: str | Path | None = None,
    ) -> dict[str, Any]:
        """Start a selective PacketRecorder session."""
        opts = self._build_options(
            options,
            session_name=session_name,
            duration_seconds=duration_seconds,
            max_packets=max_packets,
            record_send=record_send,
            record_receive=record_receive,
            include_packets=include_packets,
            exclude_packets=exclude_packets,
            include_cancelled=include_cancelled,
            include_fields=include_fields,
            max_field_depth=max_field_depth,
            max_collection_items=max_collection_items,
            compress=compress,
            output_dir=output_dir,
        )
        return self._transport.call_tool_json("packet_recorder_start", opts.to_mcp_args())

    def stop(self) -> dict[str, Any]:
        """Stop the active PacketRecorder session and finalize ``manifest.json``."""
        return self._transport.call_tool_json("packet_recorder_stop")

    def status(self) -> dict[str, Any]:
        """Return live PacketRecorder status."""
        return self._transport.call_tool_json("packet_recorder_status")

    def is_recording(self) -> bool:
        """Return True if a packet recording session is currently active."""
        return bool(self.status().get("recording", False))

    def list_sessions(
        self,
        *,
        output_dir: str | Path | None = None,
        limit: int = 50,
    ) -> list[dict[str, Any]]:
        """List saved PacketRecorder session manifests."""
        args: dict[str, Any] = {"limit": int(limit)}
        if output_dir is not None:
            args["outputDir"] = str(output_dir)
        data = self._transport.call_tool_json("packet_recorder_list_sessions", args)
        sessions = data.get("sessions", [])
        return list(sessions) if isinstance(sessions, list) else []

    def inspect_session(
        self,
        session_id: str,
        *,
        limit: int = 20,
        direction: str | None = None,
        packet_filter: str | None = None,
        output_dir: str | Path | None = None,
    ) -> dict[str, Any]:
        """Inspect a saved PacketRecorder session's manifest and sample packets via MCP."""
        args: dict[str, Any] = {"sessionId": session_id, "limit": int(limit)}
        if direction is not None:
            args["direction"] = direction
        if packet_filter is not None:
            args["packetFilter"] = packet_filter
        if output_dir is not None:
            args["outputDir"] = str(output_dir)
        return self._transport.call_tool_json("packet_recorder_inspect_session", args)

    def list_seen_types(
        self,
        *,
        direction: str | None = None,
        search: str | None = None,
        limit: int = 100,
        reset: bool = False,
    ) -> list[dict[str, Any]]:
        """List packet types observed in live client traffic."""
        args: dict[str, Any] = {"limit": int(limit), "reset": bool(reset)}
        if direction is not None:
            args["direction"] = direction
        if search is not None:
            args["search"] = search
        data = self._transport.call_tool_json("packet_recorder_list_seen_types", args)
        items = data.get("packetTypes", [])
        return list(items) if isinstance(items, list) else []

    def open_session(
        self,
        session_id: str,
        *,
        output_dir: str | Path | None = None,
    ) -> PacketRecordingSession:
        """Open a saved PacketRecorder session directly from disk."""
        return PacketRecordingSession.from_id(session_id, output_dir=output_dir)

    def record(
        self,
        options: PacketRecordingOptions | None = None,
        **kwargs: Any,
    ) -> ActivePacketRecording:
        """Context manager that starts selective packet recording and stops/opens it on exit."""
        opts = self._build_options(options, **kwargs)
        return ActivePacketRecording(self, opts)

    @staticmethod
    def _build_options(options: PacketRecordingOptions | None, **overrides: Any) -> PacketRecordingOptions:
        base = PacketRecordingOptions(**vars(options)) if options is not None else PacketRecordingOptions()
        for key, value in overrides.items():
            if value is None:
                continue
            if not hasattr(base, key):
                raise TypeError(f"Unknown PacketRecordingOptions parameter: '{key}'")
            setattr(base, key, value)
        return base


class DebugBridge:
    """High-level client for controlling Minecraft & Epsilon via DebugBridge MCP."""

    def __init__(
        self,
        host: str | None = None,
        port: int | None = None,
        *,
        timeout: float = 30.0,
        auto_init: bool = True,
        release_inputs_on_exit: bool = False,
        transport: McpTransport | None = None,
    ) -> None:
        self.transport = transport or McpTransport(host=host, port=port, timeout=timeout)
        self.recorder = RecorderNamespace(self.transport)
        self.packet_recorder = PacketRecorderNamespace(self.transport)
        self._release_inputs_on_exit = release_inputs_on_exit
        if auto_init:
            self.transport.ensure_initialized()

    @property
    def base_url(self) -> str:
        return self.transport.base_url

    def __enter__(self) -> DebugBridge:
        return self

    def __exit__(self, exc_type: Any, exc_val: Any, exc_tb: Any) -> None:
        self.close()

    def close(self) -> None:
        if self._release_inputs_on_exit:
            try:
                self.release_all_inputs()
            except Exception:  # noqa: BLE001
                pass
        self.transport.close()

    # ------------------------------------------------------------------
    # Connection / MCP primitives
    # ------------------------------------------------------------------

    def health(self, *, timeout: float | None = None) -> HealthInfo:
        return self.transport.health(timeout=timeout)

    def is_alive(self, *, timeout: float = 2.0) -> bool:
        return self.transport.is_alive(timeout=timeout)

    def wait_until_ready(self, *, timeout: float = 30.0, interval: float = 0.25) -> HealthInfo:
        return self.transport.wait_until_ready(timeout=timeout, interval=interval)

    def ping(self) -> dict[str, Any]:
        return self.transport.ping()

    def list_tools(self) -> list[dict[str, Any]]:
        return self.transport.list_tools()

    def list_resources(self) -> list[dict[str, Any]]:
        return self.transport.list_resources()

    def read_resource(self, uri: str) -> str:
        return self.transport.read_resource(uri)

    def read_resource_json(self, uri: str) -> dict[str, Any]:
        raw = self.read_resource(uri)
        return json.loads(raw) if raw else {}

    def call_tool(self, name: str, **arguments: Any) -> dict[str, Any]:
        """Escape hatch to call any DebugBridge MCP tool directly by name."""
        return self.transport.call_tool_json(name, arguments)

    # ------------------------------------------------------------------
    # 1. State inspection & vision (7 tools)
    # ------------------------------------------------------------------

    def get_game_state(self) -> GameState:
        return GameState.from_dict(self.transport.call_tool_json("get_game_state"))

    def get_screen_info(self) -> ScreenInfo:
        return ScreenInfo.from_dict(self.transport.call_tool_json("get_screen_info"))

    def take_screenshot(
        self,
        *,
        scale: float = 1.0,
        max_width: int = 0,
        max_height: int = 0,
        save: bool = False,
        save_path: str | Path | None = None,
    ) -> Screenshot:
        """Capture the live game framebuffer as a PNG :class:`Screenshot`."""
        args: dict[str, Any] = {
            "scale": float(scale),
            "maxWidth": int(max_width),
            "maxHeight": int(max_height),
            "save": bool(save),
        }
        if save_path is not None:
            args["savePath"] = str(save_path)

        raw = self.transport.call_tool_raw("take_screenshot", args)
        png_bytes = b""
        mime_type = "image/png"
        for item in raw.get("content", ()):
            if isinstance(item, dict) and item.get("type") == "image":
                mime_type = str(item.get("mimeType", "image/png"))
                png_bytes = base64.b64decode(str(item.get("data", "")))
                break

        meta = raw.get("structuredContent")
        if not isinstance(meta, dict):
            meta = {}
            for item in raw.get("content", ()):
                if isinstance(item, dict) and item.get("type") == "text":
                    try:
                        parsed = json.loads(str(item.get("text", "")))
                        if isinstance(parsed, dict):
                            meta = parsed
                            break
                    except json.JSONDecodeError:
                        pass

        saved = Path(str(meta["savedPath"])) if meta.get("savedPath") else None
        return Screenshot(
            png_bytes=png_bytes,
            width=int(meta.get("width", 0)),
            height=int(meta.get("height", 0)),
            original_width=int(meta.get("originalWidth", 0)),
            original_height=int(meta.get("originalHeight", 0)),
            timestamp_ms=int(meta.get("timestampMs", 0)),
            saved_path=saved,
            mime_type=mime_type,
            raw=meta,
        )

    def get_inventory(self, *, include_open_container: bool = True) -> dict[str, Any]:
        return self.transport.call_tool_json(
            "get_inventory",
            {"includeOpenContainer": bool(include_open_container)},
        )

    def get_items(self) -> list[ItemInfo]:
        """Return all non-empty items in the local player's 36-slot inventory."""
        inv = self.get_inventory(include_open_container=False)
        return [ItemInfo.from_dict(item) for item in inv.get("items", ()) if isinstance(item, dict)]

    def find_item(self, item_id: str) -> ItemInfo | None:
        """Find the first inventory item whose ID matches *item_id* (exact or suffix like ``diamond_sword``)."""
        target = item_id.strip().lower()
        for item in self.get_items():
            iid = item.id.lower()
            if iid == target or iid.endswith(f":{target}"):
                return item
        return None

    def count_item(self, item_id: str) -> int:
        """Return total count of *item_id* across the local player's inventory."""
        target = item_id.strip().lower()
        total = 0
        for item in self.get_items():
            iid = item.id.lower()
            if iid == target or iid.endswith(f":{target}"):
                total += item.count
        return total

    def get_players(self, *, radius: float = 256.0, include_self: bool = False) -> list[PlayerState]:
        data = self.transport.call_tool_json(
            "get_players",
            {"radius": float(radius), "includeSelf": bool(include_self)},
        )
        return [PlayerState.from_dict(p) for p in data.get("players", ()) if isinstance(p, dict)]

    def get_entities(
        self,
        *,
        radius: float = 64.0,
        limit: int = 100,
        type_filter: str | None = None,
    ) -> list[dict[str, Any]]:
        args: dict[str, Any] = {"radius": float(radius), "limit": int(limit)}
        if type_filter:
            args["typeFilter"] = type_filter
        data = self.transport.call_tool_json("get_entities", args)
        entities = data.get("entities", [])
        return list(entities) if isinstance(entities, list) else []

    def query_blocks(
        self,
        x: int | None = None,
        y: int | None = None,
        z: int | None = None,
        *,
        radius: int = 2,
        include_air: bool = False,
    ) -> dict[str, Any]:
        args: dict[str, Any] = {"radius": int(radius), "includeAir": bool(include_air)}
        if x is not None:
            args["x"] = int(x)
        if y is not None:
            args["y"] = int(y)
        if z is not None:
            args["z"] = int(z)
        return self.transport.call_tool_json("query_blocks", args)

    def get_block(self, x: int, y: int, z: int) -> dict[str, Any] | None:
        """Query the single block at ``(x, y, z)`` (including air)."""
        res = self.query_blocks(x=x, y=y, z=z, radius=0, include_air=True)
        blocks = res.get("blocks", ())
        return blocks[0] if blocks else None

    # ------------------------------------------------------------------
    # 2. Input & control (11 tools + high-level helpers)
    # ------------------------------------------------------------------

    def mouse_click(
        self,
        button: str = "left",
        *,
        action: str = "click",
        x: float | None = None,
        y: float | None = None,
        coord_space: str = "gui",
        modifiers: int = 0,
        hold_ticks: int = 1,
        double_click: bool = False,
    ) -> dict[str, Any]:
        args: dict[str, Any] = {
            "button": button,
            "action": action,
            "coordSpace": coord_space,
            "modifiers": int(modifiers),
            "holdTicks": int(hold_ticks),
            "doubleClick": bool(double_click),
        }
        if x is not None:
            args["x"] = float(x)
        if y is not None:
            args["y"] = float(y)
        return self.transport.call_tool_json("mouse_click", args)

    def mouse_move(self, x: float, y: float, *, coord_space: str = "gui") -> dict[str, Any]:
        return self.transport.call_tool_json(
            "mouse_move",
            {"x": float(x), "y": float(y), "coordSpace": coord_space},
        )

    def mouse_drag(
        self,
        from_x: float,
        from_y: float,
        to_x: float,
        to_y: float,
        *,
        button: str = "left",
        coord_space: str = "gui",
        steps: int = 8,
    ) -> dict[str, Any]:
        return self.transport.call_tool_json(
            "mouse_drag",
            {
                "fromX": float(from_x),
                "fromY": float(from_y),
                "toX": float(to_x),
                "toY": float(to_y),
                "button": button,
                "coordSpace": coord_space,
                "steps": int(steps),
            },
        )

    def mouse_scroll(
        self,
        delta_y: float,
        *,
        delta_x: float = 0.0,
        x: float | None = None,
        y: float | None = None,
        coord_space: str = "gui",
    ) -> dict[str, Any]:
        args: dict[str, Any] = {
            "deltaY": float(delta_y),
            "deltaX": float(delta_x),
            "coordSpace": coord_space,
        }
        if x is not None:
            args["x"] = float(x)
        if y is not None:
            args["y"] = float(y)
        return self.transport.call_tool_json("mouse_scroll", args)

    def click_widget(
        self,
        text: str,
        *,
        exact: bool = False,
        button: str = "left",
        timeout: float = 0.0,
    ) -> dict[str, Any]:
        """Locate a visible active widget on the current GUI screen and click its center."""
        def _find() -> Any:
            return self.get_screen_info().find_widget(text, exact=exact)

        if timeout > 0.0:
            widget = self.wait_until(_find, timeout=timeout, description=f"widget '{text}'")
        else:
            widget = _find()
            if widget is None:
                raise ToolExecutionError("click_widget", f"Widget matching '{text}' not found on current screen")

        return self.mouse_click(button=button, x=widget.center_x, y=widget.center_y, coord_space="gui")

    def key_input(
        self,
        key: str | int,
        *,
        action: str = "tap",
        modifiers: int = 0,
        hold_ticks: int = 1,
    ) -> dict[str, Any]:
        return self.transport.call_tool_json(
            "key_input",
            {
                "key": str(key),
                "action": action,
                "modifiers": int(modifiers),
                "holdTicks": int(hold_ticks),
            },
        )

    def tap_key(self, key: str | int, *, hold_ticks: int = 1, modifiers: int = 0) -> dict[str, Any]:
        return self.key_input(key, action="tap", hold_ticks=hold_ticks, modifiers=modifiers)

    def hold_key(self, key: str | int, ticks: int = 1, *, modifiers: int = 0) -> dict[str, Any]:
        return self.key_input(key, action="hold", hold_ticks=ticks, modifiers=modifiers)

    def press_key(self, key: str | int, *, modifiers: int = 0) -> dict[str, Any]:
        return self.key_input(key, action="press", hold_ticks=0, modifiers=modifiers)

    def release_key(self, key: str | int, *, modifiers: int = 0) -> dict[str, Any]:
        return self.key_input(key, action="release", modifiers=modifiers)

    @contextlib.contextmanager
    def holding_keys(self, *keys: str | int, modifiers: int = 0) -> Iterator[None]:
        """Hold one or more keys for the duration of the block and release them on exit."""
        pressed: list[str | int] = []
        try:
            for key in keys:
                self.press_key(key, modifiers=modifiers)
                pressed.append(key)
            yield
        finally:
            for key in reversed(pressed):
                try:
                    self.release_key(key, modifiers=modifiers)
                except Exception:  # noqa: BLE001
                    pass

    def type_text(self, text: str, *, press_enter: bool = False) -> dict[str, Any]:
        return self.transport.call_tool_json(
            "type_text",
            {"text": text, "pressEnter": bool(press_enter)},
        )

    def release_all_inputs(self) -> dict[str, Any]:
        return self.transport.call_tool_json("release_all_inputs")

    def set_look(
        self,
        yaw: float | None = None,
        pitch: float | None = None,
        *,
        relative: bool = False,
    ) -> dict[str, Any]:
        args: dict[str, Any] = {"relative": bool(relative)}
        if yaw is not None:
            args["yaw"] = float(yaw)
        if pitch is not None:
            args["pitch"] = float(pitch)
        return self.transport.call_tool_json("set_look", args)

    def look_at(self, x: float, y: float, z: float) -> dict[str, Any]:
        """Aim the local player's camera directly at world coordinates ``(x, y, z)``."""
        state = self.get_game_state()
        if state.player is None:
            raise ToolExecutionError("look_at", "Player is not in a world.")
        dx = x - state.player.x
        dy = y - state.player.eye_y
        dz = z - state.player.z
        horiz = math.hypot(dx, dz)
        yaw = math.degrees(math.atan2(-dx, dz))
        pitch = max(-90.0, min(90.0, -math.degrees(math.atan2(dy, horiz))))
        return self.set_look(yaw=yaw, pitch=pitch, relative=False)

    def select_hotbar_slot(self, slot: int) -> dict[str, Any]:
        return self.transport.call_tool_json("select_hotbar_slot", {"slot": int(slot)})

    def open_screen(self, target: str) -> dict[str, Any]:
        return self.transport.call_tool_json("open_screen", {"target": target})

    def close_screen(self) -> dict[str, Any]:
        return self.open_screen("close")

    def send_chat_or_command(self, message: str, *, mode: str = "auto") -> dict[str, Any]:
        return self.transport.call_tool_json("send_chat_or_command", {"message": message, "mode": mode})

    def send_chat(self, message: str) -> dict[str, Any]:
        return self.send_chat_or_command(message, mode="chat")

    def run_server_command(self, command: str) -> dict[str, Any]:
        cmd = command if command.startswith("/") else f"/{command}"
        return self.send_chat_or_command(cmd, mode="server_command")

    def run_client_command(self, command: str) -> dict[str, Any]:
        return self.send_chat_or_command(command, mode="client")

    # ------------------------------------------------------------------
    # 3. Epsilon modules, settings, and configs (5 tools + helpers)
    # ------------------------------------------------------------------

    def list_modules(
        self,
        *,
        category: str | None = None,
        enabled_only: bool | None = None,
        search: str | None = None,
        include_hud: bool = True,
    ) -> list[ModuleSummary]:
        args: dict[str, Any] = {"includeHud": bool(include_hud)}
        if category is not None:
            args["category"] = category
        if enabled_only is not None:
            args["enabledOnly"] = bool(enabled_only)
        if search is not None:
            args["search"] = search
        data = self.transport.call_tool_json("list_modules", args)
        return [ModuleSummary.from_dict(m) for m in data.get("modules", ()) if isinstance(m, dict)]

    def get_module(self, name: str) -> ModuleDetail:
        return ModuleDetail.from_dict(self.transport.call_tool_json("get_module", {"name": name}))

    def get_module_debug_data(
        self,
        module: str | None = None,
        *,
        include_disabled: bool = False,
        include_events: bool = True,
        event_limit: int = 50,
    ) -> dict[str, Any]:
        """Read custom live debug telemetry and recent debug events published by modules."""
        args: dict[str, Any] = {
            "includeDisabled": bool(include_disabled),
            "includeEvents": bool(include_events),
            "eventLimit": int(event_limit),
        }
        if module is not None:
            args["module"] = module
        return self.transport.call_tool_json("get_module_debug_data", args)

    def set_module_state(
        self,
        name: str | None = None,
        *,
        modules: Sequence[str] | None = None,
        enabled: bool | None = None,
        toggle: bool = False,
    ) -> dict[str, Any]:
        args: dict[str, Any] = {"toggle": bool(toggle)}
        if name is not None:
            args["name"] = name
        if modules is not None:
            args["modules"] = list(modules)
        if enabled is not None:
            args["enabled"] = bool(enabled)
        return self.transport.call_tool_json("set_module_state", args)

    def enable_module(self, name: str) -> dict[str, Any]:
        return self.set_module_state(name, enabled=True)

    def disable_module(self, name: str) -> dict[str, Any]:
        return self.set_module_state(name, enabled=False)

    def toggle_module(self, name: str) -> dict[str, Any]:
        return self.set_module_state(name, toggle=True)

    def is_module_enabled(self, name: str) -> bool:
        return self.get_module(name).enabled

    def set_module_setting(self, module: str, setting: str, value: Any = None) -> dict[str, Any]:
        args: dict[str, Any] = {"module": module, "setting": setting}
        if value is not None:
            args["value"] = value
        return self.transport.call_tool_json("set_module_setting", args)

    set_setting = set_module_setting

    def get_setting(self, module: str, setting: str) -> SettingInfo:
        detail = self.get_module(module)
        found = detail.get_setting(setting)
        if found is None:
            raise ToolExecutionError("get_setting", f"Setting '{setting}' not found on module '{detail.name}'")
        return found

    @contextlib.contextmanager
    def temporary_module(
        self,
        name: str,
        *,
        enabled: bool | None = None,
        settings: dict[str, Any] | None = None,
    ) -> Iterator[ModuleDetail]:
        """Temporarily modify a module's enabled state and/or settings, restoring them on exit."""
        before = self.get_module(name)
        canonical_name = before.name
        saved_settings: list[tuple[str, Any]] = []
        try:
            if settings:
                for setting_name, new_val in settings.items():
                    prior = before.get_setting(setting_name)
                    if prior is not None:
                        restorable, restore_val = prior.to_restore_payload()
                        if restorable:
                            saved_settings.append((prior.name, restore_val))
                    self.set_module_setting(canonical_name, setting_name, new_val)
            if enabled is not None and before.enabled != enabled:
                self.set_module_state(canonical_name, enabled=enabled)
            yield self.get_module(canonical_name)
        finally:
            if enabled is not None:
                try:
                    self.set_module_state(canonical_name, enabled=before.enabled)
                except Exception:  # noqa: BLE001
                    pass
            for setting_name, old_val in reversed(saved_settings):
                try:
                    self.set_module_setting(canonical_name, setting_name, old_val)
                except Exception:  # noqa: BLE001
                    pass

    def manage_config(self, action: str, name: str | None = None) -> dict[str, Any]:
        args: dict[str, Any] = {"action": action}
        if name is not None:
            args["name"] = name
        return self.transport.call_tool_json("manage_config", args)

    def list_configs(self) -> dict[str, Any]:
        return self.manage_config("list")

    def save_config(self) -> dict[str, Any]:
        return self.manage_config("save")

    def save_config_as(self, name: str) -> dict[str, Any]:
        return self.manage_config("save_as", name=name)

    def switch_config(self, name: str) -> dict[str, Any]:
        return self.manage_config("switch", name=name)

    def reload_config(self) -> dict[str, Any]:
        return self.manage_config("reload")

    def new_config(self, name: str) -> dict[str, Any]:
        return self.manage_config("new", name=name)

    # ------------------------------------------------------------------
    # 4. Synchronization / waiting helpers for GameTests
    # ------------------------------------------------------------------

    def sleep(self, seconds: float) -> None:
        time.sleep(max(0.0, float(seconds)))

    def wait_until(
        self,
        predicate: Callable[[], T | None],
        *,
        timeout: float = 10.0,
        interval: float = 0.05,
        description: str = "condition",
    ) -> T:
        """Poll *predicate* until it returns a truthy value or *timeout* seconds elapse."""
        deadline = time.monotonic() + float(timeout)
        while True:
            value = predicate()
            if value:
                return value
            if time.monotonic() >= deadline:
                raise GameTestTimeoutError(f"Timed out after {timeout:.2f}s waiting for {description}")
            time.sleep(min(interval, max(0.005, deadline - time.monotonic())))

    def wait_ticks(
        self,
        ticks: int,
        *,
        timeout: float | None = None,
        poll_interval: float = 0.025,
    ) -> GameState:
        """Wait until Minecraft world ``gameTime`` advances by at least *ticks* client ticks.

        If not currently in a world, falls back to sleeping ``ticks * 0.05`` seconds.
        """
        if ticks <= 0:
            return self.get_game_state()
        initial = self.get_game_state()
        if not initial.in_world or initial.game_time is None:
            time.sleep(ticks * 0.05)
            return self.get_game_state()

        target_game_time = initial.game_time + int(ticks)
        effective_timeout = float(timeout) if timeout is not None else max(3.0, ticks * 0.05 * 3.0 + 2.0)

        def _reached() -> GameState | None:
            st = self.get_game_state()
            if st.game_time is not None and st.game_time >= target_game_time:
                return st
            return None

        return self.wait_until(
            _reached,
            timeout=effective_timeout,
            interval=poll_interval,
            description=f"{ticks} game ticks (gameTime >= {target_game_time})",
        )

    def wait_for_world(self, *, timeout: float = 30.0, interval: float = 0.1) -> GameState:
        """Wait until the client is inside a world with a loaded local player."""
        def _in_world() -> GameState | None:
            st = self.get_game_state()
            return st if (st.in_world and st.player is not None) else None

        return self.wait_until(_in_world, timeout=timeout, interval=interval, description="player in world")

    def wait_for_screen(
        self,
        screen_name: str | None = None,
        *,
        has_screen: bool = True,
        timeout: float = 5.0,
        interval: float = 0.05,
    ) -> ScreenInfo:
        """Wait for a GUI screen to open (optionally matching *screen_name*) or close (``has_screen=False``)."""
        query = screen_name.lower() if screen_name else None

        def _match() -> ScreenInfo | None:
            info = self.get_screen_info()
            if not has_screen:
                return info if not info.has_screen else None
            if not info.has_screen:
                return None
            if query is None:
                return info
            haystack = f"{info.screen_simple_name} {info.screen_class} {info.screen_title}".lower()
            return info if query in haystack else None

        desc = "no screen" if not has_screen else (f"screen matching '{screen_name}'" if screen_name else "any screen")
        return self.wait_until(_match, timeout=timeout, interval=interval, description=desc)

    def wait_for_player_moved(
        self,
        min_distance: float = 0.5,
        *,
        origin: tuple[float, float, float] | None = None,
        horizontal_only: bool = False,
        timeout: float = 5.0,
        interval: float = 0.05,
    ) -> PlayerState:
        """Wait until the local player moves at least *min_distance* blocks from *origin*."""
        if origin is None:
            st = self.get_game_state()
            if st.player is None:
                raise ToolExecutionError("wait_for_player_moved", "Player is not in a world.")
            origin = st.player.pos
        ox, oy, oz = origin

        def _moved() -> PlayerState | None:
            st = self.get_game_state()
            if st.player is None:
                return None
            if st.player.distance_to(ox, oy, oz, horizontal_only=horizontal_only) >= min_distance:
                return st.player
            return None

        return self.wait_until(
            _moved,
            timeout=timeout,
            interval=interval,
            description=f"player to move >= {min_distance:.2f} blocks",
        )


def connect(
    host: str | None = None,
    port: int | None = None,
    *,
    timeout: float = 30.0,
    wait_ready: bool = False,
    ready_timeout: float = 30.0,
    release_inputs_on_exit: bool = False,
) -> DebugBridge:
    """Convenience constructor to connect to a running Epsilon DebugBridge instance."""
    transport = McpTransport(host=host, port=port, timeout=timeout)
    if wait_ready:
        transport.wait_until_ready(timeout=ready_timeout)
    return DebugBridge(
        transport=transport,
        auto_init=True,
        release_inputs_on_exit=release_inputs_on_exit,
    )
