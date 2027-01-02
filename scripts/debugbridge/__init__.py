"""Epsilon DebugBridge Python SDK for game automation, recording, and GameTests.

Zero-dependency pure Python (3.10+) client wrapping all 29 DebugBridge MCP tools,
4 MCP resources, local GameRecorder dataset loading / Palette+RLE chunk decoding,
and a self-cleaning GameTest harness.

Quick start::

    from scripts.debugbridge import connect, GameTestSuite

    # One-off interactive control
    with connect() as bridge:
        state = bridge.get_game_state()
        with bridge.recorder.record(session_name="smoke", record_chunks=True) as rec:
            bridge.hold_key("w", ticks=20)
            bridge.wait_ticks(22)
        print(rec.session.summary())
"""

from __future__ import annotations

from .client import DebugBridge, PacketRecorderNamespace, RecorderNamespace, connect
from .exceptions import (
    BridgeConnectionError,
    DebugBridgeError,
    GameTestAssertionError,
    GameTestTimeoutError,
    McpProtocolError,
    ToolExecutionError,
)
from .gametest import (
    GameTestContext,
    GameTestResult,
    GameTestSuite,
    GameTestSuiteReport,
    gametest,
    main_exit,
)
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
    WidgetInfo,
)
from .recording import (
    SECTION_VOLUME,
    ActivePacketRecording,
    ActiveRecording,
    PacketRecordingSession,
    RecordingSession,
    decode_section,
    decode_section_3d,
    decode_section_numpy,
    default_packet_recordings_dir,
    default_recordings_dir,
    open_jsonl,
)
from .transport import DEFAULT_HOST, DEFAULT_PORT, McpTransport, resolve_endpoint

__all__ = [
    # Client & transport
    "DEFAULT_HOST",
    "DEFAULT_PORT",
    "DebugBridge",
    "McpTransport",
    "PacketRecorderNamespace",
    "RecorderNamespace",
    "connect",
    "resolve_endpoint",
    # GameTest harness
    "GameTestContext",
    "GameTestResult",
    "GameTestSuite",
    "GameTestSuiteReport",
    "gametest",
    "main_exit",
    # Recording & chunk decoding
    "SECTION_VOLUME",
    "ActivePacketRecording",
    "ActiveRecording",
    "PacketRecordingOptions",
    "PacketRecordingSession",
    "RecordingOptions",
    "RecordingSession",
    "decode_section",
    "decode_section_3d",
    "decode_section_numpy",
    "default_packet_recordings_dir",
    "default_recordings_dir",
    "open_jsonl",
    # Data models
    "GameState",
    "HealthInfo",
    "ItemInfo",
    "ModuleDetail",
    "ModuleSummary",
    "PlayerState",
    "ScreenInfo",
    "Screenshot",
    "SettingInfo",
    "WidgetInfo",
    # Exceptions
    "BridgeConnectionError",
    "DebugBridgeError",
    "GameTestAssertionError",
    "GameTestTimeoutError",
    "McpProtocolError",
    "ToolExecutionError",
]
