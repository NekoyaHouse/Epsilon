# MCP 工具与资源参考手册

DebugBridge 通过标准 MCP 协议暴露 **36 个工具（Tools）** 和 **7 个只读资源（Resources）**，涵盖画面截图、状态查询、自由键鼠控制、Epsilon 模块/设置与自定义 Debug 数据操作、本地 GameRecorder 以及选择性 PacketRecorder 控制。

---

## 一、状态检查与视觉工具（7 个）

### 1. `get_game_state`

读取当前客户端与世界实时状态。

- **参数**：无
- **返回字段**：
  - `timestampMs`、`epsilonVersion`、`fps`、`paused`、`inWorld`、`windowActive`、`mouseGrabbed`
  - `screenClass`、`screenTitle`、`guiScaledWidth`、`guiScaledHeight`、`framebufferWidth`、`framebufferHeight`、`guiScale`
  - `singleplayer`、`serverAddress`、`serverName`、`accountName`
  - 世界内附加：`dimension`、`gameTime`、`clockTime`、`loadedChunks`、`playerCount`、`player`（本机玩家完整运动学与生命状态）、`crosshairTarget`（准星命中方块或实体）、`enabledModules`

### 2. `get_screen_info`

检查当前打开的 GUI 界面尺寸、光标位置和所有原版 `AbstractWidget` 控件边界，便于 Agent 直接定位按钮点击。

- **参数**：无
- **返回字段**：
  - `hasScreen`、`screenClass`、`screenSimpleName`、`screenTitle`
  - `guiScaledWidth` / `guiScaledHeight`、`screenWidth` / `screenHeight`、`framebufferWidth` / `framebufferHeight`、`guiScale`
  - `mouseGuiX`、`mouseGuiY`、`windowActive`、`mouseGrabbed`
  - `widgets[]`：`type`、`message`、`x`、`y`、`width`、`height`、`centerX`、`centerY`、`active`、`visible`

### 3. `take_screenshot`

抓取当前 Minecraft 主帧缓冲的实时 PNG 截图，以标准 MCP `image` 内容块（`mimeType: "image/png"`，Base64 编码）直接返回给支持视觉的 Agent，同时附带元数据 JSON。

| 参数 | 类型 | 必填 | 默认值 | 说明 |
| --- | --- | --- | --- | --- |
| `scale` | number | 否 | `1.0` | 等比缩放系数，范围 `(0.1, 1.0]` |
| `maxWidth` | integer | 否 | `0` | 最大输出宽度（像素），`0` 表示不限制 |
| `maxHeight` | integer | 否 | `0` | 最大输出高度（像素），`0` 表示不限制 |
| `save` | boolean | 否 | `false` | 是否同时保存 PNG 到磁盘 |
| `savePath` | string | 否 | - | 自定义保存路径（绝对路径，或相对于 `~/.epsilon/debugbridge/screenshots`） |

> 提示：搭配 `mouse_click` 的 `coordSpace: "pixel"` 时，若未缩放（`scale = 1.0`），截图中的像素坐标 `(px, py)` 可直接传入 `mouse_click` 进行点击；若缩放了截图，建议使用 `coordSpace: "normalized"`（`x = px / shot.width`, `y = py / shot.height`）。

### 4. `get_inventory`

读取本机玩家完整物品栏（0..35 槽）、装备栏（主手/副手/头/胸/腿/脚）、选中快捷栏槽位及当前打开容器的全部物品，包含 **物品 ID、数量、耐久（`damage` / `maxDamage` / `remainingDurability` / `durabilityRatio` / `unbreakable`）、附魔列表（含附魔书 `STORED_ENCHANTMENTS`）、食物与药水效果**。

| 参数 | 类型 | 必填 | 默认值 | 说明 |
| --- | --- | --- | --- | --- |
| `includeOpenContainer` | boolean | 否 | `true` | 是否同时返回当前打开容器（箱子、背包工作台等）的槽位与鼠标抓取物品 |

### 5. `get_players`

