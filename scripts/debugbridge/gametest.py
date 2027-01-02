"""GameTest harness, assertions, auto-cleanup, recording integration, and CLI runner."""

from __future__ import annotations

import argparse
import contextlib
import json
import re
import sys
import time
import traceback
from dataclasses import dataclass, field
from datetime import datetime
from pathlib import Path
from typing import Any, Callable, Iterator, Sequence

from .client import DebugBridge, connect
from .exceptions import GameTestAssertionError
from .models import GameState, ModuleDetail, PacketRecordingOptions, RecordingOptions, ScreenInfo
from .recording import ActivePacketRecording, ActiveRecording, PacketRecordingSession, RecordingSession

_SAFE_FILE_RE = re.compile(r"[^a-zA-Z0-9._-]+")


def _safe_name(raw: str) -> str:
    cleaned = _SAFE_FILE_RE.sub("_", raw.strip()).strip("_")
    return cleaned or "unnamed"


@dataclass
class GameTestResult:
    """Outcome of a single GameTest execution."""

    name: str
    passed: bool
    duration_ms: int
    error_type: str | None = None
    error_message: str | None = None
    traceback_text: str | None = None
    steps: list[dict[str, Any]] = field(default_factory=list)
    notes: list[str] = field(default_factory=list)
    screenshots: list[str] = field(default_factory=list)
    recordings: list[str] = field(default_factory=list)
    artifacts_dir: str | None = None
    cleanup_errors: list[str] = field(default_factory=list)

    def to_dict(self) -> dict[str, Any]:
        return {
            "name": self.name,
            "passed": self.passed,
            "durationMs": self.duration_ms,
            "errorType": self.error_type,
            "errorMessage": self.error_message,
            "traceback": self.traceback_text,
            "steps": self.steps,
            "notes": self.notes,
            "screenshots": self.screenshots,
            "recordings": self.recordings,
            "artifactsDir": self.artifacts_dir,
            "cleanupErrors": self.cleanup_errors,
        }


@dataclass
class GameTestSuiteReport:
    """Aggregated report for a :class:`GameTestSuite` run."""

    suite_name: str
    started_at: str
    duration_ms: int
    results: list[GameTestResult]
    artifacts_dir: Path | None = None

    @property
    def total(self) -> int:
        return len(self.results)

    @property
    def passed_count(self) -> int:
        return sum(1 for r in self.results if r.passed)

    @property
    def failed_count(self) -> int:
        return sum(1 for r in self.results if not r.passed)

    @property
    def ok(self) -> bool:
        return all(r.passed for r in self.results)

    def to_dict(self) -> dict[str, Any]:
        return {
            "suite": self.suite_name,
            "startedAt": self.started_at,
            "durationMs": self.duration_ms,
            "ok": self.ok,
            "total": self.total,
            "passed": self.passed_count,
            "failed": self.failed_count,
            "artifactsDir": str(self.artifacts_dir) if self.artifacts_dir else None,
            "results": [r.to_dict() for r in self.results],
        }

    def save_json(self, path: str | Path | None = None) -> Path:
        if path is not None:
            target = Path(path)
        elif self.artifacts_dir is not None:
            target = self.artifacts_dir / "report.json"
        else:
            target = Path("gametest_report.json")
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(json.dumps(self.to_dict(), indent=2, ensure_ascii=False), encoding="utf-8")
        return target

    def format_summary(self) -> str:
        lines = [
            f"=== GameTest Suite: {self.suite_name} ===",
            f"Result: {'PASS' if self.ok else 'FAIL'} ({self.passed_count}/{self.total} passed, {self.duration_ms}ms)",
        ]
        for res in self.results:
            tag = "PASS" if res.passed else "FAIL"
            lines.append(f"  [{tag}] {res.name} ({res.duration_ms}ms)")
            if not res.passed and res.error_message:
                lines.append(f"         {res.error_type}: {res.error_message}")
            if res.recordings:
                lines.append(f"         recordings: {', '.join(res.recordings)}")
            if res.screenshots:
                lines.append(f"         screenshots: {', '.join(res.screenshots)}")
        if self.artifacts_dir is not None:
            lines.append(f"Artifacts: {self.artifacts_dir}")
        return "\n".join(lines)


