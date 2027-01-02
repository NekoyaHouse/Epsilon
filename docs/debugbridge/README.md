# Epsilon DebugBridge 文档

`com.github.epsilon.debugbridge` 是内置于 Epsilon 客户端（同时支持 Fabric 与 NeoForge，Minecraft 26.4.1）的本地调试与自动化桥接系统，包含两大核心能力：

1. **MCP 服务器（Model Context Protocol）**：允许外部 AI Agent 通过标准 HTTP / SSE 协议实时观测与操控整个游戏和 Epsilon 客户端（截图、自由点击/拖拽/按键/文本输入、视角与快捷栏控制、模块与设置读写、世界与背包查询）。
2. **本地 GameRecorder**：在指定时间段内以时间戳对齐的方式异步录制游戏全量数据（本机与对方玩家移动轨迹、操作事件、物品栏耐久与附魔、实体以及可选的区块体素快照），直接输出为面向 AI 建模的 JSONL 数据集。

---

## 文档导航

| 文档 | 内容说明 |
| --- | --- |
| [README.md](README.md) | 架构概览、快速开始、端口配置、客户端接入方式与客户端命令 |
| [mcp-tools.md](mcp-tools.md) | 全部 29 个 MCP 工具、4 个 MCP Resource、坐标系与输入规范、Agent 调用示例 |
| [game-recorder.md](game-recorder.md) | 本地 GameRecorder 参数、目录结构、JSONL 数据 Schema、Palette+RLE 区块解码与 Python 加载示例 |
| [scripts/debugbridge/README.md](../../scripts/debugbridge/README.md) | 零依赖 Python DebugBridge SDK 与 GameTest 编写框架（直接 `import scripts.debugbridge`） |

---

## 架构概览

```text
External AI Agent (Claude Code / Cursor / Antigravity / Custom MCP Client)
        │  Streamable HTTP (POST /mcp) 或 Legacy SSE (GET /sse + POST /messages)
        ▼
┌─────────────────────────────────────────────────────────────────────────┐
│  com.github.epsilon.debugbridge                                         │
│                                                                         │
│  ├── mcp/          McpHttpServer (纯 java.base) · McpProtocol (JSON-RPC) │
│  ├── control/      MainThreadBridge · ScreenshotCapture · InputController│
│  │                 ModuleController · GameStateInspector                │
│  ├── recorder/     GameRecorder (异步写盘) · GameDataSerializer          │
│  │                 ChunkSerializer (Palette+RLE) · RecordingOptions     │
│  ├── DebugBridgeConfig · DebugBridgeManager · DebugBridgeTools          │
└─────────────────────────────────────────────────────────────────────────┘
        │                                          │
        ▼ (Minecraft 主线程安全调度)                 ▼ (后台独立写入线程)
  Minecraft 26.4.1 & Epsilon Client          ~/.epsilon/recordings/<session>/
```

### 设计特点

- **零外部依赖**：HTTP/1.1 + SSE 服务器仅使用标准库 `java.base`（`ServerSocket`），不依赖 `jdk.httpserver` 或额外第三方库，跨 Fabric / NeoForge 及各类启动器稳定运行。
- **双协议兼容**：同时支持 MCP `2025-06-18` / `2025-03-26` **Streamable HTTP** 与 `2024-11-05` **HTTP + SSE**。
- **线程安全**：所有对 Minecraft 状态、渲染目标、输入处理器与模块系统的访问均通过 `MainThreadBridge` 自动派发到渲染主线程执行；`GameRecorder` 的磁盘 I/O 全部在独立后台线程完成，不阻塞游戏 Tick。
- **本地回环默认安全**：默认仅绑定 `127.0.0.1:9650`，不对外网暴露端口。

---

## 快速开始

### 1. 启动客户端并确认服务状态

启动安装 Epsilon 的 Minecraft 客户端后，DebugBridge 默认在 `http://127.0.0.1:9650` 自动启动。可通过健康检查接口验证：

```bash
curl http://127.0.0.1:9650/health
```

典型返回：

```json
{
  "name": "epsilon-debug-bridge",
  "epsilonVersion": "2027.1.1",
  "toolCount": 29,
  "recording": false,
  "running": true,
  "host": "127.0.0.1",
  "port": 9650,
  "mcpEndpoint": "http://127.0.0.1:9650/mcp",
  "sseEndpoint": "http://127.0.0.1:9650/sse",
  "protocolVersions": ["2025-06-18", "2025-03-26", "2024-11-05"]
}
```

