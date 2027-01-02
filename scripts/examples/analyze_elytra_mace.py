#!/usr/bin/env python3
"""Elytra Mace 运动录制与分析示例（基于 scripts.debugbridge 与 GameRecorder）。

演示如何利用 Module 自定义 Debug 数据（`Module.collectDebugData` / `updateDebugData` / `emitDebugEvent`）
与 GameRecorder 时间轴对齐数据，离线或在线分析 Elytra Mace 的：
1. 爬升 -> 俯冲 -> 换装 -> 重锤/破盾连击周期（CLIMB / DIVE / FOLLOW_UP）
2. 俯冲运动学（最大高度、最大摔落距离、峰值下落速度、触发 vy > -0.5 摔落重置风险的刻数）
3. 转向角速度与跟踪误差（结合 `mace-improve` 关注的 Rotation Speed / 转向滞后分析）
4. 换装与攻击时序（`prepare_strike` 到 `strike_attack` / `strike_abort` 的实际延迟、`syncing` 中断统计）

用法示例::

    # 1. 在线连接正在运行的客户端，启用 Elytra Mace 录制 15 秒并输出分析报告
    python scripts/examples/analyze_elytra_mace.py --duration 15 --port 9650

    # 2. 在线对比不同 Rotation Speed（如 mace-improve 分支提供该设置）并同时录制区块
    python scripts/examples/analyze_elytra_mace.py --duration 20 --rotation-speed 90 --chunks

    # 3. 离线分析任意已落盘的 GameRecorder 会话（无需启动游戏）
    python scripts/examples/analyze_elytra_mace.py --session ~/.epsilon/recordings/rec_20270102_220000_elytra_mace

    # 4. 以 GameTestSuite 模式运行，自动断言并产出 report.json 与录制产物
    python scripts/examples/analyze_elytra_mace.py --gametest --duration 15
"""

from __future__ import annotations

import argparse
import json
import math
import sys
from dataclasses import asdict, dataclass, field
from pathlib import Path
from typing import Any

# 允许直接 `python scripts/examples/analyze_elytra_mace.py` 运行
REPO_ROOT = Path(__file__).resolve().parents[2]
if str(REPO_ROOT) not in sys.path:
    sys.path.insert(0, str(REPO_ROOT))

from scripts.debugbridge import (  # noqa: E402
    GameTestContext,
    GameTestSuite,
    RecordingOptions,
    RecordingSession,
    connect,
    default_recordings_dir,
)

MODULE_NAME = "Elytra Mace"
SMASH_FALL_THRESHOLD = 1.5
GLIDE_FALL_RESET_VY = -0.5


def _wrap_degrees(angle: float) -> float:
    return (angle + 180.0) % 360.0 - 180.0


def _percentile(values: list[float], ratio: float) -> float:
    if not values:
        return 0.0
    ordered = sorted(values)
    idx = min(len(ordered) - 1, max(0, int(math.ceil(len(ordered) * ratio)) - 1))
    return ordered[idx]


@dataclass
class StrikeCycleMetrics:
    """单次 俯冲 -> 换装 -> 攻击/中断 周期的运动与时序指标。"""

    cycle_index: int
    start_rel_ms: int
    end_rel_ms: int
    start_game_time: int | None
    end_game_time: int | None
    outcome: str = "incomplete"
    dive_ticks: int = 0
    follow_up_ticks: int = 0
    rocket_boosts: int = 0
    start_above: float | None = None
    max_fall_distance: float = 0.0
    peak_downward_vy: float = 0.0
    max_horizontal_speed: float = 0.0
    slow_descent_risk_ticks: int = 0
    swap_rel_ms: int | None = None
    swap_lead_ticks: int | None = None
    plan_hit_ticks: int | None = None
    latency_ticks: int | None = None
    needs_axe: bool = False
    swap_to_outcome_ticks: int | None = None
    hit_fall_distance: float | None = None
    hit_weapon: str | None = None
    syncing_abort: bool = False
    max_steer_error_deg: float = 0.0
    max_turn_rate_deg: float = 0.0


