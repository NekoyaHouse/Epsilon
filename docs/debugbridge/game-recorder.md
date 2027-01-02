# GameRecorder 本地数据录制与 AI 建模指南

`GameRecorder` 是内置于 `com.github.epsilon.debugbridge.recorder` 的本地全量游戏数据录制器。它能够在指定时间段内以高精度时间戳记录游戏中的状态帧、操作事件流和可选区块体素数据，直接用于行为克隆（Behavior Cloning）、PvP / 移动轨迹建模、强化学习离线数据集（Offline RL）与反作弊特征分析。

---

## 一、快速使用

### 方式 1：通过 MCP 工具启动（推荐给 Agent）

录制 60 秒对战数据，包含对手移动、动作、物品耐久与附魔，同时保存半径 3 区块的体素快照：

```json
{
  "name": "recorder_start",
  "arguments": {
    "sessionName": "pvp_duel_01",
    "durationSeconds": 60,
    "sampleIntervalTicks": 1,
    "recordLocalPlayer": true,
    "recordInventory": true,
    "recordRemotePlayers": true,
    "recordEntities": true,
    "recordOperations": true,
    "recordChunks": true,
    "chunkRadius": 3,
    "recordBlockChanges": true,
    "compress": true
  }
}
```

录制过程中可随时查看状态或提前结束：

- `recorder_status`：查看已录时长、剩余时长、帧数/事件数/区块数。
- `recorder_snapshot_chunks`：手动追加一次当前时间戳的区块快照。
- `recorder_stop`：停止、刷新后台写盘队列并生成完整的 `manifest.json`。
- `recorder_list_sessions` / `recorder_inspect_session`：列出并抽样检查已落盘的数据集。

### 方式 2：通过游戏内命令启动

```text
.record start 60 true     # 录制 60 秒，同时保存周边区块数据
.record status            # 查看录制计数
.record chunks 4          # 手动抓拍半径 4 区块快照
.record stop              # 手动结束并保存
.record list              # 查看最近录制列表
```

---

## 二、录制配置参数（`RecordingOptions`）

| 参数 | 类型 | 默认值 | 说明 |
| --- | --- | --- | --- |
| `sessionName` | string | `null` | 自定义会话标签，会附加到目录名末尾 |
| `durationSeconds` | number | `0.0` | 定时录制秒数（`0` 表示持续录制直至手动停止） |
| `maxTicks` | integer | `0` | 最大采样帧数（`0` 表示不限制） |
| `sampleIntervalTicks` | integer | `1` | 采样间隔（单位：Tick；`1` = 完整 20Hz） |
| `recordLocalPlayer` | boolean | `true` | 是否记录本机玩家运动、输入、生命、准星目标 |
| `recordInventory` | boolean | `true` | 是否在每帧记录本机完整 36 格物品栏 + 装备栏（含耐久与附魔） |
| `recordRemotePlayers` | boolean | `true` | 是否记录对方/其他玩家的运动轨迹、动作标志与装备（含耐久与附魔） |
| `playerRadius` | number | `128.0` | 录制其他玩家的最大距离（格，`0` 表示不限距离） |
| `targetPlayers` | string[] | `[]` | 可选玩家名白名单（为空时录制范围内全部玩家） |
| `recordEntities` | boolean | `true` | 是否记录周围非玩家实体（抛射物、水晶、掉落物、生物等） |
| `entityRadius` | number | `48.0` | 实体录制半径（格） |
| `recordOperations` | boolean | `true` | 是否记录高精度操作与战斗事件流（发包/收包/状态跃迁） |
| `recordRawInputs` | boolean | `false` | 是否额外记录底层键盘与鼠标原始按下/松开事件 |
| `recordChunks` | boolean | `false` | **是否启用区块体素数据保存**（Palette + RLE） |
| `chunkRadius` | integer | `3` | 围绕本机玩家的区块快照半径（`0..12`） |
| `chunkIncludeBlockProperties` | boolean | `true` | 区块与方块变更是否保留完整 BlockState 属性（`false` 时仅保存方块 ID） |
| `recordBlockChanges` | boolean | `true` | 是否将实时方块变更包写入 `events.jsonl` |
| `recordActiveModules` | boolean | `true` | 是否在每帧记录当前启用的 Epsilon 模块列表 |
| `recordModuleDebugData` | boolean | `true` | 是否采集模块自定义调试快照（写入每帧 `moduleDebug`）与离散事件（写入 `events.jsonl` 的 `module_debug`） |
| `compress` | boolean | `false` | 是否输出 Gzip 压缩格式（`.jsonl.gz`） |
| `outputDir` | string | `~/.epsilon/recordings` | 自定义输出根目录 |