列出当前世界中可见的其他玩家（可选包含自身），返回相对位置、距离、运动速度、朝向、姿态/动作标志、生命值、药水效果、延迟、游戏模式以及完整装备（含耐久与附魔）。

| 参数 | 类型 | 必填 | 默认值 | 说明 |
| --- | --- | --- | --- | --- |
| `radius` | number | 否 | `256.0` | 检索半径（格），`0` 表示不限制 |
| `includeSelf` | boolean | 否 | `false` | 是否包含本机玩家 |

### 6. `get_entities`

列出附近的非自身实体（怪物、抛射物、末影水晶、掉落物等），按距离由近到远排序。

| 参数 | 类型 | 必填 | 默认值 | 说明 |
| --- | --- | --- | --- | --- |
| `radius` | number | 否 | `64.0` | 检索半径（格） |
| `limit` | integer | 否 | `100` | 返回数量上限（`1..500`） |
| `typeFilter` | string | 否 | - | 实体类型 ID 子串过滤（如 `"arrow"`、`"crystal"`、`"zombie"`） |

### 7. `query_blocks`

查询指定坐标（默认本机玩家位置）周围立方体范围内的方块 ID 及完整 BlockState 属性。

| 参数 | 类型 | 必填 | 默认值 | 说明 |
| --- | --- | --- | --- | --- |
| `x` / `y` / `z` | integer | 否 | 玩家位置 | 中心方块坐标 |
| `radius` | integer | 否 | `2` | 立方体半边长（`0..8`） |
| `includeAir` | boolean | 否 | `false` | 是否包含空气方块 |

---

## 二、游戏与界面输入控制工具（11 个）

### 坐标系说明（`coordSpace`）

所有接收 `(x, y)` 的鼠标工具统一支持 4 种坐标系：

| `coordSpace` | 含义 | 适用场景 |
| --- | --- | --- |
| `gui`（默认） | Minecraft GUI 逻辑坐标（`0..guiScaledWidth`, `0..guiScaledHeight`） | 配合 `get_screen_info` 返回的控件 `centerX` / `centerY` |
| `pixel` | 帧缓冲 / 原始截图物理像素坐标（`0..framebufferWidth`, `0..framebufferHeight`） | 直接按原尺寸截图中的像素坐标点击 |
| `screen` | 窗口坐标（`0..screenWidth`, `0..screenHeight`） | 窗口级绝对坐标 |
| `normalized` | 归一化比例坐标（`0.0..1.0`） | **视觉 Agent 推荐**：不受截图缩放和 HiDPI/GUI Scale 影响 |

### 鼠标按键映射（Minecraft 26.4.1 / SDL3）

支持语义名称或 SDL 编号：`left` (`1`)、`middle` (`2`)、`right` (`3`)、`mouse4` (`4`)、`mouse5` (`5`)、`mouse6..mouse8` (`6..8`)。

### 8. `mouse_click`

在 GUI 界面或游戏世界中执行鼠标点击、按下、松开或双击。即使 Minecraft 窗口处于后台失焦状态，也可以正常点击 GUI 界面与触发世界内攻击/使用动作。

| 参数 | 类型 | 必填 | 默认值 | 说明 |
| --- | --- | --- | --- | --- |
| `button` | string | 否 | `"left"` | `left` / `right` / `middle` / `mouse4..mouse8` 或 `1..8` |
| `action` | string | 否 | `"click"` | `click` / `press` / `release` / `double_click` |
| `x` / `y` | number | 否 | 当前光标 | 目标坐标（传入时先移动再点击） |
| `coordSpace` | string | 否 | `"gui"` | `gui` / `pixel` / `screen` / `normalized` |
| `modifiers` | integer | 否 | `0` | SDL 修饰键位掩码 |
| `holdTicks` | integer | 否 | `1` | 按住持续的客户端 Tick 数（`press` 时 `0` 表示一直按住直到显式 `release`） |
| `doubleClick` | boolean | 否 | `false` | GUI 界面中是否标记为双击 |

### 9. `mouse_move`

移动虚拟光标到指定位置并触发当前界面 `mouseMoved`。