@dataclass
class ElytraMaceAnalysis:
    """整次录制会话的 Elytra Mace 运动与战斗汇总报告。"""

    session_id: str
    session_dir: str
    total_ticks: int
    debug_ticks: int
    stage_tick_counts: dict[str, int]
    rocket_boost_count: int
    prepare_strike_count: int
    strike_attack_count: int
    mace_hit_count: int
    axe_hit_count: int
    strike_abort_count: int
    syncing_abort_count: int
    max_above_target: float
    max_fall_distance: float
    peak_downward_vy: float
    slow_descent_risk_ticks: int
    avg_turn_rate_deg: float
    p95_turn_rate_deg: float
    max_turn_rate_deg: float
    avg_steer_error_deg: float
    p95_steer_error_deg: float
    max_steer_error_deg: float
    high_lag_ticks: int
    cycles: list[StrikeCycleMetrics] = field(default_factory=list)
    findings: list[str] = field(default_factory=list)

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)

    def format_text(self) -> str:
        lines = [
            f"=== Elytra Mace Motion Analysis: {self.session_id} ===",
            f"Session Dir: {self.session_dir}",
            f"Ticks: {self.total_ticks} total, {self.debug_ticks} with Elytra Mace debug data",
            f"Stage Distribution (ticks): {self.stage_tick_counts}",
            (
                f"Combat Events: rockets={self.rocket_boost_count}, swaps={self.prepare_strike_count}, "
                f"attacks={self.strike_attack_count} (mace={self.mace_hit_count}, axe={self.axe_hit_count}), "
                f"aborts={self.strike_abort_count} (syncing={self.syncing_abort_count})"
            ),
            (
                f"Kinematics: maxAbove={self.max_above_target:.2f}m, maxFall={self.max_fall_distance:.2f}m, "
                f"peakVy={self.peak_downward_vy:.3f} b/t, slowDescentRiskTicks={self.slow_descent_risk_ticks}"
            ),
            (
                f"Rotation: turnRate avg={self.avg_turn_rate_deg:.1f}°/t p95={self.p95_turn_rate_deg:.1f}°/t "
                f"max={self.max_turn_rate_deg:.1f}°/t | steerError avg={self.avg_steer_error_deg:.1f}° "
                f"p95={self.p95_steer_error_deg:.1f}° max={self.max_steer_error_deg:.1f}° "
                f"(lag>30° ticks={self.high_lag_ticks})"
            ),
        ]

        if self.cycles:
            lines.append(f"Strike Cycles ({len(self.cycles)}):")
            for c in self.cycles:
                swap_info = (
                    f"swapLead={c.swap_lead_ticks}, planHit={c.plan_hit_ticks}, "
                    f"swap->end={c.swap_to_outcome_ticks}t"
                    if c.swap_rel_ms is not None
                    else "no-swap"
                )
                lines.append(
                    f"  #{c.cycle_index} [{c.outcome}] dive={c.dive_ticks}t "
                    f"maxFall={c.max_fall_distance:.2f}m peakVy={c.peak_downward_vy:.2f} "
                    f"maxTurn={c.max_turn_rate_deg:.1f}°/t maxErr={c.max_steer_error_deg:.1f}° ({swap_info})"
                )

        if self.findings:
            lines.append("Diagnostics:")
            for item in self.findings:
                lines.append(f"  - {item}")
        else:
            lines.append("Diagnostics: No motion or timing anomalies detected.")
        return "\n".join(lines)


