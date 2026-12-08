# XSE 3.1.1 · Android 发布说明

发布日：2026-12-08　|　Full：Android 7.0+（minSdk 24）　Lite：Android 4.4+（minSdk 19）

## 这版是什么

3.1.1 不新增功能，专门加固 3.1.0 的「暴力模式」：把 30 秒扫描移出主线程，关闭时只唤醒本会话真正冻结的进程，进程被杀后还能按落盘快照恢复频率。

## 修了什么

1. **主线程不再做慢活**：`BruteService` 建立 `HandlerThread`，`dumpsys`、`ps`、`su`、批量 `renice` 全部在后台线程执行；`onStartCommand` 先 `startForeground`，再清理上次遗留状态，避免 5 秒前台服务超时和 ANR。
2. **只解冻自己冻结的进程**：新增 `frozen_pids` 名单，每轮记录真正 `kill -STOP` 成功的 PID；关闭、切回标准压制、游戏退出时只对这些 PID `kill -CONT`，不再全表扫 `/proc` 乱发信号。3.1.0 升级上来的旧状态没有名单，会做一次全量解冻兜底。
3. **崩溃后恢复频率**：`KernelBridge` 把写前快照落盘到 `kernel-snapshot.tsv`；进程被杀/被系统回收后，下次启动先按快照还原再重新拉满。`rollbackAll()` 失败的条目保留，不再清空后无法重试。
4. **误压保护**：`ps` 只给 `USER` 列、UID 无法解析时，不再把未知 UID 进程当后台压；宁可少压，不误伤 system。
5. **游戏本体优先解冻**：上一轮被冻结的进程如果这轮成了游戏（例如从启动器切进游戏），先 `kill -CONT` 再 `renice -20`，避免游戏起来却停在冻结状态。
6. **启动顺序**：清理遗留锁频/冻结放到 `startForeground` 之后，通知先出现，重活后做。

## 频率与压制规则（与 3.1.0 一致）

- CPU：每个 cluster 的 `scaling_governor=performance`，`scaling_min_freq` / `scaling_max_freq` 写该 cluster 上限。
- GPU：Adreno `kgsl-3d0/devfreq/{min,max}_freq` 写 `available_frequencies` 最大值，`max_pwrlevel`/`min_pwrlevel=0`，`force_clk_on=1`；Mali/通用 devfreq 同理。
- DDR/总线：`*ddr*|dmc|bus|memlat|cpubw` 的 `{min,max}_freq` 写最大值。
- 非游戏进程：`renice 19` + `oom_score_adj 1000`；深度挂起再加 `kill -STOP`。
- 游戏进程：`renice -20` + `oom_score_adj -1000`。
- 所有 sysfs 写入走 `KernelBridge.writeChecked`：写前快照、写后回读，不一致立即回写原值。

## root 与非 root

| 能力 | root | 非 root |
| --- | --- | --- |
| 压制其他应用 | ✅ | ❌ 仅系统允许的后台回收 |
| 深度挂起 | ✅ | ❌ |
| 锁 CPU / GPU / DDR 频率 | ✅ | ❌ 节点不可写，界面明确提示 |
| 识别前台游戏 | ✅ dumpsys | 仅本应用可见进程 |

**不伪装成功。** 非 root 时通知与首页都会写明“未 root：仅后台回收，锁频不可用”。

## 安装包

| 文件 | 适用 | 大小 | SHA-256 |
| --- | --- | ---: | --- |
| `XSE-Full-3.1.1.apk` | Android 7.0+ | 86,571 B | `dd1f8b1afc749b1cdf19dd8f2a98845c78ddb13034e898b06c47f48e2320da98` |
| `XSE-Lite-3.1.1.apk` | Android 4.4+ / 手表 / 电视 / 盒子 | 82,475 B | `504e3437216e300cd977c747bd68cfe1e1fdfb72747cafcb5743cca593ba5ed4` |

签名证书 SHA-256：`9e58b539133ab7a9ea0db93311ccc743bc9e5bdbf46e51fba3077b6263884276`，可直接覆盖 3.1.0 升级。

## 验证边界

已完成：Java 编译、d8、aapt2、zipalign、apksigner 签名；`aapt2 dump badging` 版本核对（Full 29 / 3.1.1，Lite 12 / 3.1.1-lite）；Manifest 中 `BruteService` 与 `<queries>` 核对；`classes.dex` 中 `BruteEngine` / `BruteService` / `HandlerThread` 引用核对。

未完成：无 Android 真机/模拟器。`/proc` 扫描、`dumpsys` 前台包解析、KGSL/devfreq 写入、无 root 降级、深度挂起/解冻、崩溃恢复快照均未实机运行，属于编译级 + 静态核对级验证。厂商温控改写频率、部分机型 GPU 节点缺失仍以设备实测为准。
