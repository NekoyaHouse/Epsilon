"""Local GameRecorder dataset loader, Palette+RLE chunk decoder, and active recording handle."""

from __future__ import annotations

import fnmatch
import gzip
import json
import math
from pathlib import Path
from typing import TYPE_CHECKING, Any, Callable, Iterator

from .exceptions import DebugBridgeError

if TYPE_CHECKING:
    from .client import PacketRecorderNamespace, RecorderNamespace
    from .models import PacketRecordingOptions, RecordingOptions

SECTION_VOLUME = 16 * 16 * 16


def default_recordings_dir() -> Path:
    """Return the default Epsilon recordings directory (``~/.epsilon/recordings``)."""
    return Path.home() / ".epsilon" / "recordings"


def default_packet_recordings_dir() -> Path:
    """Return the default Epsilon packet recordings directory (``~/.epsilon/packet_recordings``)."""
    return Path.home() / ".epsilon" / "packet_recordings"


def open_jsonl(path: str | Path) -> Iterator[dict[str, Any]]:
    """Stream JSON objects from a ``.jsonl`` or ``.jsonl.gz`` file."""
    file_path = Path(path)
    opener = gzip.open if file_path.suffix == ".gz" else open
    with opener(file_path, "rt", encoding="utf-8") as fh:
        for line in fh:
            stripped = line.strip()
            if stripped:
                yield json.loads(stripped)


def decode_section(section: dict[str, Any]) -> tuple[list[str], list[int]]:
    """Decode a Palette+RLE 16x16x16 section into ``(palette, flat_indices)``.

    Flat index layout follows DebugBridge's ``yzx`` order:
    ``index = (y << 8) | (z << 4) | x`` for ``x, y, z in [0, 15]``.
    """
    palette = [str(item) for item in section.get("palette", ())]
    flat: list[int] = []
    for entry in section.get("rle", ()):
        palette_idx, run_len = int(entry[0]), int(entry[1])
        flat.extend([palette_idx] * run_len)
    if len(flat) != SECTION_VOLUME:
        raise DebugBridgeError(f"Expected decoded section length {SECTION_VOLUME}, got {len(flat)}")
    return palette, flat


def decode_section_3d(section: dict[str, Any]) -> tuple[list[str], list[list[list[int]]]]:
    """Decode a Palette+RLE section into pure-Python nested ``[y][z][x]`` indices."""
    palette, flat = decode_section(section)
    grid: list[list[list[int]]] = []
    for y in range(16):
        plane: list[list[int]] = []
        y_off = y << 8
        for z in range(16):
            row_start = y_off | (z << 4)
            plane.append(flat[row_start : row_start + 16])
        grid.append(plane)
    return palette, grid


def decode_section_numpy(section: dict[str, Any]) -> tuple[list[str], Any]:
    """Decode a Palette+RLE section into a ``(16, 16, 16)`` NumPy int32 tensor ``[y, z, x]``.

    Requires optional ``numpy`` package.
    """
    try:
        import numpy as np
    except ImportError as exc:
        raise ImportError("decode_section_numpy requires 'numpy'; use decode_section() for stdlib decoding.") from exc

    palette = [str(item) for item in section.get("palette", ())]
    flat = np.empty(SECTION_VOLUME, dtype=np.int32)
    cursor = 0
    for entry in section.get("rle", ()):
        palette_idx, run_len = int(entry[0]), int(entry[1])
        flat[cursor : cursor + run_len] = palette_idx
        cursor += run_len
    if cursor != SECTION_VOLUME:
        raise DebugBridgeError(f"Expected decoded section length {SECTION_VOLUME}, got {cursor}")
    return palette, flat.reshape((16, 16, 16))


def _normalize_module_key(raw: str) -> str:
    return raw.strip().replace(" ", "").replace("_", "").replace("-", "").lower()


def _section_block_at(section: dict[str, Any], local_x: int, local_y: int, local_z: int) -> str:
    """Look up a single block in a Palette+RLE section without allocating all 4096 entries."""
    target_idx = (local_y << 8) | (local_z << 4) | local_x
    cursor = 0
    palette = section.get("palette", ())
    for entry in section.get("rle", ()):
        palette_idx, run_len = int(entry[0]), int(entry[1])
        if cursor <= target_idx < cursor + run_len:
            return str(palette[palette_idx])
        cursor += run_len
    return "minecraft:air"