| 参数 | 类型 | 必填 | 默认值 | 说明 |
| --- | --- | --- | --- | --- |
| `x` / `y` | number | 是 | - | 目标坐标 |
| `coordSpace` | string | 否 | `"gui"` | `gui` / `pixel` / `screen` / `normalized` |

### 10. `mouse_drag`

在打开的 GUI 界面上执行平滑插值拖拽（适用于滑块设置、ClickGUI 面板拖动、HUD 编辑器位置调整）。

| 参数 | 类型 | 必填 | 默认值 | 说明 |
| --- | --- | --- | --- | --- |
| `fromX` / `fromY` | number | 是 | - | 起点坐标 |
| `toX` / `toY` | number | 是 | - | 终点坐标 |
| `button` | string | 否 | `"left"` | 拖拽使用的鼠标按键 |
| `coordSpace` | string | 否 | `"gui"` | 坐标系 |
| `steps` | integer | 否 | `8` | 插值步数（`1..64`） |

### 11. `mouse_scroll`

向当前界面或快捷栏发送滚轮事件。

| 参数 | 类型 | 必填 | 默认值 | 说明 |
| --- | --- | --- | --- | --- |
| `deltaY` | number | 是 | - | 纵向滚动量（正数向上，负数向下） |
| `deltaX` | number | 否 | `0.0` | 横向滚动量 |
| `x` / `y` | number | 否 | 当前光标 | 滚动前先移动到的坐标 |
| `coordSpace` | string | 否 | `"gui"` | 坐标系 |

### 12. `key_input`

模拟键盘按键轻按、按下、长按指定 Tick 数或松开。

| 参数 | 类型 | 必填 | 默认值 | 说明 |
| --- | --- | --- | --- | --- |
| `key` | string | 是 | - | 键名（如 `w`、`a`、`s`、`d`、`space`、`shift`、`ctrl`、`rcontrol`、`escape`、`enter`、`tab`、`f1`..`f12`、`key.keyboard.e`）或 SDL 扫描码整数 |
| `action` | string | 否 | `"tap"` | `tap` / `press` / `hold` / `release` |
| `modifiers` | integer | 否 | `0` | SDL 修饰键位掩码 |
| `holdTicks` | integer | 否 | `1` | `tap`/`hold` 持续的 Tick 数（`press` 时持续按住直到 `release`） |

### 13. `type_text`

向当前激活的界面输入框/聊天栏输入 Unicode 文本。

| 参数 | 类型 | 必填 | 默认值 | 说明 |
| --- | --- | --- | --- | --- |
| `text` | string | 是 | - | 要输入的文本内容 |
| `pressEnter` | boolean | 否 | `false` | 输入完毕后是否发送回车 |

### 14. `release_all_inputs`

立即释放所有通过 DebugBridge 虚拟按住的键盘按键与鼠标按键。

- **参数**：无

### 15. `set_look`

设置或相对调整本机玩家视角（Yaw / Pitch）。

| 参数 | 类型 | 必填 | 默认值 | 说明 |
| --- | --- | --- | --- | --- |
| `yaw` | number | 否 | 保持不变 | 偏航角（度） |
| `pitch` | number | 否 | 保持不变 | 俯仰角（自动裁剪到 `[-90, 90]`） |
| `relative` | boolean | 否 | `false` | `true` 时作为增量叠加到当前角度 |

### 16. `select_hotbar_slot`

切换快捷栏槽位（`0..8`）。

| 参数 | 类型 | 必填 | 默认值 | 说明 |
| --- | --- | --- | --- | --- |
| `slot` | integer | 是 | - | 快捷栏索引 `0..8` |

### 17. `open_screen`

快速打开或关闭常用游戏与 Epsilon 界面。

| 参数 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `target` | string | 是 | `clickgui` / `hud_editor` / `inventory` / `pause` / `chat` / `close` |

### 18. `send_chat_or_command`

发送聊天消息、执行服务端 `/command`，或直接执行 Epsilon 客户端命令（如 `.module KillAura true`）。