class GameTestContext:
    """Execution context for a single GameTest with assertions, artifacts, and auto-cleanup.

    Can be used directly as a context manager in standalone scripts or automatically
    injected by :class:`GameTestSuite`.
    """

    def __init__(
        self,
        bridge: DebugBridge,
        test_name: str = "gametest",
        *,
        artifacts_dir: str | Path | None = None,
        capture_on_failure: bool = True,
        close_screen_on_exit: bool = False,
    ) -> None:
        self.bridge = bridge
        self.test_name = test_name
        self.capture_on_failure = capture_on_failure
        self.close_screen_on_exit = close_screen_on_exit

        if artifacts_dir is not None:
            self.test_dir: Path | None = Path(artifacts_dir) / _safe_name(test_name)
        else:
            self.test_dir = None

        self.steps: list[dict[str, Any]] = []
        self.notes: list[str] = []
        self.screenshots: list[Path] = []
        self.recordings: list[Path] = []
        self.cleanup_errors: list[str] = []
        self._cleanups: list[Callable[[], Any]] = []
        self._saved_module_states: dict[str, bool] = {}
        self._saved_setting_values: dict[tuple[str, str], Any] = {}
        self._active_recordings: list[ActiveRecording] = []
        self._active_packet_recordings: list[ActivePacketRecording] = []

    @property
    def current_recording(self) -> ActiveRecording | None:
        """Return the innermost active :class:`ActiveRecording` opened via :meth:`record`, if any."""
        return self._active_recordings[-1] if self._active_recordings else None

    def __enter__(self) -> GameTestContext:
        return self

    def __exit__(self, exc_type: Any, exc_val: Any, exc_tb: Any) -> None:
        if exc_type is not None and self.capture_on_failure:
            self._capture_failure_diagnostics()
        self.cleanup()

    # ------------------------------------------------------------------
    # Cleanup & test isolation helpers
    # ------------------------------------------------------------------

    def add_cleanup(self, callback: Callable[[], Any]) -> None:
        """Register a teardown callback executed in LIFO order when the test exits."""
        self._cleanups.append(callback)

    def cleanup(self) -> None:
        """Release all virtual inputs, stop active recordings, and restore mutated modules/settings."""
        # 1. Run user-registered cleanups in LIFO order
        while self._cleanups:
            cb = self._cleanups.pop()
            try:
                cb()
            except Exception as exc:  # noqa: BLE001
                self.cleanup_errors.append(f"cleanup callback failed: {exc}")

        # 2. Stop any active recordings tracked by this context
        while self._active_recordings:
            rec = self._active_recordings.pop()
            try:
                if rec.stop_result is None:
                    rec.stop()
                    if rec.session_dir is not None and rec.session_dir not in self.recordings:
                        self.recordings.append(rec.session_dir)
            except Exception as exc:  # noqa: BLE001
                self.cleanup_errors.append(f"recording stop failed: {exc}")

        while self._active_packet_recordings:
            prec = self._active_packet_recordings.pop()
            try:
                if prec.stop_result is None:
                    prec.stop()
                    if prec.session_dir is not None and prec.session_dir not in self.recordings:
                        self.recordings.append(prec.session_dir)
            except Exception as exc:  # noqa: BLE001
                self.cleanup_errors.append(f"packet recording stop failed: {exc}")

        # 3. Restore module states mutated through ctx helpers
        for mod_name, original_enabled in reversed(list(self._saved_module_states.items())):
            try:
                self.bridge.set_module_state(mod_name, enabled=original_enabled)
            except Exception as exc:  # noqa: BLE001
                self.cleanup_errors.append(f"restore module '{mod_name}' failed: {exc}")
        self._saved_module_states.clear()

        # 4. Restore module setting values mutated through ctx helpers
        for (mod_name, setting_name), original_val in reversed(list(self._saved_setting_values.items())):
            try:
                self.bridge.set_module_setting(mod_name, setting_name, original_val)
            except Exception as exc:  # noqa: BLE001
                self.cleanup_errors.append(f"restore setting '{mod_name}.{setting_name}' failed: {exc}")
        self._saved_setting_values.clear()

        # 5. Always release all virtual keyboard/mouse inputs
        try:
            self.bridge.release_all_inputs()
        except Exception as exc:  # noqa: BLE001
            self.cleanup_errors.append(f"release_all_inputs failed: {exc}")

        # 6. Optionally close any open screen
        if self.close_screen_on_exit:
            try:
                self.bridge.close_screen()
            except Exception as exc:  # noqa: BLE001
                self.cleanup_errors.append(f"close_screen failed: {exc}")

    def enable_module(self, name: str) -> dict[str, Any]:
        """Enable *name* and automatically restore its original state on test teardown."""
        detail = self.bridge.get_module(name)
        self._saved_module_states.setdefault(detail.name, detail.enabled)
        return self.bridge.enable_module(detail.name)

    def disable_module(self, name: str) -> dict[str, Any]:
        """Disable *name* and automatically restore its original state on test teardown."""
        detail = self.bridge.get_module(name)
        self._saved_module_states.setdefault(detail.name, detail.enabled)
        return self.bridge.disable_module(detail.name)

    def set_setting(self, module: str, setting: str, value: Any = None) -> dict[str, Any]:
        """Update a module setting and automatically restore its original value on test teardown."""
        detail = self.bridge.get_module(module)
        prior = detail.get_setting(setting)
        if prior is not None:
            key = (detail.name, prior.name)
            if key not in self._saved_setting_values:
                restorable, restore_payload = prior.to_restore_payload()
                if restorable:
                    self._saved_setting_values[key] = restore_payload
        return self.bridge.set_module_setting(detail.name, setting, value)

    def with_module(
        self,
        name: str,
        *,
        enabled: bool | None = None,
        settings: dict[str, Any] | None = None,
    ) -> contextlib.AbstractContextManager[ModuleDetail]:
        """Scoped temporary module/setting override (restored immediately on block exit)."""
        return self.bridge.temporary_module(name, enabled=enabled, settings=settings)

    # ------------------------------------------------------------------
    # Steps, notes, screenshots & recordings
    # ------------------------------------------------------------------

    def note(self, message: str) -> None:
        self.notes.append(str(message))

    @contextlib.contextmanager
    def step(self, name: str) -> Iterator[None]:
        start = time.monotonic()
        entry: dict[str, Any] = {"name": name, "status": "running"}
        self.steps.append(entry)
        try:
            yield
            entry["status"] = "ok"
        except Exception as exc:
            entry["status"] = "failed"
            entry["error"] = f"{type(exc).__name__}: {exc}"
            raise
        finally:
            entry["durationMs"] = int((time.monotonic() - start) * 1000)

    def _ensure_test_dir(self) -> Path:
        if self.test_dir is None:
            stamp = datetime.now().strftime("%Y%m%d_%H%M%S")
            self.test_dir = Path("build") / "gametest-artifacts" / f"{_safe_name(self.test_name)}_{stamp}"
        self.test_dir.mkdir(parents=True, exist_ok=True)
        return self.test_dir

    def screenshot(
        self,
        label: str,
        *,
        scale: float = 1.0,
        max_width: int = 1280,
        max_height: int = 0,
    ) -> Path:
        """Capture a screenshot into this test's artifact directory and return its path."""
        shot = self.bridge.take_screenshot(scale=scale, max_width=max_width, max_height=max_height)
        dest_dir = self._ensure_test_dir()
        filename = f"{len(self.screenshots) + 1:02d}_{_safe_name(label)}.png"
        saved = shot.save(dest_dir / filename)
        self.screenshots.append(saved)
        return saved

    @contextlib.contextmanager
    def record(
        self,
        label: str | None = None,
        options: RecordingOptions | None = None,
        **kwargs: Any,
    ) -> Iterator[ActiveRecording]:
        """Record a GameRecorder session inside this test and track its output directory."""
        session_label = _safe_name(f"{self.test_name}_{label}" if label else self.test_name)
        if "session_name" not in kwargs and (options is None or not options.session_name):
            kwargs["session_name"] = session_label
        if "output_dir" not in kwargs and (options is None or options.output_dir is None) and self.test_dir is not None:
            rec_dir = self._ensure_test_dir() / "recordings"
            rec_dir.mkdir(parents=True, exist_ok=True)
            kwargs["output_dir"] = str(rec_dir.resolve())

        active = self.bridge.recorder.record(options, **kwargs)
        self._active_recordings.append(active)
        try:
            with active as handle:
                yield handle
        finally:
            if active in self._active_recordings:
                self._active_recordings.remove(active)
            if active.session_dir is not None and active.session_dir not in self.recordings:
                self.recordings.append(active.session_dir)

    @contextlib.contextmanager
    def record_packets(
        self,
        label: str | None = None,
        options: PacketRecordingOptions | None = None,
        **kwargs: Any,
    ) -> Iterator[ActivePacketRecording]:
        """Record a selective PacketRecorder session inside this test and track its output directory."""
        session_label = _safe_name(f"{self.test_name}_{label}" if label else self.test_name)
        if "session_name" not in kwargs and (options is None or not options.session_name):
            kwargs["session_name"] = session_label
        if "output_dir" not in kwargs and (options is None or options.output_dir is None) and self.test_dir is not None:
            rec_dir = self._ensure_test_dir() / "packet_recordings"
            rec_dir.mkdir(parents=True, exist_ok=True)
            kwargs["output_dir"] = str(rec_dir.resolve())

        active = self.bridge.packet_recorder.record(options, **kwargs)
        self._active_packet_recordings.append(active)
        try:
            with active as handle:
                yield handle
        finally:
            if active in self._active_packet_recordings:
                self._active_packet_recordings.remove(active)
            if active.session_dir is not None and active.session_dir not in self.recordings:
                self.recordings.append(active.session_dir)

    def _capture_failure_diagnostics(self) -> None:
        if self.test_dir is None:
            return
        try:
            dest_dir = self._ensure_test_dir()
            try:
                state = self.bridge.get_game_state()
                (dest_dir / "failure_state.json").write_text(
                    json.dumps(state.raw, indent=2, ensure_ascii=False),
                    encoding="utf-8",
                )
            except Exception:  # noqa: BLE001
                pass
            try:
                shot = self.bridge.take_screenshot(max_width=1280)
                saved = shot.save(dest_dir / "failure.png")
                self.screenshots.append(saved)
            except Exception:  # noqa: BLE001
                pass
        except Exception:  # noqa: BLE001
            pass

    # ------------------------------------------------------------------
    # Assertions
    # ------------------------------------------------------------------

    def fail(self, message: str) -> None:
        raise GameTestAssertionError(message)

    def assert_true(self, condition: Any, message: str = "Expected condition to be truthy") -> None:
        if not condition:
            raise GameTestAssertionError(message)

    def assert_false(self, condition: Any, message: str = "Expected condition to be falsy") -> None:
        if condition:
            raise GameTestAssertionError(message)

    def assert_equal(self, actual: Any, expected: Any, message: str = "") -> None:
        if actual != expected:
            prefix = f"{message}: " if message else ""
            raise GameTestAssertionError(f"{prefix}expected {expected!r}, got {actual!r}")

    def assert_not_equal(self, actual: Any, unexpected: Any, message: str = "") -> None:
        if actual == unexpected:
            prefix = f"{message}: " if message else ""
            raise GameTestAssertionError(f"{prefix}did not expect {unexpected!r}")

    def assert_in(self, member: Any, container: Any, message: str = "") -> None:
        if member not in container:
            prefix = f"{message}: " if message else ""
            raise GameTestAssertionError(f"{prefix}{member!r} not found in {container!r}")

    def assert_in_world(self, message: str = "") -> GameState:
        state = self.bridge.get_game_state()
        if not state.in_world or state.player is None:
            prefix = f"{message}: " if message else ""
            raise GameTestAssertionError(
                f"{prefix}expected client to be in a world, but inWorld={state.in_world}, "
                f"screen={state.screen_class!r}"
            )
        return state

    def assert_screen(
        self,
        expected_name: str | None = None,
        *,
        has_screen: bool = True,
        message: str = "",
    ) -> ScreenInfo:
        info = self.bridge.get_screen_info()
        prefix = f"{message}: " if message else ""
        if not has_screen:
            if info.has_screen:
                raise GameTestAssertionError(
                    f"{prefix}expected no GUI screen, but '{info.screen_simple_name}' is open"
                )
            return info
        if not info.has_screen:
            raise GameTestAssertionError(f"{prefix}expected an open GUI screen, but none is open")
        if expected_name is not None:
            haystack = f"{info.screen_simple_name} {info.screen_class} {info.screen_title}".lower()
            if expected_name.lower() not in haystack:
                raise GameTestAssertionError(
                    f"{prefix}expected screen matching {expected_name!r}, "
                    f"got class={info.screen_simple_name!r}, title={info.screen_title!r}"
                )
        return info

    def assert_module_enabled(self, name: str, expected: bool = True, message: str = "") -> ModuleDetail:
        detail = self.bridge.get_module(name)
        if detail.enabled != expected:
            prefix = f"{message}: " if message else ""
            raise GameTestAssertionError(
                f"{prefix}expected module '{detail.name}' enabled={expected}, got {detail.enabled}"
            )
        return detail

    def assert_player_moved(
        self,
        origin_pos: tuple[float, float, float],
        min_distance: float = 0.1,
        *,
        horizontal_only: bool = False,
        message: str = "",
    ) -> float:
        state = self.assert_in_world(message=message)
        assert state.player is not None
        dist = state.player.distance_to(*origin_pos, horizontal_only=horizontal_only)
        if dist < min_distance:
            prefix = f"{message}: " if message else ""
            axis = "horizontal " if horizontal_only else ""
            raise GameTestAssertionError(
                f"{prefix}expected player to move >= {min_distance:.3f} blocks ({axis}from {origin_pos}), "
                f"actual distance={dist:.3f} (current pos={state.player.pos})"
            )
        return dist

    def assert_block(
        self,
        x: int,
        y: int,
        z: int,
        expected: str,
        *,
        message: str = "",
    ) -> dict[str, Any]:
        block = self.bridge.get_block(x, y, z)
        prefix = f"{message}: " if message else ""
        if block is None:
            raise GameTestAssertionError(f"{prefix}could not query block at ({x}, {y}, {z})")
        bid = str(block.get("id", ""))
        bstate = str(block.get("state", ""))
        target = expected.strip().lower()
        if not (bid.lower() == target or bid.lower().endswith(f":{target}") or target in bstate.lower()):
            raise GameTestAssertionError(
                f"{prefix}block at ({x}, {y}, {z}) expected {expected!r}, got id={bid!r}, state={bstate!r}"
            )
        return block

    def assert_has_item(self, item_id: str, *, min_count: int = 1, message: str = "") -> int:
        count = self.bridge.count_item(item_id)
        if count < min_count:
            prefix = f"{message}: " if message else ""
            raise GameTestAssertionError(
                f"{prefix}expected at least {min_count}x '{item_id}' in inventory, found {count}"
            )
        return count

    def assert_event_recorded(
        self,
        session: RecordingSession,
        event_type: str,
        *,
        min_count: int = 1,
        predicate: Callable[[dict[str, Any]], bool] | None = None,
        message: str = "",
    ) -> list[dict[str, Any]]:
        matches = [
            ev
            for ev in session.iter_events(event_type=event_type)
            if predicate is None or predicate(ev)
        ]
        if len(matches) < min_count:
            prefix = f"{message}: " if message else ""
            raise GameTestAssertionError(
                f"{prefix}expected at least {min_count} '{event_type}' event(s) in {session.session_id}, "
                f"found {len(matches)}"
            )
        return matches

    def assert_module_debug_event(
        self,
        session: RecordingSession,
        module_name: str,
        event_name: str | None = None,
        *,
        min_count: int = 1,
        predicate: Callable[[dict[str, Any]], bool] | None = None,
        message: str = "",
    ) -> list[dict[str, Any]]:
        matches = [
            ev
            for ev in session.iter_module_debug_events(module_name, event_name=event_name)
            if predicate is None or predicate(ev)
        ]
        if len(matches) < min_count:
            prefix = f"{message}: " if message else ""
            ev_label = f"{module_name}:{event_name}" if event_name else module_name
            raise GameTestAssertionError(
                f"{prefix}expected at least {min_count} module debug event(s) '{ev_label}' "
                f"in {session.session_id}, found {len(matches)}"
            )
        return matches

    def assert_packet_recorded(
        self,
        session: PacketRecordingSession,
        packet: str | None = None,
        *,
        direction: str | None = None,
        cancelled: bool | None = None,
        min_count: int = 1,
        predicate: Callable[[dict[str, Any]], bool] | None = None,
        message: str = "",
    ) -> list[dict[str, Any]]:
        matches = [
            pkt
            for pkt in session.iter_packets(direction=direction, packet=packet, cancelled=cancelled)
            if predicate is None or predicate(pkt)
        ]
        if len(matches) < min_count:
            prefix = f"{message}: " if message else ""
            desc = packet or "*"
            dir_desc = f" ({direction})" if direction else ""
            raise GameTestAssertionError(
                f"{prefix}expected at least {min_count} recorded packet(s) matching '{desc}'{dir_desc} "
                f"in {session.session_id}, found {len(matches)}"
            )
        return matches