class RecordingSession:
    """Reader and query helper for a completed or in-progress GameRecorder session on disk."""

    def __init__(self, session_dir: str | Path) -> None:
        self.session_dir = Path(session_dir).expanduser().resolve()
        if not self.session_dir.is_dir():
            raise FileNotFoundError(f"Recording session directory does not exist: {self.session_dir}")
        self._manifest_cache: dict[str, Any] | None = None

    @classmethod
    def from_id(cls, session_id: str, output_dir: str | Path | None = None) -> RecordingSession:
        root = Path(output_dir).expanduser() if output_dir else default_recordings_dir()
        return cls(root / session_id)

    @property
    def session_id(self) -> str:
        return str(self.manifest.get("sessionId") or self.session_dir.name)

    @property
    def manifest(self) -> dict[str, Any]:
        if self._manifest_cache is None:
            manifest_path = self.session_dir / "manifest.json"
            if manifest_path.is_file():
                self._manifest_cache = json.loads(manifest_path.read_text(encoding="utf-8"))
            else:
                self._manifest_cache = {"sessionId": self.session_dir.name, "files": {}}
        return self._manifest_cache

    def reload_manifest(self) -> dict[str, Any]:
        self._manifest_cache = None
        return self.manifest

    @property
    def options(self) -> dict[str, Any]:
        opts = self.manifest.get("options")
        return dict(opts) if isinstance(opts, dict) else {}

    @property
    def stats(self) -> dict[str, Any]:
        stats = self.manifest.get("stats")
        return dict(stats) if isinstance(stats, dict) else {}

    @property
    def completed(self) -> bool:
        return bool(self.manifest.get("completed", False))

    @property
    def duration_ms(self) -> int:
        return int(self.manifest.get("durationMs", 0))

    @property
    def files(self) -> dict[str, str]:
        raw = self.manifest.get("files")
        return dict(raw) if isinstance(raw, dict) else {}

    def resolve_stream_path(self, stream_name: str) -> Path | None:
        """Resolve ``ticks``, ``events``, or ``chunks`` file path (supporting ``.jsonl`` and ``.jsonl.gz``)."""
        rel = self.files.get(stream_name)
        if rel:
            candidate = self.session_dir / rel
            if candidate.is_file():
                return candidate
        for ext in ("jsonl", "jsonl.gz"):
            candidate = self.session_dir / f"{stream_name}.{ext}"
            if candidate.is_file():
                return candidate
        return None

    def iter_ticks(self) -> Iterator[dict[str, Any]]:
        path = self.resolve_stream_path("ticks")
        if path is None:
            return
        yield from open_jsonl(path)

    def load_ticks(self) -> list[dict[str, Any]]:
        return list(self.iter_ticks())

    def iter_events(
        self,
        *,
        event_type: str | None = None,
        actor: str | None = None,
    ) -> Iterator[dict[str, Any]]:
        path = self.resolve_stream_path("events")
        if path is None:
            return
        for ev in open_jsonl(path):
            if event_type is not None and ev.get("type") != event_type:
                continue
            if actor is not None and ev.get("actor") != actor:
                continue
            yield ev

    def load_events(
        self,
        *,
        event_type: str | None = None,
        actor: str | None = None,
    ) -> list[dict[str, Any]]:
        return list(self.iter_events(event_type=event_type, actor=actor))

    def iter_chunks(self) -> Iterator[dict[str, Any]]:
        path = self.resolve_stream_path("chunks")
        if path is None:
            return
        yield from open_jsonl(path)

    def load_chunks(self) -> list[dict[str, Any]]:
        return list(self.iter_chunks())

    def count_events(self, event_type: str | None = None, *, actor: str | None = None) -> int:
        return sum(1 for _ in self.iter_events(event_type=event_type, actor=actor))

    def find_events(self, predicate: Callable[[dict[str, Any]], bool]) -> list[dict[str, Any]]:
        return [ev for ev in self.iter_events() if predicate(ev)]

    def iter_module_debug(self, module_name: str) -> Iterator[dict[str, Any]]:
        """Yield per-tick custom debug snapshots for *module_name* aligned with tick timestamps."""
        target = _normalize_module_key(module_name)
        for frame in self.iter_ticks():
            mod_map = frame.get("moduleDebug")
            if not isinstance(mod_map, dict):
                continue
            matched_data: dict[str, Any] | None = None
            for key, value in mod_map.items():
                if _normalize_module_key(str(key)) == target and isinstance(value, dict):
                    matched_data = value
                    break
            if matched_data is None:
                continue
            yield {
                "seq": frame.get("seq"),
                "epochMs": frame.get("epochMs"),
                "relMs": frame.get("relMs"),
                "relNano": frame.get("relNano"),
                "gameTime": frame.get("gameTime"),
                "self": frame.get("self"),
                "players": frame.get("players", []),
                "debug": matched_data,
            }

    def load_module_debug(self, module_name: str) -> list[dict[str, Any]]:
        return list(self.iter_module_debug(module_name))

    def iter_module_debug_events(
        self,
        module_name: str | None = None,
        *,
        event_name: str | None = None,
    ) -> Iterator[dict[str, Any]]:
        """Yield ``module_debug`` events emitted via ``Module.emitDebugEvent``."""
        target_mod = _normalize_module_key(module_name) if module_name is not None else None
        for ev in self.iter_events(event_type="module_debug"):
            if target_mod is not None and _normalize_module_key(str(ev.get("module", ""))) != target_mod:
                continue
            if event_name is not None and ev.get("event") != event_name:
                continue
            yield ev

    def load_module_debug_events(
        self,
        module_name: str | None = None,
        *,
        event_name: str | None = None,
    ) -> list[dict[str, Any]]:
        return list(self.iter_module_debug_events(module_name, event_name=event_name))

    def extract_player_trajectory(self, player_name: str | None = None) -> list[dict[str, Any]]:
        """Extract a compact time-aligned trajectory for local (``None``) or a named remote player."""
        target = player_name.lower() if player_name is not None else None
        rows: list[dict[str, Any]] = []
        for frame in self.iter_ticks():
            record: dict[str, Any] | None = None
            if target is None:
                self_data = frame.get("self")
                if isinstance(self_data, dict):
                    record = self_data
            else:
                for p in frame.get("players", ()):
                    if isinstance(p, dict) and str(p.get("name", "")).lower() == target:
                        record = p
                        break
            if record is None:
                continue
            rows.append(
                {
                    "seq": frame.get("seq"),
                    "relMs": frame.get("relMs"),
                    "gameTime": frame.get("gameTime"),
                    "name": record.get("name"),
                    "x": record.get("x"),
                    "y": record.get("y"),
                    "z": record.get("z"),
                    "dx": record.get("dx"),
                    "dy": record.get("dy"),
                    "dz": record.get("dz"),
                    "yaw": record.get("yaw"),
                    "pitch": record.get("pitch"),
                    "onGround": record.get("onGround"),
                    "sprinting": record.get("sprinting"),
                    "crouching": record.get("crouching"),
                    "health": record.get("health"),
                    "swinging": record.get("swinging"),
                    "isUsingItem": record.get("isUsingItem"),
                }
            )
        return rows

    def get_block_at(
        self,
        world_x: int,
        world_y: int,
        world_z: int,
        *,
        up_to_rel_ms: int | None = None,
    ) -> str | None:
        """Reconstruct the block state at ``(world_x, world_y, world_z)`` from chunk snapshots + block events.

        Returns ``None`` if no chunk snapshot or block update covered the coordinate.
        """
        chunk_x = math.floor(world_x / 16)
        chunk_z = math.floor(world_z / 16)
        section_y = math.floor(world_y / 16)
        local_x = world_x - chunk_x * 16
        local_y = world_y - section_y * 16
        local_z = world_z - chunk_z * 16

        latest_rel_ms = -1
        latest_state: str | None = None

        for chunk in self.iter_chunks():
            if chunk.get("chunkX") != chunk_x or chunk.get("chunkZ") != chunk_z:
                continue
            rel_ms = int(chunk.get("relMs", 0))
            if up_to_rel_ms is not None and rel_ms > up_to_rel_ms:
                continue
            if rel_ms < latest_rel_ms:
                continue
            min_y = int(chunk.get("minY", -64))
            height = int(chunk.get("height", 384))
            if not (min_y <= world_y < min_y + height):
                continue

            block_state = "minecraft:air"
            for sec in chunk.get("sections", ()):
                if sec.get("sectionY") == section_y:
                    block_state = _section_block_at(sec, local_x, local_y, local_z)
                    break
            latest_rel_ms = rel_ms
            latest_state = block_state

        for ev in self.iter_events():
            ev_type = ev.get("type")
            if ev_type not in ("block_update", "section_blocks_update"):
                continue
            rel_ms = int(ev.get("relMs", 0))
            if up_to_rel_ms is not None and rel_ms > up_to_rel_ms:
                continue
            if rel_ms < latest_rel_ms:
                continue
            if ev_type == "block_update":
                if ev.get("x") == world_x and ev.get("y") == world_y and ev.get("z") == world_z:
                    latest_rel_ms = rel_ms
                    latest_state = str(ev.get("state", ""))
            else:
                for change in ev.get("changes", ()):
                    if change.get("x") == world_x and change.get("y") == world_y and change.get("z") == world_z:
                        latest_rel_ms = rel_ms
                        latest_state = str(change.get("state", ""))

        return latest_state

    def summary(self) -> str:
        stats = self.stats
        return (
            f"RecordingSession(id={self.session_id!r}, completed={self.completed}, "
            f"duration_ms={self.duration_ms}, ticks={stats.get('tickCount', 0)}, "
            f"events={stats.get('eventCount', 0)}, chunks={stats.get('chunkSnapshotCount', 0)})"
        )

    def __repr__(self) -> str:
        return self.summary()