| 参数 | 类型 | 必填 | 默认值 | 说明 |
| --- | --- | --- | --- | --- |
| `message` | string | 是 | - | 聊天或命令内容 |
| `mode` | string | 否 | `"auto"` | `auto`（按前缀自动识别）/ `client` / `server_command` / `chat` |

---

## 三、Epsilon 模块、设置、自定义 Debug 与配置控制工具（6 个）

### 19. `list_modules`

列出所有 Epsilon 模块及 HUD 元素。

| 参数 | 类型 | 必填 | 默认值 | 说明 |
| --- | --- | --- | --- | --- |
| `category` | string | 否 | - | 分类过滤：`combat` / `player` / `movement` / `render` / `hud` / `client` |
| `enabledOnly` | boolean | 否 | - | `true` 仅已开启；`false` 仅已关闭 |
| `search` | string | 否 | - | 按英文名或本地化译名模糊过滤 |
| `includeHud` | boolean | 否 | `true` | 是否包含 HUD 元素 |

### 20. `get_module`

查看单个模块或 HUD 元素的完整状态以及全部设置项（含类型、当前值、上下限、步长、枚举可选项、可见性）。

| 参数 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `name` | string | 是 | 模块名、译名或去空格名（如 `"KillAura"`、`"Kill Aura"`、`"Client Setting"`） |

### 21. `set_module_state`

自由开启、关闭或切换单个/多个模块与 HUD 元素。

| 参数 | 类型 | 必填 | 默认值 | 说明 |
| --- | --- | --- | --- | --- |
| `name` | string | 否 | - | 单个模块名（与 `modules` 二选一） |
| `modules` | string[] | 否 | - | 批量模块名数组 |
| `enabled` | boolean | 否 | - | 目标开关状态；省略或 `toggle=true` 时切换 |
| `toggle` | boolean | 否 | `false` | 是否执行切换操作 |

### 22. `set_module_setting`

修改任意模块或 HUD 元素的任意设置项，支持以下类型：

- `boolean`：`true` / `false`
- `integer` / `number`：数值（自动受 Setting 范围约束）
- `enum`：枚举名字符串（不区分大小写）
- `string`：字符串
- `keybind`：键名（如 `"rcontrol"`、`"none"`）或 SDL 键码整数
- `color`：`"#RRGGBB"`、`"#AARRGGBB"`、ARGB 整数，或对象 `{"hex": "#FF336699", "rainbow": true, "rainbowSpeed": 1.5}`
- `string_list` / `registry_list`：字符串数组
- `button`：无需传 `value`，调用即触发按钮动作

| 参数 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `module` | string | 是 | 模块名或 HUD 元素名 |
| `setting` | string | 是 | 设置名或显示名 |
| `value` | any | 否 | 目标值（按钮类可省略） |

### 23. `get_module_debug_data`

读取模块通过 `Module.collectDebugData` / `updateDebugData` / `emitDebugEvent` 上报的实时自定义调试字段与近期离散调试事件。

| 参数 | 类型 | 必填 | 默认值 | 说明 |
| --- | --- | --- | --- | --- |
| `module` | string | 否 | - | 指定模块或调试提供器名称（省略时返回所有暴露了调试数据的模块） |
| `includeDisabled` | boolean | 否 | `false` | 查询全部模块时是否包含已关闭模块 |
| `includeEvents` | boolean | 否 | `true` | 是否附带近期离散调试事件列表 |
| `eventLimit` | integer | 否 | `50` | 最多返回的近期事件条数（`0..256`） |

### 24. `manage_config`

管理 Epsilon 配置方案。

| 参数 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `action` | string | 是 | `list` / `save` / `save_as` / `switch` / `reload` / `new` |
| `name` | string | 否 | 配置名（`save_as` / `switch` / `new` 时必填） |

---

## 四、本地 GameRecorder 工具（6 个）

详细数据格式与示例见 [game-recorder.md](game-recorder.md)。

