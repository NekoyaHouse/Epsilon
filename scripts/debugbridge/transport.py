"""Zero-dependency Streamable HTTP MCP transport for Epsilon DebugBridge."""

from __future__ import annotations

import itertools
import json
import os
import threading
import time
import urllib.error
import urllib.request
from typing import Any

from .exceptions import BridgeConnectionError, GameTestTimeoutError, McpProtocolError, ToolExecutionError
from .models import HealthInfo

DEFAULT_HOST = "127.0.0.1"
DEFAULT_PORT = 9650
ENV_HOST = "EPSILON_DEBUGBRIDGE_HOST"
ENV_PORT = "EPSILON_DEBUGBRIDGE_PORT"
PROTOCOL_VERSION = "2025-06-18"


def resolve_endpoint(host: str | None = None, port: int | None = None) -> tuple[str, int]:
    """Resolve DebugBridge host/port from explicit args, environment variables, or defaults."""
    resolved_host = (host or os.environ.get(ENV_HOST) or DEFAULT_HOST).strip() or DEFAULT_HOST
    if port is not None:
        resolved_port = int(port)
    else:
        env_raw = (os.environ.get(ENV_PORT) or "").strip()
        try:
            resolved_port = int(env_raw) if env_raw else DEFAULT_PORT
        except ValueError:
            resolved_port = DEFAULT_PORT
    return resolved_host, resolved_port