---

## 三、落盘目录与文件结构

每次录制会在输出目录下生成一个独立且自包含的会话目录：

```text
~/.epsilon/recordings/rec_20270102_213000_pvp_duel_01/
├── manifest.json          # 会话元数据、Schema 版本、配置参数、统计与文件索引
├── ticks.jsonl(.gz)       # 按客户端 Tick 对齐的状态帧序列（每行一个 JSON 对象）
├── events.jsonl(.gz)      # 异步高精度操作、战斗与方块变更事件流
└── chunks.jsonl(.gz)      # （当 recordChunks=true）增量去重的区块体素快照
```

### 时间戳对齐机制

`ticks.jsonl`、`events.jsonl` 与 `chunks.jsonl` 的每一条记录都包含统一时间轴字段：

| 字段 | 说明 |
| --- | --- |
| `epochMs` | UTC 毫秒级墙钟时间戳（`System.currentTimeMillis()`） |
| `relMs` | 相对录制开始的毫秒偏移量 |
| `relNano` | 单调时钟纳秒偏移量（`System.nanoTime()`，不受系统校时影响，用于精确排序与微秒级间隔计算） |
| `gameTime` | 当前世界 `Level.getGameTime()`（逻辑游戏刻） |
| `clockTime` | 当前维度默认时钟刻（`Level.getDefaultClockTime()`） |

---

## 四、数据 Schema 详解

### 1. 物品结构（`ItemStack` 序列化）

本机背包、装备栏、对方玩家装备以及掉落物统一使用相同格式：

```json
{
  "slot": 0,
  "id": "minecraft:netherite_sword",
  "count": 1,
  "displayName": "Netherite Sword",
  "damageable": true,
  "damage": 124,
  "maxDamage": 2031,
  "remainingDurability": 1907,
  "durabilityRatio": 0.9389463318562285,
  "enchantments": [
    { "id": "minecraft:sharpness", "level": 5 },
    { "id": "minecraft:knockback", "level": 2 },
    { "id": "minecraft:unbreaking", "level": 3 }
  ]
}
```

- 附魔书会自动读取 `DataComponents.STORED_ENCHANTMENTS`。
- 若物品带有不可破坏标签、食物属性或药水内容，会额外附带 `unbreakable`、`isFood`、`potion`、`potionEffects`。

### 2. 状态帧（`ticks.jsonl` 每行结构）

```json
{
  "seq": 42,
  "epochMs": 1798896602100,
  "relMs": 2100,
  "relNano": 2100482900,
  "gameTime": 182450,
  "clockTime": 6420,
  "self": {
    "entityId": 101,
    "uuid": "...",
    "name": "LocalPlayer",
    "x": 12.45, "y": 64.0, "z": -8.21,
    "xo": 12.18, "yo": 64.0, "zo": -8.21,
    "dx": 0.27, "dy": 0.0, "dz": 0.0,
    "vx": 0.26, "vy": -0.0784, "vz": 0.0,
    "speed": 0.27, "horizontalSpeed": 0.27,
    "yaw": -90.5, "pitch": 12.3, "headYaw": -90.5, "bodyYaw": -89.0,
    "onGround": true, "horizontalCollision": false, "verticalCollision": true,
    "fallDistance": 0.0, "pose": "STANDING",
    "sprinting": true, "crouching": false, "swimming": false, "fallFlying": false,
    "inWater": false, "inLava": false, "onClimbable": false,
    "health": 20.0, "maxHealth": 20.0, "absorption": 0.0, "armor": 20,
    "food": 20, "saturation": 5.0, "airSupply": 300,
    "hurtTime": 0, "deathTime": 0, "attackCooldown": 1.0,
    "swinging": false, "swingProgress": 0.0,
    "isUsingItem": false, "isBlocking": false,
    "attackKeyDown": false, "useKeyDown": false,
    "input": {
      "forward": true, "backward": false, "left": false, "right": false,
      "jump": false, "shift": false, "sprint": true, "moveX": 0.0, "moveY": 1.0
    },
    "effects": [],
    "equipment": { "mainHand": { "...": "..." }, "head": { "...": "..." } },
    "inventory": { "selectedSlot": 0, "equipment": {}, "items": [] }
  },
  "crosshairTarget": {
    "type": "ENTITY",
    "entityId": 205,
    "entityType": "minecraft:player",
    "entityName": "Opponent"
  },
  "players": [
    {
      "entityId": 205,
      "uuid": "...",
      "name": "Opponent",
      "ping": 38,
      "gameMode": "SURVIVAL",
      "distance": 3.42, "relX": 3.1, "relY": 0.0, "relZ": -1.45,
      "x": 15.55, "y": 64.0, "z": -9.66,
      "xo": 15.72, "yo": 64.0, "zo": -9.50,
      "dx": -0.17, "dy": 0.0, "dz": -0.16,
      "vx": -0.17, "vy": 0.0, "vz": -0.16,
      "speed": 0.233, "horizontalSpeed": 0.233,
      "yaw": 115.0, "pitch": 8.4, "headYaw": 115.0, "bodyYaw": 110.2,
      "onGround": true, "fallDistance": 0.0, "pose": "STANDING",
      "sprinting": true, "crouching": false, "swimming": false, "fallFlying": false,
      "health": 18.0, "maxHealth": 20.0, "absorption": 4.0, "armor": 20,
      "hurtTime": 6, "deathTime": 0,
      "swinging": true, "swingProgress": 0.33,
      "isUsingItem": false, "isBlocking": false,
      "effects": [{ "id": "minecraft:speed", "amplifier": 1, "duration": 2400 }],
      "equipment": { "mainHand": { "...": "..." }, "offHand": { "...": "..." } }
    }
  ],
  "entities": [],
  "activeModules": ["Sprint"]
}
```