class ActiveRecording:
    """Context manager returned by ``bridge.recorder.record(...)``.

    Automatically stops and flushes the recording on exit and opens :attr:`session`.
    """

    def __init__(self, recorder: RecorderNamespace, options: RecordingOptions) -> None:
        self._recorder = recorder
        self._options = options
        self.start_result: dict[str, Any] | None = None
        self.stop_result: dict[str, Any] | None = None
        self.session: RecordingSession | None = None

    @property
    def session_id(self) -> str | None:
        if self.start_result and self.start_result.get("sessionId"):
            return str(self.start_result["sessionId"])
        return None

    @property
    def session_dir(self) -> Path | None:
        raw = None
        if self.stop_result and self.stop_result.get("sessionDir"):
            raw = self.stop_result["sessionDir"]
        elif self.start_result and self.start_result.get("sessionDir"):
            raw = self.start_result["sessionDir"]
        return Path(str(raw)) if raw else None

    def status(self) -> dict[str, Any]:
        return self._recorder.status()

    def snapshot_chunks(
        self,
        radius: int | None = None,
        include_block_properties: bool | None = None,
    ) -> dict[str, Any]:
        return self._recorder.snapshot_chunks(radius=radius, include_block_properties=include_block_properties)

    def stop(self) -> dict[str, Any]:
        if self.stop_result is None:
            self.stop_result = self._recorder.stop()
            sdir = self.session_dir
            if sdir is not None and sdir.is_dir():
                self.session = RecordingSession(sdir)
        return self.stop_result

    def __enter__(self) -> ActiveRecording:
        self.start_result = self._recorder.start(self._options)
        return self

    def __exit__(self, exc_type: Any, exc_val: Any, exc_tb: Any) -> None:
        try:
            self.stop()
        except Exception:
            if exc_type is None:
                raise


