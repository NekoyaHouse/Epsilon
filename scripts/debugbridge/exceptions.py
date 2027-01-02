"""Exception hierarchy for the Epsilon DebugBridge Python SDK."""

from __future__ import annotations

from typing import Any


class DebugBridgeError(Exception):
    """Base exception for all DebugBridge client and GameTest errors."""


class BridgeConnectionError(DebugBridgeError):
    """Raised when the client cannot connect to or communicate with DebugBridge."""


class McpProtocolError(DebugBridgeError):
    """Raised when the DebugBridge MCP server returns a JSON-RPC protocol error."""

    def __init__(self, code: int, message: str, data: Any = None) -> None:
        self.code = code
        self.rpc_message = message
        self.data = data
        super().__init__(f"MCP JSON-RPC error {code}: {message}")


class ToolExecutionError(DebugBridgeError):
    """Raised when an MCP tool returns ``isError=True``."""

    def __init__(self, tool_name: str, message: str, raw_result: dict[str, Any] | None = None) -> None:
        self.tool_name = tool_name
        self.tool_message = message
        self.raw_result = raw_result
        super().__init__(f"DebugBridge tool '{tool_name}' failed: {message}")


class GameTestTimeoutError(DebugBridgeError):
    """Raised when a polling/wait operation exceeds its timeout."""


class GameTestAssertionError(AssertionError, DebugBridgeError):
    """Raised when a GameTest assertion fails."""
