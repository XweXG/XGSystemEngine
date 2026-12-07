# XSE 3.1.0 · Android 发布说明

发布日：2026-12-08　|　Full：Android 7.0+（minSdk 24）　Lite：Android 4.4+（minSdk 19）

## 这版新增什么

**暴力模式：游戏独占手机。** 极简首页在“救援 / 诊断”下面新增一张卡片，点开可选三种状态：

1. **标准压制**：每 30 秒扫描一次进程表，除游戏与系统关键进程外，其余进程统一
   `renice 19` + `oom_score_adj 1000`，让游戏优先吃 CPU。
2. **深度挂起**：在标准之上对非游戏进程 `kill -STOP` 冻结，关闭时 `kill -CONT` 唤醒。
3. **关闭并还原**：解冻全部进程，按快照把 CPU / GPU / 显存频率写回原值。

开启后运行前台服务，通知栏常驻“XSE 暴力模式运行中”，可一键关闭。

## 频率怎么写

- **CPU**：每个 cluster 的 `scaling_governor` 写 `performance`，
  `scaling_min_freq` / `scaling_max_freq` 写该 cluster 的硬件上限（`cpuinfo_max_freq` 推导）。
- **GPU**：
  - Adreno：`/sys/class/kgsl/kgsl-3d0/devfreq/{min,max}_freq` 写 `available_frequencies` 最大值，
    `max_pwrlevel`/`min_pwrlevel` 写 0，`force_clk_on` 写 1；
  - Mali / 通用：`/sys/class/devfreq/*gpu*|*mali*` 的 `{min,max}_freq` 写最大值，governor 写 `performance`。
- **显存（DDR/总线）**：`/sys/class/devfreq/*ddr*|dmc|bus|memlat|cpubw` 的 `{min,max}_freq` 写最大值。
- 所有写入走 `KernelBridge.writeChecked`：写前存原值、写后回读，不一致立即回写原值；
  关闭时 `rollbackAll()` 整体还原。

## root 与非 root 的边界（重要）

| 能力 | root | 非 root |
| --- | --- | --- |
| 压制其他应用（renice / oom_score_adj） | ✅ | ❌ 只能做系统允许的后台回收 |
| 深度挂起 | ✅ | ❌ |
| 锁 CPU / GPU / DDR 频率 | ✅ | ❌ 节点不可写，界面明确提示“锁频不可用” |
| 识别前台游戏 | ✅ dumpsys 最准 | 仅本应用可见进程 |

**绝不假装成功。** 非 root 时通知与首页都会写明“未 root：仅后台回收，锁频不可用”。

## 游戏怎么识别

1. 前台应用 `ApplicationInfo.category == CATEGORY_GAME`（Android 8.0+）；
2. 包名关键词（`game` / `tmgp` / `mihoyo` / `genshin` / `pubg` / `unity` 等）；
3. 自定义名单：`SharedPreferences` 文件 `xse_brute`，键 `games`，逗号分隔包名。

游戏进程及其子进程 `renice -20` + `oom_score_adj -1000`，不被压制。

## 保护名单（永不动）

`init`、`ueventd`、`healthd`、`system_server`、`zygote`、`surfaceflinger`、`audioserver`、
`mediaserver`、`netd`、`installd`、`vold`、`lmkd`、`logd`、`servicemanager`、`keystore`、
`cameraserver`、`inputflinger`、`wificond`、`bluetooth`、`systemui`、`launcher`、`inputmethod`、
GMS/GSF、电话/蓝牙/NFC/设置/Provider、以及 XSE 自身。

## 已知限制

- 厂商内核可能把 `scaling_max_freq` 锁在温控上限，写了也会被内核改回；此时回读校验会失败并回滚，报告里如实计数。
- 部分机型 GPU 节点路径不同（尤其三星 Exynos / 麒麟），找不到节点就不写，不猜测。
- 深度挂起会冻结聊天、下载、音乐等后台；有未保存内容先保存。
- 暴力模式不替代散热，撞温度墙仍会降频。
- 无 root 的机器只能获得“后台回收”这一半能力，属硬件/系统限制。

## 安装包

| 文件 | 适用 | 大小 |
| --- | --- | --- |
| `XSE-Full-3.1.0.apk` | Android 7.0+ | 约 85 KB |
| `XSE-Lite-3.1.0.apk` | Android 4.4+ / 手表 / 电视 / 盒子 | 约 81 KB |

签名证书 SHA-256：`9e58b539133ab7a9ea0db93311ccc743bc9e5bdbf46e51fba3077b6263884276`，
可直接覆盖 2.4.x / 2.5.0 / 3.0.0 升级。