def _packet_matches_pattern(record: dict[str, Any], pattern: str) -> bool:
    query = pattern.strip().lower()
    if not query:
        return True
    candidates = (
        str(record.get("packetName", "")).lower(),
        str(record.get("packetType", "")).lower(),
        str(record.get("packetClass", "")).lower(),
    )
    if "*" in query or "?" in query:
        return any(fnmatch.fnmatchcase(c, query) for c in candidates if c)
    return any(query == c or query in c for c in candidates if c)


class PacketRecordingSession:
    """Reader and filter helper for a saved local PacketRecorder session on disk."""

    def __init__(self, session_dir: str | Path) -> None:
        self.session_dir = Path(session_dir).expanduser().resolve()
        if not self.session_dir.is_dir():
            raise FileNotFoundError(f"Packet recording session directory does not exist: {self.session_dir}")
        self._manifest_cache: dict[str, Any] | None = None

    @classmethod
    def from_id(cls, session_id: str, output_dir: str | Path | None = None) -> PacketRecordingSession:
        root = Path(output_dir).expanduser() if output_dir else default_packet_recordings_dir()
        return cls(root / session_id)

    @property
    def session_id(self) -> str:
        return str(self.manifest.get("sessionId") or self.session_dir.name)

    @property
    def manifest(self) -> dict[str, Any]:
        if self._manifest_cache is None:
            manifest_path = self.session_dir / "manifest.json"
            if manifest_path.is_file():
                self._manifest_cache = json.loads(manifest_path.read_text(encoding="utf-8"))
            else:
                self._manifest_cache = {"sessionId": self.session_dir.name, "files": {}}
        return self._manifest_cache

    def reload_manifest(self) -> dict[str, Any]:
        self._manifest_cache = None
        return self.manifest

    @property
    def options(self) -> dict[str, Any]:
        opts = self.manifest.get("options")
        return dict(opts) if isinstance(opts, dict) else {}

    @property
    def stats(self) -> dict[str, Any]:
        stats = self.manifest.get("stats")
        return dict(stats) if isinstance(stats, dict) else {}

    @property
    def counts_by_packet(self) -> dict[str, int]:
        raw = self.manifest.get("countsByPacket")
        if isinstance(raw, dict):
            return {str(k): int(v) for k, v in raw.items()}
        return self.count_by_packet()

    @property
    def completed(self) -> bool:
        return bool(self.manifest.get("completed", False))

    @property
    def duration_ms(self) -> int:
        return int(self.manifest.get("durationMs", 0))

    @property
    def files(self) -> dict[str, str]:
        raw = self.manifest.get("files")
        return dict(raw) if isinstance(raw, dict) else {}

    def resolve_packets_path(self) -> Path | None:
        rel = self.files.get("packets")
        if rel:
            candidate = self.session_dir / rel
            if candidate.is_file():
                return candidate
        for ext in ("jsonl", "jsonl.gz"):
            candidate = self.session_dir / f"packets.{ext}"
            if candidate.is_file():
                return candidate
        return None

    def iter_packets(
        self,
        *,
        direction: str | None = None,
        packet: str | None = None,
        cancelled: bool | None = None,
    ) -> Iterator[dict[str, Any]]:
        path = self.resolve_packets_path()
        if path is None:
            return
        dir_filter = direction.strip().lower() if direction else None
        for pkt in open_jsonl(path):
            if dir_filter and dir_filter not in ("both", "all") and str(pkt.get("direction", "")).lower() != dir_filter:
                continue
            if cancelled is not None and bool(pkt.get("cancelled", False)) != cancelled:
                continue
            if packet is not None and not _packet_matches_pattern(pkt, packet):
                continue
            yield pkt

    def load_packets(
        self,
        *,
        direction: str | None = None,
        packet: str | None = None,
        cancelled: bool | None = None,
    ) -> list[dict[str, Any]]:
        return list(self.iter_packets(direction=direction, packet=packet, cancelled=cancelled))

    def count_packets(
        self,
        *,
        direction: str | None = None,
        packet: str | None = None,
        cancelled: bool | None = None,
    ) -> int:
        return sum(1 for _ in self.iter_packets(direction=direction, packet=packet, cancelled=cancelled))

    def count_by_packet(self) -> dict[str, int]:
        counts: dict[str, int] = {}
        for pkt in self.iter_packets():
            key = f"{pkt.get('direction', '')}:{pkt.get('packetName', '')}"
            counts[key] = counts.get(key, 0) + 1
        return dict(sorted(counts.items(), key=lambda kv: kv[1], reverse=True))

    def find_packets(self, predicate: Callable[[dict[str, Any]], bool]) -> list[dict[str, Any]]:
        return [pkt for pkt in self.iter_packets() if predicate(pkt)]

    def summary(self) -> str:
        stats = self.stats
        return (
            f"PacketRecordingSession(id={self.session_id!r}, completed={self.completed}, "
            f"duration_ms={self.duration_ms}, recorded={stats.get('recordedCount', 0)}, "
            f"send={stats.get('sendCount', 0)}, receive={stats.get('receiveCount', 0)})"
        )

    def __repr__(self) -> str:
        return self.summary()