### 2. 配置端口与开关（四种方式）

端口有效范围为 `1024..65535`，默认 `9650`。配置优先级从高到低为：

1. **JVM 启动参数**（适合自动化测试或多开隔离端口）：
   ```text
   -Depsilon.debugbridge.port=9651
   -Depsilon.debugbridge.host=127.0.0.1
   -Depsilon.debugbridge.enabled=true
   ```
2. **环境变量**：
   - `EPSILON_DEBUGBRIDGE_PORT=9651`
   - `EPSILON_DEBUGBRIDGE_HOST=127.0.0.1`
   - `EPSILON_DEBUGBRIDGE_ENABLED=true`
3. **游戏内聊天命令**（动态热生效并同步设置）：
   ```text
   .debugbridge status
   .debugbridge port 9651
   .debugbridge start 9651
   .debugbridge stop
   ```
   命令别名：`.mcp`、`.bridge`。
4. **图形界面设置**：
   打开 Epsilon ClickGUI → `Client Setting` → `Utility` → `Debug Bridge`：
   - `Enable Debug Bridge`（默认开启）
   - `Debug Bridge Port`（默认 `9650`）

> 如需在多开客户端时同时调试多个实例，为每个实例指定不同的 `-Depsilon.debugbridge.port=<port>` 即可。

---

## MCP 客户端接入配置

### Streamable HTTP（推荐，适用于支持 2025-03-26+ 的客户端）

```json
{
  "mcpServers": {
    "epsilon": {
      "url": "http://127.0.0.1:9650/mcp"
    }
  }
}
```

### Legacy SSE（适用于使用 2024-11-05 SSE 传输的客户端）

```json
{
  "mcpServers": {
    "epsilon": {
      "url": "http://127.0.0.1:9650/sse"
    }
  }
}
```

### 原始 HTTP 调用测试（cURL）

```bash
# 1. 初始化握手
curl -X POST http://127.0.0.1:9650/mcp \
  -H "Content-Type: application/json" \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"curl","version":"1.0"}}}'

# 2. 获取工具列表
curl -X POST http://127.0.0.1:9650/mcp \
  -H "Content-Type: application/json" \
  -d '{"jsonrpc":"2.0","id":2,"method":"tools/list"}'

# 3. 查询游戏状态
curl -X POST http://127.0.0.1:9650/mcp \
  -H "Content-Type: application/json" \
  -d '{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"get_game_state","arguments":{}}}'
```

---

## 客户端内命令速查

### `.debugbridge`（别名：`.mcp`、`.bridge`）

| 命令 | 说明 |
| --- | --- |
| `.debugbridge` / `.debugbridge status` | 查看当前 MCP 监听状态与地址 |
| `.debugbridge start [port]` | 启动 MCP 服务器（可选指定端口） |
| `.debugbridge stop` | 停止 MCP 服务器 |
| `.debugbridge port <port>` | 修改监听端口；若服务运行中则自动平滑重启 |

### `.record`（别名：`.recorder`、`.rec`）

| 命令 | 说明 |
| --- | --- |
| `.record` / `.record status` | 查看当前录制状态与实时计数 |
| `.record start [durationSeconds] [recordChunks]` | 开始本地录制（默认不限时、不录区块；例：`.record start 60 true`） |
| `.record stop` | 停止并落盘保存当前录制 |
| `.record chunks [radius]` | 手动抓取当前周边区块快照（默认半径 `3`） |
| `.record list` | 列出最近 10 条本地录制会话 |

---

## 默认数据目录

| 用途 | 默认路径 |
| --- | --- |
| GameRecorder 录制输出目录 | `~/.epsilon/recordings/` |
| PacketRecorder 抓包输出目录 | `~/.epsilon/packet_recordings/` |
| `take_screenshot` 落盘目录 | `~/.epsilon/debugbridge/screenshots/` |
| Epsilon 配置根目录 | `~/.epsilon/` |

---

## 安全与使用注意事项

- DebugBridge 拥有对客户端输入、模块、命令和本地文件保存的完整控制权，**请勿在非信任网络中将 `host` 修改为 `0.0.0.0`**。
- 客户端退出或断开世界连接时，`DebugBridgeManager.shutdown()` 与 `GameLeftEvent` 监听器会自动释放所有虚拟按住的键鼠输入、刷新并完成未关闭的录制会话、关闭监听端口。
- 截图抓取依赖 GPU 帧缓冲回读（`RenderSystem.queueFencedTask`），请确保游戏窗口已完成初始化渲染。
