<div align="center">

<img src="docs/assets/hero.svg" alt="XG SYSTEM ENGINE" width="100%">

<br/>

![Version](https://img.shields.io/badge/Windows-3.1.1-3EE08F?style=flat-square)
![Android](https://img.shields.io/badge/Android-3.1.1-3DDC84?style=flat-square&logo=android)
![Platforms](https://img.shields.io/badge/Win7%20%7C%208%20%7C%2010%20%7C%2011%20%7C%20Android%204.4%2B-0078D4?style=flat-square&logo=windows)
![Footprint](https://img.shields.io/badge/idle-0.061%25%20CPU%20%C2%B7%2012MB-111111?style=flat-square)
![Telemetry](https://img.shields.io/badge/telemetry-zero-3EE08F?style=flat-square)

**把常用的三件事放在最前面，高级能力一个都不删。**<br>
一个 12MB 的 Windows 常驻守护，一套 Windows + Android 双端“打开就会用”的简洁首页。<br>
2.2 默认只显示三个大按钮，点「高级工具」才进入原来的完整面板。3.1.0 双端同步加入「暴力模式」：游戏运行时每 30 秒压制后台并把 CPU/GPU/显存频率拉到硬件上限，关闭后逐项还原。3.1.1 加固还原逻辑：只唤醒本会话挂起的进程，Android 把 30 秒扫描移出主线程并支持崩溃后恢复频率快照。

[下载发布版](https://github.com/XweXG/XGSystemEngine/releases/latest) ·
[源码结构](#源码结构) ·
[构建方法](#构建) ·
[English](#english)

</div>

---

## 一句话认识 XSE

XG SYSTEM ENGINE（简称 **XSE**）是一个面向 Windows 与 Android 的**轻量系统性能引擎**。它不注入游戏、不修改系统文件、不弹广告，也不靠“清理动画”制造效果；它只做一件更硬的事：

> **把操作系统的调度器、内存管理、GPU 偏好和电源策略，按你的真实负载重新排布。**

Windows 端是原生 C++17 引擎 + WPF 双目标界面，覆盖 **Win7–Win11**；Android 端是零第三方依赖的 Java 应用，标准版与轻量版分别约 **84.5KB / 80.5KB**（3.1.1）。轻量版扩展到手表、Android TV、电视盒子、车机等能侧载 APK 的设备。2.2 把双端默认界面改成普通人能看懂的简洁首页：电脑端「一键加速 / 清理空间 / 保持常用软件」，手机端同样三张大卡片；原来的 8 个 Windows 标签页和 Android 后台、存储、温控等功能全部收进「高级工具」，功能没有删除。Android 2.3 进一步按厂商调度做适配：ColorOS 潮汐/极光、一加风驰游戏内核、跨品牌 ColorOS 移植、HyperOS / OriginOS / MagicOS 以及 Android Go / TV 盒子 / 手表，XSE 不再用一套策略硬盖，避免叠加后更卡。Android 2.4 继续补异形屏和刷机兼容：折叠屏展开/合起、卷轴屏伸展、LG Wing 旋转、双屏设备会按新 Configuration 重建布局；Lineage / GSI / 已解锁 Bootloader 等自定义系统不再盲写 `/sys`。Android 2.4.1 再补 ColorOS 16 繁星编译器识别：只识别、不执行 dexopt / 不清 ART 编译缓存、不打断 Java 到硬件的融合编译链。Android 2.5.0 加刷机救援台：异形屏/副屏/输入法诊断、系统设置入口、副屏面板和可选应急键盘，专门给刷了自定义 ROM/GSI 的玩机用户。3.1.0 双端加入暴力模式：游戏前台时每 30 秒扫进程表，非游戏进程降优先级/限 E 核/EcoQoS/低内存优先级/回收工作集（可选深度挂起），CPU、GPU 核心、显存/DDR 频率拉到硬件上限；关闭时唤醒进程并按快照还原频率。无 root 的 Android 只做系统允许的后台回收，明确标注锁频不可用，不伪装成功。3.1.1 加固：Windows 记录挂起 PID、AC/DC 分开快照、只还原实际锁过的 GPU 项；Android 记录冻结 PID、扫描移入后台线程、崩溃后恢复频率快照。

---

## 为什么值得试

- **常驻几乎无感**：空名单待机实测 **0.061% CPU / 12.0MB 工作集**，比很多“优化软件”的托盘图标还轻。
- **不是假优化**：CPU Sets 软亲和、P/E 核调度、EcoQoS 效率模式、内存优先级、工作集修剪、GPU 高性能偏好、电源计划联动，全部是真实 Win32 调用，并带回滚快照。
- **后台可逆冻结**：`NtSuspendProcess` 挂起而不是结束进程；前台、可见窗口、音频、I/O 活跃、系统组件、开发工具默认保护；退出或异常重启后按 `pid + 创建时间` 恢复，避免 PID 复用误恢复。
- **老设备优先**：没有大小核的老 CPU 自动走“让路”分支；8GB 及以下设备可开低内存模式；Android 轻量版专门为 4.4+ 老机、手表、TV、盒子和车机做了单 Activity、无动画、无库裁剪。
- **厂商调度不打架**：ColorOS 15+ 潮汐/极光、一加风驰游戏内核、HyperOS / OriginOS / MagicOS、红魔“破坏神”、华为 / 荣耀性能模式等，XSE 只做只读识别；识别到厂商已接管调度就保持原策略，只做框架层内存补充，避免叠加后反而降频。非 OPPO 硬件刷 ColorOS 的移植机不盲写 `/sys`，低内存 TV 盒子 / 手表跳过深清理。
- **异形屏不写死**：折叠屏展开/合起、卷轴屏伸展、LG Wing 旋转、双屏设备按新 Configuration 重建布局；大屏加留白，普通手机横竖切换不盲目重建。自定义 ROM / GSI / 已解锁 BL 只保留系统调度，不盲写 `/sys`。
- **繁星编译器不抢编译**：ColorOS 16+ 识别繁星编译器，保留 Java→硬件融合编译链；不跑 dexopt、不清 ART 编译缓存、不写 governor、不丢页缓存。
- **刷机后异形屏救援**：折叠/滑盖/卷轴/双屏刷机后可打开救援台看屏幕、铰链、副屏和输入法状态；副屏面板可测试输入，另带一个默认关闭、仅英文数字、无联网的应急键盘。缺失 HAL 不假装能修。
- **温控优先**：温度上限用户可自定义 35–55°C，但系统热保护永远优先；接近上限先撤掉 XSE 加成，严重热状态直接不写。
- **零遥测；权限最小化**：Windows 侧没有联网模块；Android 2.5.0 仅申请 `FOREGROUND_SERVICE`、`POST_NOTIFICATIONS`、`PACKAGE_USAGE_STATS` 三项权限，不申请全盘存储、无障碍或设备管理员。
- **可验证**：每个数字都有实测口径，源码、构建脚本、安装包校验和一起发布。

---

## 界面

![XSE Windows 简洁首页](docs/assets/screenshot-simple-2.2.0.png)

> Windows 2.2 默认首页：只有三张大卡片。「一键加速」会真的切换电源计划与前台优先级；「清理空间」需要第二次点击才会删除；「保持常用软件」会开启后台冻结 / 整理，不把所有后台都强行保活。

![XSE Windows 高级工具](docs/assets/screenshot-advanced-2.2.0.png)

> 点「高级工具」进入原来的完整面板：概览 / 优化 / 应用加速 / 后台管理 / 存储治理 / 资源调度 / 安卓无线 / 设置。点「回到简洁版」即可返回。

---

## 下载

> GitHub Releases 是主发布；飞书云盘是同步备份。Windows 3.1.1 标签 [`v3.1.1-windows`](https://github.com/XweXG/XGSystemEngine/releases/tag/v3.1.1-windows)，Android 3.1.1 标签 [`v3.1.1-android`](https://github.com/XweXG/XGSystemEngine/releases/tag/v3.1.1-android)。校验和见 [`dist/SHA256SUMS-Windows-3.1.1.txt`](dist/SHA256SUMS-Windows-3.1.1.txt) 与 [`dist/android-3.1.1/SHA256SUMS-Android-3.1.1.txt`](dist/android-3.1.1/SHA256SUMS-Android-3.1.1.txt)。

| 平台 | 文件 | 大小 | 适合谁 |
|---|---|---:|---|
| Windows 10 / 11 x64 | [`XSE-Setup-3.1.1-Win10-11.exe`](https://github.com/XweXG/XGSystemEngine/releases/download/v3.1.1-windows/XSE-Setup-3.1.1-Win10-11.exe) | **3.42 MB** | 大多数 Windows 用户，自带 .NET 8，当前用户安装，不需要管理员 |
| Windows 7 / 8.x x64 | [`XSE-Setup-3.1.1-Win7-8.exe`](https://github.com/XweXG/XGSystemEngine/releases/download/v3.1.1-windows/XSE-Setup-3.1.1-Win7-8.exe) | **3.26 MB** | 老系统，需要 .NET Framework 4.8 + UCRT（KB2999226） |
| Android 标准版 3.1.1 | [`XSE-Full-3.1.1.apk`](https://github.com/XweXG/XGSystemEngine/releases/download/v3.1.1-android/XSE-Full-3.1.1.apk) | **86.6 KB** | Android 7.0+ 手机 / 折叠屏 / 平板 / 卷轴屏，异形屏 + 刷机救援 + 应急键盘 |
| Android 轻量版 3.1.1 | [`XSE-Lite-3.1.1.apk`](https://github.com/XweXG/XGSystemEngine/releases/download/v3.1.1-android/XSE-Lite-3.1.1.apk) | **82.5 KB** | Android 4.4+ 老手机 / 手表 / TV / 盒子 / 车机 / 异形屏 |

Windows 3.1.1 源码包：[`XSE-Windows-Source-3.1.1.zip`](https://github.com/XweXG/XGSystemEngine/releases/download/v3.1.1-windows/XSE-Windows-Source-3.1.1.zip)。Android 3.1.1 源码包：[`XSE-Android-Source-3.1.1.zip`](https://github.com/XweXG/XGSystemEngine/releases/download/v3.1.1-android/XSE-Android-Source-3.1.1.zip)。完整交付说明见 [`XSE-3.1.1-交付说明.md`](docs/XSE-3.1.1-交付说明.md)。

### 蓝奏云镜像

> 3.1.1 以 GitHub Releases 与飞书云盘为主，暂不新增蓝奏云镜像。以下是仍可用的旧版镜像。

Android 1.1.0（旧版，保留）：

- 标准版 APK：`https://wwayi.lanzoum.com/iV6Z74hhokeh`，密码 `6gj5`
- 轻量版 APK：`https://wwayi.lanzoum.com/ikOhS4hhokib`，密码 `9d9b`

Windows 1.0.0（旧版，保留）：

- Win7/8 安装：`https://wwayi.lanzoum.com/ie1be4hdvsva`，密码 `b60r`
- Win10/11 安装：`https://wwayi.lanzoum.com/iR8qO4hdvt5a`，密码 `7bbc`
- Win7/8 便携：`https://wwayi.lanzoum.com/iJs094hdvt8d`，密码 `9tbt`
- Win10/11 便携：`https://wwayi.lanzoum.com/i3tfj4hdvv0h`，密码 `5w68`
- SHA256 校验：`https://wwayi.lanzoum.com/iIr044hdvv1i`，密码 `arhd`
- 安装说明：`https://wwayi.lanzoum.com/iv1Tv4hdvv2j`，密码 `f83v`

### 发布会材料

- [XSE v1.1.0 Keynote PPT](https://github.com/XweXG/XGSystemEngine/releases/download/v1.1.0/XSE-v1.1.0-Keynote.pptx)
- [XSE v1.1.0 成片 MP4（2:28 / 1080p60）](https://github.com/XweXG/XGSystemEngine/releases/download/v1.1.0/XSE-v1.1.0-Keynote.mp4)

### 30 秒上手

**Windows**

1. 下载对应安装包，双击；Win10/11 版默认装到 `%LOCALAPPDATA%\Programs\XGSystemEngine`，不需要管理员。
2. 打开后就是「XG 电脑助手」：点「一键加速」→ 点「清理空间」→ 点「保持常用软件」，三件事都有明确结果。
3. 清理空间第一次是扫描，按钮会变成「确认清理 X MB」，**第二次点击才删除**；桌面、下载、文档、照片不会动。
4. 要改高级选项，点右上角「高级工具」，进入原来的 8 个标签页；点「回到简洁版」返回。

**Android**

```bash
adb install -r XSE-Full-2.2.0.apk      # 标准版，包名 com.xg.xse
adb install -r XSE-Lite-2.2.0.apk      # 轻量版，包名 com.xg.xse.lite
```

两版包名不同，可以同时安装。打开后先点「一键加速 / 清理空间 / 保持常用软件」；后台、存储、温控等入口在默认折叠的「高级工具」里。**如果装过旧的 `com.xg.xse` 调试包，请先卸载再装标准版**，签名不同不能直接覆盖。

---

## 实测数据

> 测试机：i5-12600KF（6P + 4E / 16 线程）、16GB、Windows 11 x64。数字是单机实测，用于说明量级，不代表所有硬件。

| 场景 | 结果 | 口径 |
|---|---:|---|
| 守护进程空名单待机 | **0.061% CPU · 12.0MB** | 16 秒采样，名单程序均未运行，跳过 PDH/GPU 采样 |
| Win10/11 界面启动 10 秒 | **7.2MB** | 安装版，低内存模式触发后 |
| Win7/8 net48 界面启动 10 秒 | **4.1MB** | 同一台机器兼容性测试 |
| 工作集修剪 | **218.1MB → 0MB** | `EmptyWorkingSet`，进程仍存活 |
| 内存压力回收 | 67% 压力下回收 1 个后台进程 | `--trim-mem 1` 强制触发验证 |
| 大文件预热 | **157MB / 13ms** | `PrefetchVirtualMemory` |
| P/E 核 CPU Sets | P 组 **12** / E 组 **4** | 本机回读 |
| Android 标准版 | **45,547 B** | `classes.dex` 66,668 B，静态量化 |
| Android 轻量版 | **41,451 B** | `classes.dex` 54,812 B，静态量化 |

**Android 的边界要说清楚**：当前没有连接真机，也没有可用模拟器，所以只给出 APK / dex 的静态量化；**PSS、冷启动、后台冻结行为没有实测数字**。接上设备或提供可用 `adb` 后可以补测，不会拿估算冒充实测。

---

## 它到底做了什么

### 1. 一键工作负载，不是“优先级 +1”

`xse_cli --profile game|video|llm|3d|office <pid>` 一次完成 **6 项**：

- 进程优先级（HIGH / BELOW_NORMAL）
- P/E 核亲和（软亲和，不硬砍多线程）
- CPU Sets（Win10 1709+，P 组 / E 组 / 清除）
- EcoQoS 效率模式（进 / 出）
- 内存优先级（LOW / NORMAL）
- GPU 高性能偏好（写 `HKCU\Software\Microsoft\DirectX\UserGpuPreferences`）

实测同一进程六项均返回 `6/6 项已生效`。游戏 / 大模型走 P 核 + HIGH；剪辑 / 3D 恢复全核；办公 / 后台走 E 核 + 让路 + EcoQoS。

### 2. 前台全屏识别，改名游戏也能加速

守护进程 `--boost` 只盯前台窗口：命中游戏 / 视频 / 3D / 大模型关键词，**或者窗口是无边框 / 独占全屏**，就自动执行 HIGH、CPU Sets P 组、退出 EcoQoS、内存 NORMAL、GPU 高性能。同一个 PID 只执行一次，避免反复写。

浏览器、Explorer、GameBar、编辑器、豆包在排除名单里，避免把网页全屏误判成游戏。

### 3. 低内存模式：界面自己也会“让路”

`lowmemory=1` 默认开启：启动 8 秒强制回收一次，之后每 30 秒仅在窗口最小化或空闲 ≥5 秒且工作集 >40MB 时回收。实测 net8 版从启动初期的 139.9MB 降到 **8.5MB**；net48 版降到 **3.6MB**。回收后切回页面会按需回升，不是假死。

### 4. 老 CPU 也有专门分支

没有大小核的老架构不强行绑核：`BELOW_NORMAL + I/O 最低 + EcoQoS + 内存优先级 LOW`，让后台真的让路；混合架构才绑 E 核。`--legacy` 可强制验证老架构分支。

### 5. 守护进程的“自律”

- 单实例互斥体，重复启动直接退出，不会多份采样。
- 每轮先用 Toolhelp 检查名单程序是否运行；一个都没开就跳过 PDH/GPU 枚举。
- 内存压力 ≥ 阈值才回收，且只回收名单里无可见窗口的后台进程。
- 电源计划随负载联动：重负载切高性能，退出 3 轮后恢复**原来的**计划。
- 心跳文件原子落盘，UI 每 15 秒显示 CPU、工作集、系统内存、加速次数、当前电源。

### 6. Windows 后台生态治理

不是“一键杀进程”，而是把后台分成可解释、可逆的几类：

- **分类**：前台、可见窗口、音频占用、I/O 活跃、受保护、深度后台、已冻结、后台驻留。
- **冻结**：`NtSuspendProcess` 可逆挂起，`NtResumeProcess` 恢复；进程仍然存在，未保存数据不丢。
- **整理**：EcoQoS、低内存优先级、`EmptyWorkingSet`、移出 P 核 / CPU Sets，不结束进程。
- **安全边界**：系统目录、前台及前台子进程、可见窗口、正在播放音频、I/O ≥ 约 96KB/s、浏览器内核、聊天支付、输入法、云同步、开发工具、无路径权限的进程不自动冻结。
- **自动托管**：默认开启，默认 5 分钟空闲、均衡策略；同一轮最多冻结 2 / 4 / 8 个（保守 / 均衡 / 激进）。
- **恢复**：手动恢复、退出时统一解冻；异常退出后下次启动读取 `bg-frozen.txt`，按 `pid + 创建时间` 核对后恢复，避免 PID 复用误恢复。
- **实测**：手动冻结 / 恢复、强杀后异常恢复均已在本机验证；3 分钟阈值下自动冻结实际触发并挂起后台进程，测试中发现的抖音、NVIDIA Overlay、Unity Hub、MuMu、XGWorkShell 等已加入保护名单并复验不再列为候选。

### 7. Android：小到可以塞进手表

| | 标准版 | 轻量版 |
|---|---|---|
| 包名 | `com.xg.xse` | `com.xg.xse.lite` |
| 最低系统 | Android 7.0 / API 24 | Android 4.4 / API 19 |
| APK | 37,355 B | 33,259 B |
| dex | 48,328 B | 44,084 B |
| 方法数 | 302 | 305 |
| 界面 | Material 深色、完整功能 + 后台生态卡 | 单 Activity、Holo、无动画、关闭硬件加速 + 后台弹窗 |
| 形态 | 手机 / 平板 | 手机 / 平板 / 手表 / TV / 盒子 / 车机 / 无触控设备 |
| 调度 | 厂商兼容优先，AOSP 只走 schedutil | 厂商兼容优先，老设备走 interactive / ondemand |
| 温控 | 自定义上限 35–55°C | 自定义上限 35–55°C，无电池温度时降级 |
| 后台冻结 | root：`am set-inactive` + standby bucket | root：同一套；无 root 只读 |
| 权限 | **0 个** | **0 个** |

轻量版不再只是“手表版”：Manifest 已把 touchscreen、TV、watch、automotive、Leanback 全部设为可选，并声明 `LEANBACK_LAUNCHER`；UI 会识别手表/圆屏、TV/盒子、车机、无触控和低内存设备，遥控 D-pad 可直接聚焦主按钮。标准版仍专注手机/平板，不铺开多形态。

---

## 技术底座

```text
┌────────────────────────────────────────────────────────────┐
│  WPF 双目标 UI (net8 / net48)   ·   xse_cli   ·   xse_daemon │
└───────────────────────────┬────────────────────────────────┘
                            │ C ABI (xse_core.dll)
┌───────────────────────────▼────────────────────────────────┐
│  XSE Core · C++17 · 全静态链接 · 无托管运行时依赖            │
│  topology  policy  route  preload  power  affinity  capi    │
└───────────────────────────┬────────────────────────────────┘
                            │ Win32 / PDH / registry
┌───────────────────────────▼────────────────────────────────┐
│ CPU Sets · P/E affinity · EcoQoS · Memory Priority          │
│ EmptyWorkingSet · PrefetchVirtualMemory · GPU Preference    │
│ PowerSetActiveScheme · Toolhelp · GlobalMemoryStatusEx      │
└────────────────────────────────────────────────────────────┘
```

- **无驱动、无内核模块**：全部用户态 Win32 调用，卸载即走。
- **可回滚**：电源计划、优先级、亲和、CPU Sets 在执行前记录快照；「全部回滚」逐条还原。
- **双目标 UI**：同一套 WPF 代码，net8 自带运行时（Win10/11），net48 兼容 Win7/8。
- **命令行可脚本化**：`xse_cli --topology`、`--profile`、`--trim`、`--power`、`--route`、`--cpusets` 等。

---

## 源码结构

```text
XGSystemEngine/
├─ core/                    # C++17 引擎：拓扑、策略、路由、预热、电源、亲和
├─ cli/                     # xse_cli 命令行
├─ daemon/                  # xse_daemon 常驻守护
├─ host/windows/XseShell/   # WPF 双目标界面 + 应用图标
├─ android/
│  ├─ full/                 # 标准版源码（API 24+）
│  ├─ lite/                 # 轻量版源码（API 19+，手表可选）
│  ├─ keystore/             # 本地签名密钥，不进入公开仓库
│  └─ build_apk.sh          # 无 Gradle 构建脚本
├─ installer/               # Inno Setup 脚本
├─ docs/                    # 架构、需求清单、技术档案、发布素材
├─ dist/                    # 本地打包产物（大文件不入库）
└─ CMakeLists.txt
```

> `android/app/` 是早期 A0/A2 单版本历史源码，已被 `android/full` 与 `android/lite` 取代，保留作参考。
> `android/keystore/` 已被 `.gitignore` 排除；公开仓库不包含签名私钥。

---

## 构建

### Windows

```powershell
cmake -S . -B build -G Ninja `
  -DCMAKE_CXX_COMPILER='D:\XG-GFX\tools\mingw\mingw64\bin\g++.exe' `
  -DCMAKE_MAKE_PROGRAM='D:\XG-GFX\tools\mingw\mingw64\bin\ninja.exe'
cmake --build build

cd host\windows\XseShell
dotnet publish -c Release -f net8.0-windows -r win-x64 --self-contained true `
  -o ..\..\..\dist\win10-11-2.2.0
dotnet publish -c Release -f net48 -o ..\..\..\dist\win7-8-2.2.0
```

发布后把 `build\xse_cli.exe`、`build\xse_daemon.exe`、`build\xse_core.dll` 复制到对应 `dist` 目录。安装包用 Inno Setup 编译 `installer\XSE-Win10-11.iss` / `XSE-Win7-8.iss`，输出到 `dist\installer`。

### Android（Linux + JDK 17 + Android SDK 33）

```bash
cd android
./build_apk.sh
```

脚本走 `javac → d8 → aapt2 link → zip classes.dex → zipalign → apksigner`，不依赖 Gradle。签名密钥只在本地使用，不随公开源码发布。

---

## 兼容性与已知边界

| 项目 | 状态 |
|---|---|
| Windows 7 SP1 / 8.x | 安装包与 net48 UI 已构建；需要 .NET Framework 4.8 + UCRT（KB2999226）；未在真实 Win7 机器上做长测 |
| Windows 10 / 11 | 安装、启动、后台冻结/恢复、异常恢复实测通过；CPU Sets 需 Win10 1709+ |
| GPU 高性能偏好 | 仅 Win10 1803+ 的 DirectX 用户 GPU 偏好支持 |
| Android | 双 APK 已编译、签名、静态校验；无真机/模拟器，PSS、冷启动与 `am set-inactive` 实际行为未测 |
| Linux | 源码保留；当前云主机 `/sys/fs/cgroup` 只读，cgroup 优化未做真机验证 |
| 内核驱动 | 未做，也不在本版本计划内；全部用户态实现 |

**不承诺的事**：不保证所有游戏/反作弊环境都兼容；不做“清理注册表”“删除文件”这类不可逆操作；不把单机测试数字当成所有硬件的保证。

---

## 安全与隐私

- **Windows 无联网模块**，不收集硬件指纹、不上传日志。
- **Android 零 `uses-permission`**：没有 INTERNET、没有存储、没有电话状态权限，应用在系统层面就无法联网或读文件。
- 不写系统目录、不改系统文件、不注入第三方进程；只调用公开 Win32 API 与 Android 运行时命令。
- 所有可逆操作先记录快照；卸载删除安装目录和卸载项。
- 安装包未做 EV 代码签名，首次运行可能出现 SmartScreen“未知发布者”；介意可从源码自行构建。

---

## 常见问题

**Q：为什么 Win10/11 安装包 49MB，Win7 才 2.9MB？**  
Win10/11 版是 net8 自包含单文件，把 .NET 运行时一起打包；Win7 版依赖系统已装的 .NET Framework 4.8，所以体积小。

**Q：需要管理员吗？**  
界面和只读识别不需要；电源方案、部分进程操作、后台冻结/恢复、清 standby 等需要管理员。UI 会在普通权限下明确标注限制，不会假装成功。

**Q：会误杀进程吗？**  
不会主动杀进程。后台管理页的“冻结”是可逆挂起，“整理”不结束进程；只有“结束选中”会要求二次确认。受保护名单包含系统关键进程、输入法、微信/QQ/支付宝、Vanguard/EAC/BattlEye/ACE 反作弊，以及前台、可见窗口、音频、I/O 活跃和开发工具。

**Q：Android 为什么要两个版本？**  
标准版面向 API 24+，功能完整；轻量版面向 API 19+ 老机、手表、TV、盒子和车机，裁到单 Activity、无动画、无第三方库、约 33KB。轻量版才会做多形态 UI 与遥控适配，标准版不铺开。

**Q：Android 后台冻结会永久挂起应用吗？**  
不会。root 模式使用 `am set-inactive` / standby bucket，属于系统 inactive 语义，不是 `SIGSTOP`；用户再次启动应用时由系统恢复。无 root 时只读扫描，不申请任何权限。

**Q：为什么没有 Android 运行内存数据？**  
当前测试环境没有安卓真机，也没有 KVM，无法跑模拟器。只发布可验证的包体与 dex 数据；接设备后可补 PSS/冷启动。

---

## Roadmap

- [ ] Android 真机 PSS / 冷启动 / 手表流畅度实测
- [ ] Android 真机验证 `am set-inactive` / standby bucket 与自动冻结恢复
- [ ] Windows 自动冻结完整等待与 OEM 兼容测试
- [ ] Windows 服务化守护（可选，替代 HKCU Run）
- [ ] Linux cgroup v2 在可写环境真机验证
- [ ] 更细的 GPU / NPU 负载识别
- [ ] 一键回滚的图形化快照管理

---

## English

**XSE (XG SYSTEM ENGINE)** is a lightweight, cross-platform performance engine for Windows and Android. It does not inject games, delete system files, show ads, or collect telemetry. It tunes what actually matters: CPU Sets, P/E-core affinity, EcoQoS, memory priority, working-set trimming, GPU preference, and power plans — all through documented Win32 APIs, with rollback snapshots.

- Idle daemon: **0.061% CPU / 12MB working set** (single-machine measurement).
- Windows 7–11, x64. Android 4.4+ standard and **~37KB / 33KB** editions for old phones, watches, Android TV, TV boxes and cars.
- Background ecosystem: classify foreground / visible / audio / I-O / protected / deep background; reversible `NtSuspendProcess` freeze, EcoQoS tidy, and crash-safe resume by `pid + creation time`.
- Vendor-aware: detects RedMagic / OPPO / OnePlus / Huawei / Honor high-performance hints and avoids stacking on top of them.
- User-set temperature ceiling (35–55°C), with system thermal protection always taking priority.
- Zero telemetry. Zero Android permissions. Fully user-mode, no kernel driver.
- Source, build scripts, installers, APKs, and SHA-256 checksums are published together.

If XSE makes your old machine feel younger, a **Star** helps more people find it.

---

<div align="center">

**XG SYSTEM ENGINE · Windows 2.2.0 / Android 2.2.0**<br>
Made for the machines you already own.

</div>




