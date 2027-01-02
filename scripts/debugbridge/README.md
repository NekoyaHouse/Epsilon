# Epsilon DebugBridge Python SDK (`scripts/debugbridge`)

零第三方依赖（纯 Python 3.10+ 标准库）的 DebugBridge 控制、录制与 GameTest 编写库，供 AI Agent 或开发者直接 `import` 并编写自动化游戏测试。

## 导入方式

在仓库根目录直接运行：

```python
from scripts.debugbridge import (
    DebugBridge,
    GameTestContext,
    GameTestSuite,
    RecordingOptions,
    RecordingSession,
    connect,
    main_exit,
)
```

或设置 `PYTHONPATH=scripts` 后：

```python
from debugbridge import connect, GameTestSuite
```

端点默认自动读取 `EPSILON_DEBUGBRIDGE_HOST` / `EPSILON_DEBUGBRIDGE_PORT`，缺省为 `127.0.0.1:9650`。

---

## 快速上手 1：编写 GameTest Suite（推荐）

```python
from scripts.debugbridge import GameTestContext, GameTestSuite, RecordingOptions, main_exit

suite = GameTestSuite("sprint_and_gui_smoke")


@suite.test("clickgui_open_and_close", close_screen_before=True, close_screen_after=True)
def test_clickgui(ctx: GameTestContext) -> None:
    with ctx.step("open clickgui"):
        ctx.bridge.open_screen("clickgui")
        ctx.bridge.wait_for_screen(has_screen=True, timeout=3.0)
        ctx.screenshot("clickgui_opened")

    with ctx.step("close clickgui"):
        ctx.bridge.close_screen()
        ctx.bridge.wait_for_screen(has_screen=False, timeout=3.0)


@suite.test(
    "sprint_movement_with_recording",
    require_world=True,
    record=True,
    record_options=RecordingOptions(record_chunks=True, chunk_radius=2, compress=True),
)
def test_sprint_movement(ctx: GameTestContext) -> None:
    start_pos = ctx.assert_in_world().player.pos

    # 通过 ctx 修改模块与设置，测试结束后无论成败均自动还原
    ctx.enable_module("Sprint")
    ctx.bridge.hold_key("w", ticks=20)
    ctx.bridge.wait_ticks(22)

    dist = ctx.assert_player_moved(start_pos, min_distance=2.0, horizontal_only=True)
    ctx.note(f"moved {dist:.2f} blocks")


if __name__ == "__main__":
    main_exit(suite)
```

运行测试（支持 `--host`、`--port`、`--filter`、`--tag`、`--record`、`--artifacts-dir`、`--fail-fast`、`--json`）：

```bash
python my_gametest.py --port 9650 --record
```

每个测试退出时，`GameTestContext` 会自动：
1. 按 LIFO 顺序执行 `ctx.add_cleanup(...)` 回调；
2. 停止尚未关闭的录制会话；
3. 还原通过 `ctx.enable_module` / `ctx.disable_module` / `ctx.set_setting` 修改过的模块开关与设置值；
4. 调用 `release_all_inputs()` 释放所有虚拟按住的键鼠；
5. 若测试失败，自动抓取 `failure.png` 与 `failure_state.json` 保存到测试产物目录，并生成 `report.json`。

---

## 快速上手 2：交互式控制与局部录制分析

```python
from scripts.debugbridge import connect

with connect(wait_ready=True) as bridge:
    bridge.wait_for_world()

    # 临时修改模块，退出 with 自动恢复原开关与设置
    with bridge.temporary_module("KillAura", enabled=True, settings={"Range": 4.2}):
        with bridge.recorder.record(
            session_name="combat_check",
            record_chunks=True,
            chunk_radius=2,
        ) as rec:
            bridge.look_at(10.5, 65.0, -3.5)
            with bridge.holding_keys("w"):
                bridge.wait_ticks(15)

        # 退出 with 后录制已自动 stop & 落盘，可直接读取分析
        session = rec.session
        assert session is not None
        print(session.summary())
        print("trajectory len:", len(session.extract_player_trajectory()))
        print("block at (10,63,-3):", session.get_block_at(10, 63, -3))
```

---

## 核心 API 速查

| 分类 | 常用方法 |
| --- | --- |
| **连接与协议** | `connect(host, port, wait_ready=True)`、`bridge.health()`、`bridge.wait_until_ready()`、`bridge.list_tools()`、`bridge.call_tool(name, **args)`、`bridge.read_resource_json(uri)` |
| **状态与视觉** | `get_game_state()`、`get_screen_info()`、`take_screenshot(max_width=1280)`、`get_inventory()`、`get_items()`、`find_item(id)`、`count_item(id)`、`get_players()`、`get_entities()`、`query_blocks()`、`get_block(x, y, z)` |
| **输入与视角** | `mouse_click(...)`、`mouse_move(...)`、`mouse_drag(...)`、`mouse_scroll(...)`、`click_widget(text)`、`key_input(...)`、`tap_key` / `hold_key` / `press_key` / `release_key`、`holding_keys(*keys)`、`type_text(...)`、`release_all_inputs()`、`set_look(yaw, pitch)`、`look_at(x, y, z)`、`select_hotbar_slot(slot)`、`open_screen(target)`、`close_screen()`、`send_chat` / `run_server_command` / `run_client_command` |
| **模块与配置** | `list_modules(...)`、`get_module(name)`、`get_module_debug_data(module=...)`、`enable_module` / `disable_module` / `toggle_module` / `set_module_state`、`set_setting(mod, setting, val)`、`get_setting(mod, setting)`、`temporary_module(name, enabled=..., settings=...)`、`manage_config(...)` |
| **录制与分析** | `bridge.recorder.record(...)`、`start` / `stop` / `status` / `snapshot_chunks` / `list_sessions` / `inspect_session` / `open_session`、`RecordingSession`（`load_ticks`、`load_events`、`load_chunks`、`load_module_debug`、`load_module_debug_events`、`extract_player_trajectory`、`get_block_at`、`decode_section`、`decode_section_3d`、`decode_section_numpy`） |
| **选择性抓包** | `bridge.packet_recorder.record(include_packets=[...], exclude_packets=[...])`、`start` / `stop` / `status` / `list_seen_types` / `list_sessions` / `inspect_session` / `open_session`、`PacketRecordingSession`（`load_packets`、`iter_packets`、`count_by_packet`） |
| **同步等待** | `wait_until(pred, timeout=10)`、`wait_ticks(n)`、`wait_for_world()`、`wait_for_screen(...)`、`wait_for_player_moved(...)` |
| **GameTest 断言** | `ctx.assert_in_world()`、`assert_screen(...)`、`assert_module_enabled(...)`、`assert_player_moved(...)`、`assert_block(...)`、`assert_has_item(...)`、`assert_event_recorded(...)`、`assert_module_debug_event(...)`、`assert_packet_recorded(...)`、`ctx.record_packets(...)`、`assert_true` / `assert_false` / `assert_equal` |

---

## 示例脚本

- [scripts/examples/analyze_elytra_mace.py](../examples/analyze_elytra_mace.py)：结合 `Elytra Mace` 模块自定义 Debug 数据与 `GameRecorder`，支持在线录制、离线分析或 `--gametest` 模式分析爬升/俯冲周期、转向角速度与跟踪误差、换装与攻击时序。