### 3. 操作与战斗事件流（`events.jsonl`）

| `type` | `actor` | 触发来源与关键字段 |
| --- | --- | --- |
| `self_attack` | `self` | `ServerboundAttackPacket`：`targetEntityId` |
| `self_interact_entity` | `self` | `ServerboundInteractPacket`：`targetEntityId`、`hand`、`usingSecondaryAction`、`locX/Y/Z` |
| `self_use_item` | `self` | `ServerboundUseItemPacket`：`hand`、`yaw`、`pitch` |
| `self_use_item_on` | `self` | `ServerboundUseItemOnPacket`：`hand`、`blockX/Y/Z`、`direction`、`hitX/Y/Z` |
| `self_player_action` | `self` | `ServerboundPlayerActionPacket`：`action`（挖掘/丢弃/换副手/结束使用等）、`blockX/Y/Z`、`direction` |
| `self_swing` | `self` | `SwingHandEvent`：本机挥手动作 |
| `self_hotbar_change` | `self` | `ServerboundSetCarriedItemPacket`：`slot` |
| `self_input_packet` | `self` | `ServerboundPlayerInputPacket`：`forward/backward/left/right/jump/shift/sprint` |
| `entity_animate` | `remote` | `ClientboundAnimatePacket`：`entityId`、`action`（挥手、暴击等） |
| `entity_swing` | `remote` | `ClientboundSwingAnimationPacket`：`entityId`、`hand` |
| `entity_equipment_change` | `remote` | `ClientboundSetEquipmentPacket`：`entityId`、`slots[]`（含耐久与附魔） |
| `entity_damage` | `world` | `ClientboundDamageEventPacket`：`victimEntityId`、`causeEntityId`、`directEntityId`、`damageType` |
| `entity_event` | `world` | `ClientboundEntityEventPacket`：关键战斗事件（受击、死亡、食用完成、盾牌格挡/破盾、图腾 35 等） |
| `totem_pop` / `player_death` | `world` | `TotemPopEvent`：`entityId`、`uuid`、`playerName`、`popCount` |
| `remote_track_enter` / `leave` | `remote` | 对方玩家进入/离开录制追踪范围 |
| `remote_use_item_start` / `stop` | `remote` | 对方玩家开始/结束使用物品（吃金苹果、拉弓、喝药等）及物品详情 |
| `remote_shield_raise` / `lower` | `remote` | 对方玩家举盾/收盾状态跃迁 |
| `remote_mainhand_change` | `remote` | 对方玩家主手切换物品（含前后物品与耐久附魔） |
| `remote_elytra_start` / `stop` | `remote` | 对方玩家开始/停止鞘翅滑翔 |
| `block_update` / `section_blocks_update` | `world` | 实时方块变化坐标与新 BlockState，用于与 `chunks.jsonl` 叠加还原任意时刻世界 |
| `module_debug` | `module` | 模块调用 `emitDebugEvent` 上报的自定义决策事件：`module`、`event`、`data`（例如 `Elytra Mace` 的 `stage_change` / `prepare_strike` / `strike_attack` / `strike_abort` / `rocket_boost`） |
| `raw_key` / `raw_mouse` | `input` | （仅当 `recordRawInputs=true`）原始按键/鼠标事件 |

### 4. 区块体素数据格式（`chunks.jsonl`）