def analyze_elytra_mace_session(session: RecordingSession) -> ElytraMaceAnalysis:
    """分析一次 GameRecorder 会话中的 Elytra Mace 运动、转向与打击时序。"""
    ticks = session.load_ticks()
    debug_rows = session.load_module_debug(MODULE_NAME)
    debug_events = session.load_module_debug_events(MODULE_NAME)

    stage_counts: dict[str, int] = {}
    turn_rates: list[float] = []
    steer_errors: list[float] = []
    high_lag_ticks = 0
    max_above = 0.0
    max_fall = 0.0
    peak_downward_vy = 0.0
    total_slow_descent_ticks = 0

    prev_rot: tuple[float, float] | None = None
    cycles: list[StrikeCycleMetrics] = []
    active_cycle: StrikeCycleMetrics | None = None

    # 先按 relMs 排序事件，便于关联到周期
    sorted_events = sorted(debug_events, key=lambda e: (int(e.get("relMs", 0)), int(e.get("seq", 0))))
    ev_cursor = 0

    def _consume_events_up_to(limit_rel_ms: int | None) -> None:
        nonlocal ev_cursor, active_cycle
        while ev_cursor < len(sorted_events):
            ev = sorted_events[ev_cursor]
            ev_rel_ms = int(ev.get("relMs", 0))
            if limit_rel_ms is not None and ev_rel_ms > limit_rel_ms:
                break
            ev_cursor += 1
            ev_name = str(ev.get("event", ""))
            data = ev.get("data") if isinstance(ev.get("data"), dict) else {}
            ev_gt = ev.get("gameTime")

            if ev_name == "stage_change" and data.get("to") == "DIVE" and active_cycle is None:
                active_cycle = StrikeCycleMetrics(
                    cycle_index=len(cycles) + 1,
                    start_rel_ms=ev_rel_ms,
                    end_rel_ms=ev_rel_ms,
                    start_game_time=int(ev_gt) if ev_gt is not None else None,
                    end_game_time=int(ev_gt) if ev_gt is not None else None,
                    start_above=float(data["above"]) if data.get("above") is not None else None,
                )
            elif ev_name == "rocket_boost" and active_cycle is not None:
                active_cycle.rocket_boosts += 1
            elif ev_name == "prepare_strike":
                if active_cycle is None:
                    active_cycle = StrikeCycleMetrics(
                        cycle_index=len(cycles) + 1,
                        start_rel_ms=ev_rel_ms,
                        end_rel_ms=ev_rel_ms,
                        start_game_time=int(ev_gt) if ev_gt is not None else None,
                        end_game_time=int(ev_gt) if ev_gt is not None else None,
                    )
                active_cycle.swap_rel_ms = ev_rel_ms
                active_cycle.swap_lead_ticks = (
                    int(data["swapLeadTicks"]) if data.get("swapLeadTicks") is not None else None
                )
                active_cycle.plan_hit_ticks = (
                    int(data["planHitTicks"]) if data.get("planHitTicks") is not None else None
                )
                active_cycle.latency_ticks = (
                    int(data["latencyTicks"]) if data.get("latencyTicks") is not None else None
                )
                active_cycle.needs_axe = bool(data.get("needsAxe", False))
            elif ev_name == "strike_attack" and active_cycle is not None:
                weapon = str(data.get("weapon", "mace"))
                active_cycle.hit_weapon = weapon
                active_cycle.hit_fall_distance = (
                    float(data["fallDistance"]) if data.get("fallDistance") is not None else None
                )
                if data.get("elapsedTicks") is not None:
                    active_cycle.swap_to_outcome_ticks = int(data["elapsedTicks"])
                active_cycle.end_rel_ms = ev_rel_ms
                active_cycle.end_game_time = int(ev_gt) if ev_gt is not None else active_cycle.end_game_time
                if weapon == "mace":
                    active_cycle.outcome = (
                        "axe_follow_up_mace_hit" if active_cycle.needs_axe else "mace_hit"
                    )
                    cycles.append(active_cycle)
                    active_cycle = None
            elif ev_name == "strike_abort" and active_cycle is not None:
                active_cycle.syncing_abort = bool(data.get("syncing", False))
                if data.get("elapsedTicks") is not None:
                    active_cycle.swap_to_outcome_ticks = int(data["elapsedTicks"])
                active_cycle.outcome = (
                    "abort_syncing_near_ground" if active_cycle.syncing_abort else "abort_near_ground"
                )
                active_cycle.end_rel_ms = ev_rel_ms
                active_cycle.end_game_time = int(ev_gt) if ev_gt is not None else active_cycle.end_game_time
                cycles.append(active_cycle)
                active_cycle = None
            elif ev_name == "finish_strike" and active_cycle is not None:
                reason = str(data.get("reason", "finish"))
                if active_cycle.outcome == "incomplete":
                    active_cycle.outcome = reason
                active_cycle.end_rel_ms = ev_rel_ms
                active_cycle.end_game_time = int(ev_gt) if ev_gt is not None else active_cycle.end_game_time
                cycles.append(active_cycle)
                active_cycle = None

    for row in debug_rows:
        rel_ms = int(row.get("relMs", 0))
        _consume_events_up_to(rel_ms)

        dbg = row["debug"]
        self_data = row.get("self") if isinstance(row.get("self"), dict) else {}
        stage = str(dbg.get("stage", "UNKNOWN"))
        stage_counts[stage] = stage_counts.get(stage, 0) + 1

        # 如果录制中途才开始且已经处于 DIVE/FOLLOW_UP，补建周期
        if stage in ("DIVE", "FOLLOW_UP") and active_cycle is None:
            active_cycle = StrikeCycleMetrics(
                cycle_index=len(cycles) + 1,
                start_rel_ms=rel_ms,
                end_rel_ms=rel_ms,
                start_game_time=row.get("gameTime"),
                end_game_time=row.get("gameTime"),
            )

        fall_dist = float(dbg.get("fallDistance", self_data.get("fallDistance", 0.0)))
        vy = float(dbg.get("vy", self_data.get("vy", 0.0)))
        h_speed = float(dbg.get("horizontalSpeed", self_data.get("horizontalSpeed", 0.0)))
        fall_flying = bool(dbg.get("fallFlying", self_data.get("fallFlying", False)))
        target_info = dbg.get("target") if isinstance(dbg.get("target"), dict) else {}
        above = float(target_info["above"]) if target_info.get("above") is not None else None

        if above is not None and above > max_above:
            max_above = above
        if fall_dist > max_fall:
            max_fall = fall_dist
        if vy < peak_downward_vy:
            peak_downward_vy = vy

        # 计算每刻实际转向速度（优先使用 RotationManager 的 lastRotation）
        rot_obj = dbg.get("lastRotation") if isinstance(dbg.get("lastRotation"), dict) else None
        if rot_obj is not None and "yaw" in rot_obj and "pitch" in rot_obj:
            cur_rot = (float(rot_obj["yaw"]), float(rot_obj["pitch"]))
        elif "yaw" in self_data and "pitch" in self_data:
            cur_rot = (float(self_data["yaw"]), float(self_data["pitch"]))
        else:
            cur_rot = None

        step_deg = 0.0
        if cur_rot is not None and prev_rot is not None:
            dyaw = _wrap_degrees(cur_rot[0] - prev_rot[0])
            dpitch = cur_rot[1] - prev_rot[1]
            step_deg = math.hypot(dyaw, dpitch)
            turn_rates.append(step_deg)
        prev_rot = cur_rot

        steer_err = float(dbg["steerAngularError"]) if dbg.get("steerAngularError") is not None else None
        if steer_err is not None:
            steer_errors.append(steer_err)
            if steer_err > 30.0:
                high_lag_ticks += 1

        slow_descent = stage == "DIVE" and fall_flying and vy > GLIDE_FALL_RESET_VY and fall_dist > 1.0
        if slow_descent:
            total_slow_descent_ticks += 1

        if active_cycle is not None:
            active_cycle.end_rel_ms = rel_ms
            active_cycle.end_game_time = row.get("gameTime")
            if stage == "DIVE":
                active_cycle.dive_ticks += 1
            elif stage == "FOLLOW_UP":
                active_cycle.follow_up_ticks += 1
            if active_cycle.start_above is None and above is not None:
                active_cycle.start_above = above
            if fall_dist > active_cycle.max_fall_distance:
                active_cycle.max_fall_distance = fall_dist
            if vy < active_cycle.peak_downward_vy:
                active_cycle.peak_downward_vy = vy
            if h_speed > active_cycle.max_horizontal_speed:
                active_cycle.max_horizontal_speed = h_speed
            if slow_descent:
                active_cycle.slow_descent_risk_ticks += 1
            if step_deg > active_cycle.max_turn_rate_deg:
                active_cycle.max_turn_rate_deg = step_deg
            if steer_err is not None and steer_err > active_cycle.max_steer_error_deg:
                active_cycle.max_steer_error_deg = steer_err

    _consume_events_up_to(None)
    if active_cycle is not None:
        cycles.append(active_cycle)

    rocket_count = sum(1 for e in sorted_events if e.get("event") == "rocket_boost")
    swap_count = sum(1 for e in sorted_events if e.get("event") == "prepare_strike")
    attacks = [e for e in sorted_events if e.get("event") == "strike_attack"]
    mace_hits = sum(1 for e in attacks if (e.get("data") or {}).get("weapon") == "mace")
    axe_hits = sum(1 for e in attacks if (e.get("data") or {}).get("weapon") == "axe")
    aborts = [e for e in sorted_events if e.get("event") == "strike_abort"]
    syncing_aborts = sum(1 for e in aborts if (e.get("data") or {}).get("syncing"))

    avg_turn = sum(turn_rates) / len(turn_rates) if turn_rates else 0.0
    p95_turn = _percentile(turn_rates, 0.95)
    max_turn = max(turn_rates) if turn_rates else 0.0

    avg_err = sum(steer_errors) / len(steer_errors) if steer_errors else 0.0
    p95_err = _percentile(steer_errors, 0.95)
    max_err = max(steer_errors) if steer_errors else 0.0

    findings: list[str] = []
    if not debug_rows:
        findings.append("未在录制帧中发现 Elytra Mace 调试数据；请确认模块已开启且 recordModuleDebugData=true。")
    if syncing_aborts > 0:
        findings.append(
            f"检测到 {syncing_aborts} 次换装后滑翔同步超时中断（abort_syncing_near_ground），"
            "建议开启 Early Swap 或提高 swapLeadTicks / 排查服务端延迟。"
        )
    if total_slow_descent_ticks > 0:
        findings.append(
            f"俯冲滑翔期间有 {total_slow_descent_ticks} tick 出现 vy > -0.5 且 fallDistance > 1.0，"
            "可能触发原版摔落距离重置（检查俯冲角度、烟花推进或破盾拉平逻辑）。"
        )
    if high_lag_ticks > 0 and p95_err > 25.0:
        findings.append(
            f"转向跟踪误差偏高（p95={p95_err:.1f}°, lag>30° 共 {high_lag_ticks} tick），"
            "若设置了较低的 Rotation Speed，建议检查爬升转俯冲阶段或斧击拉平后的回转余量。"
        )
    low_fall_hits = [
        c for c in cycles if c.hit_weapon == "mace" and c.hit_fall_distance is not None and c.hit_fall_distance <= SMASH_FALL_THRESHOLD
    ]
    if low_fall_hits:
        findings.append(f"有 {len(low_fall_hits)} 次重锤攻击时 fallDistance <= 1.5，未满足重锤猛击阈值。")

    return ElytraMaceAnalysis(
        session_id=session.session_id,
        session_dir=str(session.session_dir),
        total_ticks=len(ticks),
        debug_ticks=len(debug_rows),
        stage_tick_counts=stage_counts,
        rocket_boost_count=rocket_count,
        prepare_strike_count=swap_count,
        strike_attack_count=len(attacks),
        mace_hit_count=mace_hits,
        axe_hit_count=axe_hits,
        strike_abort_count=len(aborts),
        syncing_abort_count=syncing_aborts,
        max_above_target=max_above,
        max_fall_distance=max_fall,
        peak_downward_vy=peak_downward_vy,
        slow_descent_risk_ticks=total_slow_descent_ticks,
        avg_turn_rate_deg=avg_turn,
        p95_turn_rate_deg=p95_turn,
        max_turn_rate_deg=max_turn,
        avg_steer_error_deg=avg_err,
        p95_steer_error_deg=p95_err,
        max_steer_error_deg=max_err,
        high_lag_ticks=high_lag_ticks,
        cycles=cycles,
        findings=findings,
    )


