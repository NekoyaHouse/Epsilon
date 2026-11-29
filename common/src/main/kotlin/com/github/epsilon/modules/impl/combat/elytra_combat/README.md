# ElytraCombat

本实现移植自 [SlimefunHelper ElytraBot（1.21.11 分支）](https://github.com/SlimefunHelperDev/SlimefunHelper/blob/a7ba17f8c63a44dc9b7e06454207c3cd35472808/src/main/java/me/matl114/hacks/modules/combat/ElytraBot.java)，该文件最新提交为 `a7ba17f8c63a44dc9b7e06454207c3cd35472808`（2026-11-22）。保留 Epsilon 的 `Elytra Combat` 模块名、注册入口和既有飞控接口，适配 Minecraft 26.3。

## 行为

- Follow 对准目标当前位置，可用 Follow Ground Height 保留贴地跟随高度；Follow Friend 只对该模式生效。
- Mace 自行选择武器和攻击：先拉升，再下降追击；确认猛击后重新拉升。地面目标使用外扩拉升和可攻击落点搜索，有顶维度使用 Nether Height / Nether Pull Up Ticks。顶棚附近可以下降到目标下方，再重新拉升；Ceiling Attack After Descent 可以延迟到下降阈值后攻击。
- Spear 维护长矛使用状态，远处追击、近处穿越；命中、蓄力未就绪或预测到对方长矛威胁时脱战。目标动作分类和水平／垂直追击开关决定提前恢复追击，Cooldown 限定最长脱战时间。垂直追击使用独立开关，修正上游误用水平开关的分支。

重锤不要求额外启用 KillAura。Mace Extra Attack 控制未满足猛击条件时的普通攻击；Mace Anti Shield 可先切斧破盾，再尝试重锤。每 tick 最多调度一组攻击，Post Attack 只在前阶段未成功攻击时补充。攻击通过 InteractionManager 执行，临时切换的武器随后恢复。

## 与 Epsilon 的接入

所有行为输出 FlightIntent，经过避障、A*、速度上限后交给 Slimefun 移植版 ElytraFly。目标方向由移植的轴限方向反解处理；速度、起飞、烟花和穿甲滑翔只由 ElytraFly 控制。寻路目标使用当前机动的目的地，拉升和脱战时不会被寻路重新拉向目标脚下。旧版 Epsilon 飞控独立保留为 ElytraFlyLite。

上游 `ElytraExtra` 的 V1～V5 轴限算法已一起移植到 ElytraFly，共享烟花窗口和穿甲重置事务；`MovExtra` 自由飞行及全局延迟包队列没有接入。Mace Angle Optimize / Spear Angle Optimize 在行为方向上进行角度调整，最终飞行由新的 Slimefun 控制链执行。上游没有实现的 WeaponAura / LandingControl 和未使用的 Follow Anti Center 不提供空壳选项。详细范围见 [ElytraFly 说明](../../movement/elytrafly/README.md)。

Mace Glide Fix 对应上游 Attack 的 PACKET 修正。26.3 的 MaceItem 仅在 `fallDistance > 1.5 && !isFallFlying()` 时产生猛击。重锤攻击前后各发送一次 START_FALL_FLYING：服务端对已滑翔玩家先执行 stopFallFlying，攻击后再尝试恢复。客户端保留连续飞控；开关关闭时，仅在非滑翔状态尝试猛击。服务器插件可能改变这些行为，需要在目标服务器实测。

目标切换、模式切换、手动输入让出控制、断线或换世界时清理轨迹、命中反馈、寻路和长矛使用状态。好友许可不会从 Follow 带入战斗模式。

## 验证

共享源码需要同时编译 Fabric 和 NeoForge；翻译资源改动后运行完整 `buildRelease`。游戏内检查应覆盖近身穿越、蓄力不足、威胁冷却、水平／垂直追击开关以及拉升方向的边界情况。

客户端启动时通过 I18NFileGenerator 生成翻译模板，使用 `scripts/complete_i18n.py` 同步，再填写 `en_us.json` 和 `zh_cn.json`。设置名仍使用小写且保留空格的 key。移除的 Mace Y Bias 由 Mace Y Level Weight 替代：原先的固定高度偏置改为上游的预测／实际高度插值；其余保留的设置名沿用原配置。

游戏内验收建议：Follow 跟随移动与落地目标；Mace 分别攻击空中、地面、墙后和下界低顶目标；Spear 分别验证迎面冲锋、穿越、命中后拉开和切换模式释放右键。构建不替代实际飞行与服务端命中验证。