当 `recordChunks = true` 时，录制器会对本机玩家周围 `(2 * chunkRadius + 1)²` 个区块做**增量去重快照**（首次进入半径、收到服务端重传包 `ClientboundLevelChunkWithLightPacket` 或手动调用 `recorder_snapshot_chunks` 时写入）。

每个非纯空气的 16×16×16 `LevelChunkSection` 采用 **Palette + RLE（游程编码）** 压缩存储：

```json
{
  "epochMs": 1798896600120,
  "relMs": 120,
  "gameTime": 182408,
  "reason": "initial",
  "chunkX": 0,
  "chunkZ": -1,
  "minY": -64,
  "height": 384,
  "minSectionY": -4,
  "sectionsCount": 24,
  "nonEmptySections": 5,
  "order": "yzx",
  "sections": [
    {
      "sectionY": 4,
      "palette": ["minecraft:grass_block[snowy=false]", "minecraft:air"],
      "rle": [[0, 256], [1, 3840]]
    }
  ]
}
```

- 索引顺序为 `yzx`：`index = (y << 8) | (z << 4) | x`，其中 `x, y, z ∈ [0, 15]`，总长度恒为 `4096`。
- 世界坐标换算：`worldX = chunkX * 16 + x`、`worldY = sectionY * 16 + y`、`worldZ = chunkZ * 16 + z`。

---

## 五、Python 数据加载与区块解码示例

以下脚本可直接读取一次录制会话，构建对手轨迹表并无损解码区块为 3D NumPy 数组：

```python
import gzip
import json
from pathlib import Path
import numpy as np


def open_jsonl(path: Path):
    opener = gzip.open if path.suffix == ".gz" else open
    with opener(path, "rt", encoding="utf-8") as f:
        for line in f:
            if line.strip():
                yield json.loads(line)


def decode_section_to_3d(section: dict) -> tuple[list[str], np.ndarray]:
    """将 Palette+RLE Section 无损解码为形状 (16, 16, 16) [y, z, x] 的调色板索引张量。"""
    palette = section["palette"]
    flat = np.empty(4096, dtype=np.int32)
    cursor = 0
    for palette_idx, run_len in section["rle"]:
        flat[cursor : cursor + run_len] = palette_idx
        cursor += run_len
    assert cursor == 4096, f"Unexpected section length: {cursor}"
    return palette, flat.reshape((16, 16, 16))  # [y, z, x]


def load_session(session_dir: str | Path):
    root = Path(session_dir)
    manifest = json.loads((root / "manifest.json").read_text(encoding="utf-8"))
    files = manifest["files"]

    ticks = list(open_jsonl(root / files["ticks"]))
    events = list(open_jsonl(root / files["events"]))
    chunks = list(open_jsonl(root / files["chunks"])) if "chunks" in files else []

    print(
        f"Session {manifest['sessionId']}: "
        f"{len(ticks)} ticks, {len(events)} events, {len(chunks)} chunk snapshots"
    )

    # 提取对方玩家时间序列特征示例
    opponent_frames = []
    for frame in ticks:
        for p in frame.get("players", []):
            main_hand = p.get("equipment", {}).get("mainHand", {})
            opponent_frames.append({
                "relMs": frame["relMs"],
                "gameTime": frame["gameTime"],
                "name": p["name"],
                "pos": (p["x"], p["y"], p["z"]),
                "vel": (p["dx"], p["dy"], p["dz"]),
                "rot": (p["yaw"], p["pitch"]),
                "sprinting": p["sprinting"],
                "swinging": p["swinging"],
                "usingItem": p["isUsingItem"],
                "mainHandId": main_hand.get("id"),
                "mainHandDurability": main_hand.get("durabilityRatio"),
                "mainHandEnchants": main_hand.get("enchantments", []),
            })

    return manifest, ticks, events, chunks, opponent_frames
```

---

## 六、性能与存储建议

- **高频战斗轨迹录制（仅玩家与操作）**：保持 `sampleIntervalTicks = 1`（20Hz）、`recordChunks = false`、`compress = true`，每分钟体积通常仅数 MB。
- **需要 3D 地形上下文（搭路、晶体 PvP、地形寻路）**：设置 `recordChunks = true`、`chunkRadius = 2..4`、`compress = true`；如无需方块朝向/含水等细节状态，可设 `chunkIncludeBlockProperties = false` 进一步降低调色板维度与体积。
- **长时段自动分段**：在外部 Agent 中循环调用 `recorder_start(durationSeconds=300)` 即可按每 5 分钟切分为独立会话目录，便于并行训练与清洗。