def _resolve_session_path(raw: str) -> RecordingSession:
    path = Path(raw).expanduser()
    if path.is_dir():
        return RecordingSession(path)
    candidate = default_recordings_dir() / raw
    if candidate.is_dir():
        return RecordingSession(candidate)
    raise FileNotFoundError(f"Recording session not found: {raw}")


def _build_override_settings(args: argparse.Namespace, available_setting_names: set[str]) -> dict[str, Any]:
    overrides: dict[str, Any] = {}
    if args.height is not None:
        overrides["Height"] = args.height
    if args.angle is not None:
        overrides["Angle"] = args.angle
    if args.early_swap is not None:
        overrides["Early Swap"] = args.early_swap
    if args.control is not None:
        overrides["Control"] = args.control
    if args.rotation_speed is not None:
        # 兼容 mace-improve 分支新增的 Rotation Speed 设置
        if "rotationspeed" in available_setting_names:
            overrides["Rotation Speed"] = args.rotation_speed
        else:
            print(
                "[warn] 当前客户端 Elytra Mace 未包含 'Rotation Speed' 设置（该选项在 mace-improve 分支提供），已跳过。",
                file=sys.stderr,
            )
    return overrides


def _record_and_analyze_live(args: argparse.Namespace) -> ElytraMaceAnalysis:
    with connect(host=args.host, port=args.port, wait_ready=True, ready_timeout=args.ready_timeout) as bridge:
        bridge.wait_for_world(timeout=args.ready_timeout)
        detail = bridge.get_module(MODULE_NAME)
        available = {s.name.replace(" ", "").lower() for s in detail.settings}
        overrides = _build_override_settings(args, available)

        rec_opts = RecordingOptions(
            session_name=args.session_name,
            duration_seconds=0.0,  # 由 Python 侧精确控制等待并在退出 with 时 stop
            sample_interval_ticks=1,
            record_local_player=True,
            record_inventory=True,
            record_remote_players=True,
            record_entities=True,
            record_operations=True,
            record_module_debug_data=True,
            record_chunks=args.chunks,
            chunk_radius=args.chunk_radius,
            compress=args.compress,
            output_dir=args.output_dir,
        )

        with bridge.temporary_module(MODULE_NAME, enabled=True, settings=overrides or None):
            with bridge.recorder.record(rec_opts) as rec:
                bridge.wait_ticks(max(1, int(args.duration * 20)))

        if rec.session is None:
            raise RuntimeError("Recording finished without producing a readable session directory.")
        return analyze_elytra_mace_session(rec.session)