class ActivePacketRecording:
    """Context manager returned by ``bridge.packet_recorder.record(...)``."""

    def __init__(self, recorder: PacketRecorderNamespace, options: PacketRecordingOptions) -> None:
        self._recorder = recorder
        self._options = options
        self.start_result: dict[str, Any] | None = None
        self.stop_result: dict[str, Any] | None = None
        self.session: PacketRecordingSession | None = None

    @property
    def session_id(self) -> str | None:
        if self.start_result and self.start_result.get("sessionId"):
            return str(self.start_result["sessionId"])
        return None

    @property
    def session_dir(self) -> Path | None:
        raw = None
        if self.stop_result and self.stop_result.get("sessionDir"):
            raw = self.stop_result["sessionDir"]
        elif self.start_result and self.start_result.get("sessionDir"):
            raw = self.start_result["sessionDir"]
        return Path(str(raw)) if raw else None

    def status(self) -> dict[str, Any]:
        return self._recorder.status()

    def stop(self) -> dict[str, Any]:
        if self.stop_result is None:
            self.stop_result = self._recorder.stop()
            sdir = self.session_dir
            if sdir is not None and sdir.is_dir():
                self.session = PacketRecordingSession(sdir)
        return self.stop_result

    def __enter__(self) -> ActivePacketRecording:
        self.start_result = self._recorder.start(self._options)
        return self

    def __exit__(self, exc_type: Any, exc_val: Any, exc_tb: Any) -> None:
        try:
            self.stop()
        except Exception:
            if exc_type is None:
                raise