| 工具名 | 说明 |
| --- | --- |
| `recorder_start` | 启动本地定时或不限时录制会话（支持选择是否录制区块、目标玩家白名单、采样间隔、压缩等） |
| `recorder_stop` | 停止录制、刷盘并生成最终 `manifest.json` |
| `recorder_status` | 查询当前录制进度、剩余时间、已录帧/事件/区块计数 |
| `recorder_snapshot_chunks` | 立即抓取当前周边区块快照（录制中写入当前会话，空闲时导出独立 JSONL） |
| `recorder_list_sessions` | 列出本地保存的历史录制会话及其统计信息 |
| `recorder_inspect_session` | 预览指定会话的 `manifest.json` 以及前若干条 tick / event 样本 |

---

## 五、选择性网络包录制工具 `PacketRecorder`（6 个）

`PacketRecorder` 独立于 `GameRecorder` 运行（也可并行使用），可按方向与包过滤器选择性地将客户端收发的 Minecraft 网络包及其字段异步落盘为 `~/.epsilon/packet_recordings/<session>/packets.jsonl(.gz)`。

| 工具名 | 说明 |
| --- | --- |
| `packet_recorder_start` | 启动选择性抓包录制（支持 `recordSend` / `recordReceive`、`includePackets` / `excludePackets` 白黑名单、`includeCancelled`、`includeFields`、`maxFieldDepth`、`maxCollectionItems`、`durationSeconds`、`maxPackets`、`compress`） |
| `packet_recorder_stop` | 停止抓包、刷盘并生成含 `countsByPacket` 的 `manifest.json` |
| `packet_recorder_status` | 查询当前抓包状态、计数与各包类型统计 |
| `packet_recorder_list_sessions` | 列出本地保存的历史抓包会话 |
| `packet_recorder_inspect_session` | 预览指定抓包会话的 `manifest.json` 及前若干条包记录（支持按 `direction` / `packetFilter` 过滤） |
| `packet_recorder_list_seen_types` | 列出近期客户端实际收发过的包类型及计数，便于快速构造 `includePackets` / `excludePackets` |

> `includePackets` / `excludePackets` 同时支持简化类名或外部类前缀（如 `ServerboundMovePlayerPacket` 自动匹配 `Pos`/`Rot`/`PosRot`/`StatusOnly`）、`PacketType` ID 或路径（如 `minecraft:move_player_pos_rot`、`move_player_pos_rot`），以及大小写不敏感通配符（如 `*Attack*`、`Clientbound*Entity*`）。

---

## 六、只读 MCP Resources（7 个）

支持 `resources/list` 与 `resources/read`：

| URI | 说明 |
| --- | --- |
| `epsilon://status` | 实时游戏与客户端状态 JSON |
| `epsilon://modules` | 所有模块与 HUD 元素的状态列表 JSON |
| `epsilon://debug/modules` | 已启用模块的实时自定义调试数据与近期事件 JSON |
| `epsilon://recorder/status` | GameRecorder 实时状态 JSON |
| `epsilon://recorder/sessions` | 本地录制会话列表 JSON |
| `epsilon://packet_recorder/status` | PacketRecorder 实时状态 JSON |
| `epsilon://packet_recorder/sessions` | 本地网络包录制会话列表 JSON |

---

## 七、典型 Agent 工作流示例

### 示例 A：截图 → 识别界面 → 点击操作

1. 调用 `open_screen` (`{"target": "clickgui"}`) 打开 Epsilon ClickGUI。
2. 调用 `take_screenshot` (`{"maxWidth": 1280}`) 获取当前界面图像。
3. 视觉 Agent 从图像中定位按钮相对坐标 `(0.32, 0.45)`，调用：
   ```json
   {
     "name": "mouse_click",
     "arguments": {
       "button": "left",
       "action": "click",
       "x": 0.32,
       "y": 0.45,
       "coordSpace": "normalized"
     }
   }
   ```
4. 再次调用 `take_screenshot` 验证 UI 变化。

### 示例 B：快速开关与调参测试模块

1. 调用 `set_module_state` (`{"name": "KillAura", "enabled": true}`)。
2. 调用 `get_module` (`{"name": "KillAura"}`) 查看所有可调参数与合法范围。
3. 调用 `set_module_setting` 调整参数并结合 `get_game_state` / `take_screenshot` 观察效果。
