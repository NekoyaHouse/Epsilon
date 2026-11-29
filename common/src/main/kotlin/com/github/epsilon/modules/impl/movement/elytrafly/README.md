# ElytraFly 与 ElytraFlyLite

`Elytra Fly` 是 SlimefunHelper 飞控移植，`Elytra Fly Lite` 完整保留改动前的 Epsilon 飞控（Control / Pitch40 / NCP）。两个模块分别注册、保存设置和翻译，启用一个会关闭另一个。AutoMap 的 Pitch40 接口使用 Lite，结束接管后恢复先前启用的飞控；ElytraCombat 使用新版。

移植参考 [SlimefunHelper 1.21.11](https://github.com/SlimefunHelperDev/SlimefunHelper/tree/d942e9aab12b7c9163d6e06d9567d6c065338ae5)，固定提交 `d942e9aab12b7c9163d6e06d9567d6c065338ae5`：

- `ElytraFlight.java`：Control、Rotation、直接运动／烟花窗口、自动沿视线飞行、角度覆盖、纯拉升和落地关闭。
- `ElytraOptimizeUtils.java`：V1 / V2 / V3 / V3_PULLUP_ONLY / V4 / V5 / V5_PULLUP_ONLY，目标方向反解、两步拉升搜索和额外旋转规划。算法保留在 `ElytraAxisLimiter.java`，运行状态改为实例字段，预测不再修改全局玩家状态。
- `ElytraExtra.java`：烟花实体跟踪、移除后的控制窗口、按烟花等级计算补发间隔、起飞、自动装备／维护鞘翅、TICK 穿甲滑翔与周期防损重置。

## 控制链

Control 将 WASD 转为相对水平朝向，空格／潜行键控制升降；Rotation 先把 WASD 投影到视线坐标系，再叠加垂直输入。Motion Mode 的 Void 在原版运动前写入期望速度，Fireworks 仅在真实附着烟花存在或最后移除后的有效窗口内使用轴限结果；等待新烟花实体时不连发烟花。Auto Rescale 开启后使用选定的轴限算法。

V4/V5 额外旋转只在现有 ViaFabricPlus 协议查询确认支持重复旋转时发送；原生 26.3 按上游回退到 V3。只有旋转包使用旧协议路径，不额外发送位置包。烟花轴限结果在 `FallFlyingMovementEvent` 消费一次，避免滑翔方程重复计算。物理计算和 Mixin 目标均按 `reference/vanilla-26.3` 源码核验。

ElytraCombat 把行为方向交给新版飞控的目标方向反解，不再运行旧的本地俯仰采样求解器；Input 使用当前飞控模式，DirectVelocity 保留精确速度覆盖。A* 和碰撞避障仍由战斗行为规划器处理。穿甲姿态、AutoArmor 和 AutoSprint 同时识别新版与 Lite。

## 装备与生命周期

穿甲飞行先临时装备可用鞘翅、发送起飞、使用需要的烟花，再还原胸甲。随后等待服务端元数据确认滑翔结束，客户端仅维持动画／运动连续性；下一客户端 Pre 阶段才执行重新起飞。周期防损同样等待确认，而非在同一 tick 连续点击装备栏。等待超时会清理飞行状态并重新进入起飞判断。

临时交换保存原玩家、容器和两端物品。玩家切换世界或改动物品后放弃旧交换；容器暂时被占用时延后恢复。关闭续飞开关时恢复原装备，开启 Continue Fly On Disable 时允许换回可用鞘翅继续原版滑翔。长矛蓄力期间优先用副手烟花，必要时同步借用副手，避免切走使用长矛的主手。

本次接入的是上述空中飞控链。`ElytraExtra` 中依赖其全局包队列的 Blink、入站包延迟、TICK_3C3U，以及液体滑翔／液体物理分支没有启用或提供空壳选项。进入水、熔岩、载具或漂浮效果时停止接管。

## 配置与翻译

新版与 Lite 分别使用 `Elytra Fly.json`、`Elytra Fly Lite.json`。旧格式没有 Motion Mode，且包含 Pitch40 / NCP / Unbreaking Delay 设置；加载时仅把它作为 Lite 的后备来源，不应用到新版。已有独立 Lite 文件时以其为准，下次保存写入两份独立配置。读取旧配置不会移动或删除文件。

Lite 沿用旧设置及中英文翻译。新版设置和枚举项由客户端生成的模板同步到 i18n；手动补齐两种语言。同步限定这两个模块，其他模块的翻译保持原值。

## 验证

运行完整 `buildRelease`，检查 Fabric 和 NeoForge 构建；启动客户端验证模块注册与翻译模板生成。游戏内检查应覆盖轴限回退、垂直飞行、烟花窗口、配置迁移和关闭模块时的装备恢复。实际服务器上的烟花、换甲和命中时序仍需游戏内验证。