def _run_as_gametest(args: argparse.Namespace) -> int:
    suite = GameTestSuite("elytra_mace_motion")

    @suite.test("elytra_mace_motion_and_telemetry", require_world=True)
    def test_elytra_mace(ctx: GameTestContext) -> None:
        detail = ctx.bridge.get_module(MODULE_NAME)
        available = {s.name.replace(" ", "").lower() for s in detail.settings}
        overrides = _build_override_settings(args, available)

        ctx.enable_module(MODULE_NAME)
        for k, v in overrides.items():
            ctx.set_setting(MODULE_NAME, k, v)

        with ctx.record(
            "elytra_mace",
            sample_interval_ticks=1,
            record_module_debug_data=True,
            record_operations=True,
            record_chunks=args.chunks,
            chunk_radius=args.chunk_radius,
            compress=args.compress,
        ) as rec:
            ctx.bridge.wait_ticks(max(1, int(args.duration * 20)))
            ctx.screenshot("end_of_run")

        ctx.assert_true(rec.session is not None, "Expected GameRecorder session to be created on disk")
        assert rec.session is not None
        analysis = analyze_elytra_mace_session(rec.session)
        ctx.note(analysis.format_text())

        # 保存结构化分析结果到测试产物目录
        if ctx.test_dir is not None:
            (ctx.test_dir / "elytra_mace_analysis.json").write_text(
                json.dumps(analysis.to_dict(), indent=2, ensure_ascii=False),
                encoding="utf-8",
            )

        ctx.assert_true(analysis.debug_ticks > 0, "Expected Elytra Mace to emit per-tick moduleDebug snapshots")
        if args.require_hit:
            ctx.assert_true(analysis.mace_hit_count > 0, "Expected at least one successful mace hit")
            ctx.assert_true(
                analysis.max_fall_distance > SMASH_FALL_THRESHOLD,
                f"Expected max fallDistance > {SMASH_FALL_THRESHOLD}, got {analysis.max_fall_distance:.2f}",
            )

    report = suite.run(
        host=args.host,
        port=args.port,
        artifacts_dir=args.artifacts_dir,
        wait_ready=True,
        ready_timeout=args.ready_timeout,
    )
    if args.json:
        print(json.dumps(report.to_dict(), indent=2, ensure_ascii=False))
    else:
        print(report.format_summary())
    return 0 if report.ok else 1


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="录制并分析 Elytra Mace 的飞行、转向与攻击运动数据。")
    parser.add_argument("--session", default=None, help="离线分析已有会话目录或 sessionId（不连接游戏）。")
    parser.add_argument("--host", default=None, help="DebugBridge 主机地址（默认 127.0.0.1）。")
    parser.add_argument("--port", type=int, default=None, help="DebugBridge 端口（默认 9650）。")
    parser.add_argument("--duration", type=float, default=15.0, help="在线录制时长（秒），默认 15。")
    parser.add_argument("--session-name", default="elytra_mace", help="录制会话名称标签。")
    parser.add_argument("--output-dir", default=None, help="自定义录制输出目录。")
    parser.add_argument("--chunks", action="store_true", help="同时录制周边区块体素快照。")
    parser.add_argument("--chunk-radius", type=int, default=3, help="区块录制半径（默认 3）。")
    parser.add_argument("--compress", action="store_true", help="使用 .jsonl.gz 压缩保存。")
    parser.add_argument("--height", type=float, default=None, help="临时覆盖 Elytra Mace 的 Height 设置。")
    parser.add_argument("--angle", type=float, default=None, help="临时覆盖 Elytra Mace 的 Angle 设置。")
    parser.add_argument("--rotation-speed", type=int, default=None, help="临时覆盖 Rotation Speed（如存在）。")
    parser.add_argument("--early-swap", action=argparse.BooleanOptionalAction, default=None, help="临时覆盖 Early Swap。")
    parser.add_argument("--control", action=argparse.BooleanOptionalAction, default=None, help="临时覆盖 Control。")
    parser.add_argument("--gametest", action="store_true", help="以 GameTestSuite 模式执行并输出测试报告。")
    parser.add_argument("--require-hit", action="store_true", help="GameTest 模式下强制断言至少命中一次重锤。")
    parser.add_argument("--artifacts-dir", type=Path, default=None, help="GameTest 产物输出目录。")
    parser.add_argument("--ready-timeout", type=float, default=30.0, help="等待 DebugBridge 就绪超时秒数。")
    parser.add_argument("--json", action="store_true", help="以 JSON 格式输出分析结果。")
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    if args.gametest:
        return _run_as_gametest(args)

    if args.session:
        session = _resolve_session_path(args.session)
        analysis = analyze_elytra_mace_session(session)
    else:
        analysis = _record_and_analyze_live(args)

    if args.json:
        print(json.dumps(analysis.to_dict(), indent=2, ensure_ascii=False))
    else:
        print(analysis.format_text())
    return 0


if __name__ == "__main__":
    sys.exit(main())
