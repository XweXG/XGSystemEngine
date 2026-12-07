# XSE 3.1.0 · Windows 发布说明

发布日：2026-12-07　|　适用：Windows 10 / 11 x64、Windows 7 SP1 / 8 x64（.NET 4.8）

## 这版新增什么

**暴力模式：游戏独占机器。** 内核面板新增一张红色卡片，开启后每 30 秒自动执行一轮：

1. **扫描进程表**，识别游戏本体、游戏子进程、启动器与反作弊。
2. **压制所有非游戏进程**：优先级降到 Idle、绑到 E 核（大小核机器）、进入 EcoQoS 效率模式、内存优先级降到 Low、无窗口进程回收工作集。
3. **频率拉满**：
   - CPU：处理器最低/最高状态 100%、性能提升模式 2（激进）、核心停放 100%，AC/DC 双写；
   - GPU：持久模式开启、功耗墙抬到硬件最大、核心频率锁到 `clocks.max.graphics`；
   - 显存：`-lmc` 锁到 `clocks.max.memory`；GeForce 驱动拒绝时显示 `[SKIP]`，不伪造成功。
4. **可选深度挂起**：直接冻结非游戏进程（含浏览器/下载/聊天），关闭时全部唤醒。
5. **一键还原**：唤醒进程 + 按开启前快照写回电源参数 + `-rgc/-rmc` 解除 GPU 锁。

## 安全边界

- 没检测到游戏时默认不压制、不锁频，只报“待机”；可改 `brute.conf` 的 `require_game=0`。
- 永不触碰：System、csrss、winlogon、services、lsass、svchost、dwm、explorer、ctfmon、audiodg、SecurityHealthService、MsMpEng、RuntimeBroker、GPU 驱动容器等。
- 深度挂起额外保护反作弊（VGC/EAC/BEService/mhyprot/ACE 等）与 Steam/Epic/Battle.net/WeGame 启动器。
- 前台窗口进程即使不是游戏也先跳过，避免把用户正在看的界面冻住。
- 所有频率写入前先存快照；写入失败或回读不一致不会假装成功。

## 已知限制

- 显存独立锁频在消费级 GeForce 上多数不被驱动支持，只能随 P0 状态尽力拉满；界面会明确标注。
- A 卡/核显暂无可通用锁频接口，对应项显示“无 nvidia-smi”。
- 深度挂起会冻结后台下载与聊天，属预期行为，请按需开启。
- 所有锁频与进程压制需要管理员权限；非管理员只读展示。

## 安装包

| 文件 | 适用 | 大小 |
| --- | --- | --- |
| `XSE-Setup-3.1.0-Win10-11.exe` | Win10/11 x64，自带 .NET 8 | 3,411,785 B |
| `XSE-Setup-3.1.0-Win7-8.exe` | Win7 SP1/8 x64，需 .NET 4.8 | 3,242,811 B |

校验值见 `dist/SHA256SUMS-Windows-3.1.0.txt`。

## 命令行

```text
xse_cli --brute on        开启标准压制（写入配置并立即执行一轮，自动拉起守护进程）
xse_cli --brute suspend   开启深度挂起
xse_cli --brute off       关闭、唤醒进程并还原频率
xse_cli --brute once      只跑一轮（不改配置）
xse_cli --brute dry       只读预演，不写任何参数
xse_cli --brute status    查看配置、最近一轮结果、锁频状态
xse_cli --brute freq      只拉满频率
xse_cli --brute restore   只还原频率
```

自定义游戏名单：`%LOCALAPPDATA%\XGSystemEngine\brute-games.txt`，每行一个进程名。
配置：`%LOCALAPPDATA%\XGSystemEngine\brute.conf`；状态：`brute-status.txt`；频率快照：`brute-freq.tsv`。