class McpTransport:
    """Low-level JSON-RPC 2.0 client over DebugBridge Streamable HTTP (``POST /mcp``)."""

    def __init__(
        self,
        host: str | None = None,
        port: int | None = None,
        *,
        timeout: float = 30.0,
        client_name: str = "epsilon-gametest-py",
        client_version: str = "1.0.0",
    ) -> None:
        self.host, self.port = resolve_endpoint(host, port)
        self.timeout = float(timeout)
        self.client_name = client_name
        self.client_version = client_version

        self._lock = threading.Lock()
        self._id_counter = itertools.count(1)
        self._session_id: str | None = None
        self._initialized = False
        self._server_info: dict[str, Any] | None = None

    @property
    def base_url(self) -> str:
        return f"http://{self.host}:{self.port}"

    @property
    def mcp_url(self) -> str:
        return f"{self.base_url}/mcp"

    @property
    def health_url(self) -> str:
        return f"{self.base_url}/health"

    @property
    def session_id(self) -> str | None:
        return self._session_id

    @property
    def server_info(self) -> dict[str, Any] | None:
        return self._server_info

    def health(self, *, timeout: float | None = None) -> HealthInfo:
        """Query ``GET /health`` without requiring MCP initialization."""
        req = urllib.request.Request(self.health_url, method="GET")
        status, _, body = self._send_http(req, timeout=timeout)
        if status != 200:
            raise BridgeConnectionError(f"GET {self.health_url} returned HTTP {status}: {body!r}")
        data = self._parse_json(body, context="GET /health")
        if not isinstance(data, dict):
            raise BridgeConnectionError(f"Unexpected /health payload: {data!r}")
        return HealthInfo.from_dict(data)

    def is_alive(self, *, timeout: float = 2.0) -> bool:
        """Return True if DebugBridge responds cleanly on ``/health``."""
        try:
            info = self.health(timeout=timeout)
            return info.running
        except DebugBridgeErrorTuple:
            return False

    def wait_until_ready(self, *, timeout: float = 30.0, interval: float = 0.25) -> HealthInfo:
        """Poll ``GET /health`` until DebugBridge is running or *timeout* expires."""
        deadline = time.monotonic() + timeout
        last_error: Exception | None = None
        while True:
            try:
                info = self.health(timeout=min(2.0, max(0.2, deadline - time.monotonic())))
                if info.running:
                    return info
            except Exception as exc:  # noqa: BLE001
                last_error = exc
            if time.monotonic() >= deadline:
                raise GameTestTimeoutError(
                    f"DebugBridge at {self.base_url} did not become ready within {timeout:.1f}s "
                    f"(last error: {last_error})"
                )
            time.sleep(interval)

    def initialize(self) -> dict[str, Any]:
        """Perform the MCP ``initialize`` handshake and send ``notifications/initialized``."""
        result = self.request(
            "initialize",
            {
                "protocolVersion": PROTOCOL_VERSION,
                "capabilities": {},
                "clientInfo": {
                    "name": self.client_name,
                    "version": self.client_version,
                },
            },
        )
        self._server_info = result.get("serverInfo") if isinstance(result, dict) else None
        self._initialized = True
        self.notify("notifications/initialized")
        return result

    def ensure_initialized(self) -> None:
        """Initialize the MCP session lazily on first use."""
        if not self._initialized:
            self.initialize()

    def ping(self) -> dict[str, Any]:
        self.ensure_initialized()
        return self.request("ping")

    def list_tools(self) -> list[dict[str, Any]]:
        self.ensure_initialized()
        result = self.request("tools/list")
        tools = result.get("tools", [])
        return list(tools) if isinstance(tools, list) else []

    def list_resources(self) -> list[dict[str, Any]]:
        self.ensure_initialized()
        result = self.request("resources/list")
        resources = result.get("resources", [])
        return list(resources) if isinstance(resources, list) else []

    def read_resource(self, uri: str) -> str:
        """Read a resource by URI and return its text content."""
        self.ensure_initialized()
        result = self.request("resources/read", {"uri": uri})
        contents = result.get("contents", [])
        if isinstance(contents, list) and contents:
            first = contents[0]
            if isinstance(first, dict) and "text" in first:
                return str(first["text"])
        return ""

    def call_tool_raw(self, name: str, arguments: dict[str, Any] | None = None) -> dict[str, Any]:
        """Call an MCP tool and return the raw MCP ``CallToolResult`` dict.

        Raises :class:`ToolExecutionError` if the tool returns ``isError=True``.
        """
        self.ensure_initialized()
        clean_args = {k: v for k, v in (arguments or {}).items() if v is not None}
        result = self.request("tools/call", {"name": name, "arguments": clean_args})
        if not isinstance(result, dict):
            raise ToolExecutionError(name, f"Malformed tool result: {result!r}")
        if result.get("isError"):
            message = self._extract_text(result) or "Unknown tool error"
            raise ToolExecutionError(name, message, raw_result=result)
        return result

    def call_tool_json(self, name: str, arguments: dict[str, Any] | None = None) -> dict[str, Any]:
        """Call an MCP tool and return its decoded JSON object payload."""
        raw = self.call_tool_raw(name, arguments)
        structured = raw.get("structuredContent")
        if isinstance(structured, dict):
            return structured
        text = self._extract_text(raw)
        if text:
            try:
                parsed = json.loads(text)
                if isinstance(parsed, dict):
                    return parsed
                return {"value": parsed}
            except json.JSONDecodeError:
                return {"text": text}
        return {}

    def request(self, method: str, params: dict[str, Any] | None = None) -> dict[str, Any]:
        """Send a JSON-RPC 2.0 request and return the ``result`` object."""
        with self._lock:
            req_id = next(self._id_counter)

        payload: dict[str, Any] = {
            "jsonrpc": "2.0",
            "id": req_id,
            "method": method,
        }
        if params is not None:
            payload["params"] = params

        status, _, body = self._post_mcp(payload)
        if status != 200:
            raise BridgeConnectionError(f"POST {self.mcp_url} ({method}) returned HTTP {status}: {body!r}")

        response = self._parse_json(body, context=f"JSON-RPC {method}")
        if not isinstance(response, dict):
            raise BridgeConnectionError(f"Unexpected JSON-RPC response for {method}: {response!r}")

        if "error" in response and response["error"] is not None:
            err = response["error"]
            raise McpProtocolError(
                code=int(err.get("code", -32603)),
                message=str(err.get("message", "Unknown JSON-RPC error")),
                data=err.get("data"),
            )

        result = response.get("result")
        return result if isinstance(result, dict) else {"value": result}

    def notify(self, method: str, params: dict[str, Any] | None = None) -> None:
        """Send a JSON-RPC 2.0 notification (expects HTTP 202 Accepted)."""
        payload: dict[str, Any] = {"jsonrpc": "2.0", "method": method}
        if params is not None:
            payload["params"] = params
        status, _, body = self._post_mcp(payload)
        if status not in (200, 202, 204):
            raise BridgeConnectionError(f"Notification '{method}' failed with HTTP {status}: {body!r}")

    def close(self) -> None:
        """Terminate the Streamable HTTP MCP session (best-effort ``DELETE /mcp``)."""
        sid = self._session_id
        self._session_id = None
        self._initialized = False
        if not sid:
            return
        headers = {"Mcp-Session-Id": sid}
        req = urllib.request.Request(self.mcp_url, headers=headers, method="DELETE")
        try:
            self._send_http(req, timeout=min(self.timeout, 3.0))
        except Exception:  # noqa: BLE001
            pass

    def _post_mcp(self, payload: dict[str, Any]) -> tuple[int, dict[str, str], bytes]:
        encoded = json.dumps(payload, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
        headers = {
            "Content-Type": "application/json; charset=utf-8",
            "Accept": "application/json, text/event-stream",
            "MCP-Protocol-Version": PROTOCOL_VERSION,
        }
        if self._session_id:
            headers["Mcp-Session-Id"] = self._session_id
        req = urllib.request.Request(self.mcp_url, data=encoded, headers=headers, method="POST")
        status, resp_headers, body = self._send_http(req)
        new_sid = resp_headers.get("mcp-session-id")
        if new_sid:
            self._session_id = new_sid
        return status, resp_headers, body

    def _send_http(
        self,
        req: urllib.request.Request,
        *,
        timeout: float | None = None,
    ) -> tuple[int, dict[str, str], bytes]:
        effective_timeout = self.timeout if timeout is None else float(timeout)
        try:
            with urllib.request.urlopen(req, timeout=effective_timeout) as resp:
                status = int(resp.status)
                headers = {k.lower(): v for k, v in resp.headers.items()}
                body = resp.read()
                return status, headers, body
        except urllib.error.HTTPError as exc:
            body = exc.read()
            headers = {k.lower(): v for k, v in exc.headers.items()} if exc.headers else {}
            return int(exc.code), headers, body
        except (urllib.error.URLError, TimeoutError, OSError) as exc:
            raise BridgeConnectionError(
                f"Failed to connect to Epsilon DebugBridge at {self.base_url}: {exc}"
            ) from exc

    @staticmethod
    def _parse_json(body: bytes, *, context: str) -> Any:
        try:
            return json.loads(body.decode("utf-8"))
        except (UnicodeDecodeError, json.JSONDecodeError) as exc:
            raise BridgeConnectionError(f"Invalid JSON in {context}: {exc}") from exc

    @staticmethod
    def _extract_text(tool_result: dict[str, Any]) -> str:
        content = tool_result.get("content")
        if not isinstance(content, list):
            return ""
        parts = [str(item.get("text", "")) for item in content if isinstance(item, dict) and item.get("type") == "text"]
        return "\n".join(p for p in parts if p)


DebugBridgeErrorTuple = (BridgeConnectionError, OSError, TimeoutError)