@dataclass
class _RegisteredTest:
    name: str
    fn: Callable[[GameTestContext], Any]
    tags: tuple[str, ...] = ()
    record: bool = False
    record_options: RecordingOptions | None = None
    require_world: bool = False
    close_screen_before: bool = False
    close_screen_after: bool = False


class GameTestSuite:
    """Declarative suite and CLI runner for Epsilon DebugBridge GameTests."""

    def __init__(self, name: str = "gametest") -> None:
        self.name = name
        self._tests: list[_RegisteredTest] = []
        self._before_each: list[Callable[[GameTestContext], Any]] = []
        self._after_each: list[Callable[[GameTestContext], Any]] = []

    def before_each(self, fn: Callable[[GameTestContext], Any]) -> Callable[[GameTestContext], Any]:
        self._before_each.append(fn)
        return fn

    def after_each(self, fn: Callable[[GameTestContext], Any]) -> Callable[[GameTestContext], Any]:
        self._after_each.append(fn)
        return fn

    def test(
        self,
        name: str | None = None,
        *,
        tags: Sequence[str] = (),
        record: bool = False,
        record_options: RecordingOptions | None = None,
        require_world: bool = False,
        close_screen_before: bool = False,
        close_screen_after: bool = False,
    ) -> Callable[[Callable[[GameTestContext], Any]], Callable[[GameTestContext], Any]]:
        """Decorator registering a test function accepting ``(ctx: GameTestContext)``."""
        def _decorator(fn: Callable[[GameTestContext], Any]) -> Callable[[GameTestContext], Any]:
            test_name = name or fn.__name__
            self._tests.append(
                _RegisteredTest(
                    name=test_name,
                    fn=fn,
                    tags=tuple(t.lower() for t in tags),
                    record=record,
                    record_options=record_options,
                    require_world=require_world,
                    close_screen_before=close_screen_before,
                    close_screen_after=close_screen_after,
                )
            )
            return fn

        return _decorator

    def run(
        self,
        *,
        bridge: DebugBridge | None = None,
        host: str | None = None,
        port: int | None = None,
        filter_pattern: str | None = None,
        tags: Sequence[str] = (),
        artifacts_dir: str | Path | None = None,
        record_all: bool = False,
        fail_fast: bool = False,
        wait_ready: bool = True,
        ready_timeout: float = 30.0,
        capture_on_failure: bool = True,
    ) -> GameTestSuiteReport:
        """Execute all matching registered tests and return a :class:`GameTestSuiteReport`."""
        started_iso = datetime.now().isoformat(timespec="seconds")
        suite_start = time.monotonic()

        stamp = datetime.now().strftime("%Y%m%d_%H%M%S")
        resolved_artifacts = (
            Path(artifacts_dir)
            if artifacts_dir is not None
            else Path("build") / "gametest-artifacts" / f"{_safe_name(self.name)}_{stamp}"
        )
        resolved_artifacts.mkdir(parents=True, exist_ok=True)

        owns_bridge = bridge is None
        active_bridge = bridge or connect(
            host=host,
            port=port,
            wait_ready=wait_ready,
            ready_timeout=ready_timeout,
        )

        selected = self._select_tests(filter_pattern=filter_pattern, tags=tags)
        results: list[GameTestResult] = []
        try:
            for item in selected:
                res = self._run_one(
                    active_bridge,
                    item,
                    artifacts_dir=resolved_artifacts,
                    force_record=record_all,
                    capture_on_failure=capture_on_failure,
                )
                results.append(res)
                if fail_fast and not res.passed:
                    break
        finally:
            if owns_bridge:
                active_bridge.close()

        report = GameTestSuiteReport(
            suite_name=self.name,
            started_at=started_iso,
            duration_ms=int((time.monotonic() - suite_start) * 1000),
            results=results,
            artifacts_dir=resolved_artifacts,
        )
        report.save_json()
        return report

    def _select_tests(self, *, filter_pattern: str | None, tags: Sequence[str]) -> list[_RegisteredTest]:
        required_tags = {t.lower() for t in tags if t}
        selected: list[_RegisteredTest] = []
        for item in self._tests:
            if filter_pattern and filter_pattern.lower() not in item.name.lower():
                continue
            if required_tags and not required_tags.issubset(set(item.tags)):
                continue
            selected.append(item)
        return selected

    def _run_one(
        self,
        bridge: DebugBridge,
        item: _RegisteredTest,
        *,
        artifacts_dir: Path,
        force_record: bool,
        capture_on_failure: bool,
    ) -> GameTestResult:
        t0 = time.monotonic()
        ctx = GameTestContext(
            bridge=bridge,
            test_name=item.name,
            artifacts_dir=artifacts_dir,
            capture_on_failure=capture_on_failure,
            close_screen_on_exit=item.close_screen_after,
        )
        error_type: str | None = None
        error_message: str | None = None
        tb_text: str | None = None
        passed = True

        try:
            with ctx:
                if item.close_screen_before:
                    bridge.close_screen()
                if item.require_world:
                    ctx.assert_in_world(message=f"test '{item.name}' requires an active world")

                for hook in self._before_each:
                    hook(ctx)

                should_record = item.record or force_record
                if should_record:
                    with ctx.record("auto", options=item.record_options):
                        item.fn(ctx)
                else:
                    item.fn(ctx)

                for hook in self._after_each:
                    hook(ctx)
        except Exception as exc:  # noqa: BLE001
            passed = False
            error_type = type(exc).__name__
            error_message = str(exc)
            tb_text = traceback.format_exc()

        return GameTestResult(
            name=item.name,
            passed=passed,
            duration_ms=int((time.monotonic() - t0) * 1000),
            error_type=error_type,
            error_message=error_message,
            traceback_text=tb_text,
            steps=ctx.steps,
            notes=ctx.notes,
            screenshots=[str(p) for p in ctx.screenshots],
            recordings=[str(p) for p in ctx.recordings],
            artifacts_dir=str(ctx.test_dir) if ctx.test_dir and ctx.test_dir.exists() else None,
            cleanup_errors=ctx.cleanup_errors,
        )

    def run_cli(self, argv: Sequence[str] | None = None) -> int:
        """Parse standard CLI flags, run the suite, print summary, and exit with status code."""
        parser = argparse.ArgumentParser(description=f"Run Epsilon GameTest suite '{self.name}'.")
        parser.add_argument("--host", default=None, help="DebugBridge host (default: env or 127.0.0.1).")
        parser.add_argument("--port", type=int, default=None, help="DebugBridge port (default: env or 9650).")
        parser.add_argument("--filter", "-k", dest="filter_pattern", default=None, help="Substring filter on test name.")
        parser.add_argument("--tag", action="append", default=[], help="Filter by tag (repeatable).")
        parser.add_argument("--artifacts-dir", type=Path, default=None, help="Directory for screenshots, recordings, and report.json.")
        parser.add_argument("--record", action="store_true", help="Force GameRecorder recording for every test.")
        parser.add_argument("--fail-fast", action="store_true", help="Stop after the first failing test.")
        parser.add_argument("--no-wait-ready", action="store_true", help="Fail immediately if DebugBridge is not yet listening.")
        parser.add_argument("--ready-timeout", type=float, default=30.0, help="Seconds to wait for DebugBridge startup.")
        parser.add_argument("--json", action="store_true", help="Print JSON report to stdout instead of text summary.")
        args = parser.parse_args(list(argv) if argv is not None else None)

        report = self.run(
            host=args.host,
            port=args.port,
            filter_pattern=args.filter_pattern,
            tags=args.tag,
            artifacts_dir=args.artifacts_dir,
            record_all=args.record,
            fail_fast=args.fail_fast,
            wait_ready=not args.no_wait_ready,
            ready_timeout=args.ready_timeout,
        )
        if args.json:
            print(json.dumps(report.to_dict(), indent=2, ensure_ascii=False))
        else:
            print(report.format_summary())
        return 0 if report.ok else 1


def gametest(
    name: str | None = None,
    *,
    host: str | None = None,
    port: int | None = None,
    record: bool = False,
    record_options: RecordingOptions | None = None,
    require_world: bool = False,
    artifacts_dir: str | Path | None = None,
) -> Callable[[Callable[[GameTestContext], Any]], Callable[[], GameTestResult]]:
    """Lightweight decorator to turn a single function into a runnable one-off GameTest."""
    def _decorator(fn: Callable[[GameTestContext], Any]) -> Callable[[], GameTestResult]:
        suite = GameTestSuite(name or fn.__name__)
        suite.test(
            name=name or fn.__name__,
            record=record,
            record_options=record_options,
            require_world=require_world,
        )(fn)

        def _runner() -> GameTestResult:
            report = suite.run(host=host, port=port, artifacts_dir=artifacts_dir)
            return report.results[0]

        _runner.__name__ = fn.__name__
        _runner.__doc__ = fn.__doc__
        return _runner

    return _decorator


def main_exit(suite: GameTestSuite, argv: Sequence[str] | None = None) -> None:
    """Run *suite* via CLI and terminate the process with its exit code."""
    sys.exit(suite.run_cli(argv))
