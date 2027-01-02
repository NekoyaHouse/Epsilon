"""CLI quick probe: ``python -m scripts.debugbridge [--host ...] [--port ...]``."""

from __future__ import annotations

import argparse
import json
import sys

from .client import connect


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Inspect a running Epsilon DebugBridge instance.")
    parser.add_argument("--host", default=None, help="DebugBridge host (default: env or 127.0.0.1).")
    parser.add_argument("--port", type=int, default=None, help="DebugBridge port (default: env or 9650).")
    parser.add_argument("--wait", type=float, default=0.0, help="Seconds to wait for DebugBridge readiness.")
    parser.add_argument("--json", action="store_true", help="Output raw JSON.")
    args = parser.parse_args(argv)

    with connect(
        host=args.host,
        port=args.port,
        wait_ready=args.wait > 0.0,
        ready_timeout=max(args.wait, 1.0),
    ) as bridge:
        health = bridge.health()
        state = bridge.get_game_state()
        rec_status = bridge.recorder.status()
        payload = {
            "health": health.raw,
            "gameState": state.raw,
            "recorder": rec_status,
        }
        if args.json:
            print(json.dumps(payload, indent=2, ensure_ascii=False))
        else:
            print(f"DebugBridge: {health.name} v{health.epsilon_version} @ {health.mcp_endpoint} ({health.tool_count} tools)")
            print(f"World: in_world={state.in_world} dim={state.dimension} fps={state.fps} screen={state.screen_class or 'none'}")
            if state.player is not None:
                p = state.player
                print(f"Player: {p.name} pos=({p.x:.2f}, {p.y:.2f}, {p.z:.2f}) hp={p.health:.1f}/{p.max_health:.1f}")
            print(f"Enabled modules ({len(state.enabled_modules)}): {', '.join(state.enabled_modules) or '(none)'}")
            print(f"Recorder: recording={rec_status.get('recording', False)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
