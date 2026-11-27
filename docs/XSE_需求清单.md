# XG SYSTEM ENGINE（XSE）需求清单

> 记录方式：按用户口述顺序逐条追加，原意不改写、不合并。最后更新：2026-11-26

## 0. 项目基本信息

| 项 | 内容 |
|---|---|
| 正式全称 | XG SYSTEM ENGINE |
| 简称 | XSE |
| 工程标识 | `XGSystemEngine` / `xg_system_engine` |
| 规范基线 | **全新建制**，不继承《XG work规范.docx》，不引用其任何条目 |

## 1. 产品定位

- 面向 **Windows / Linux / Android** 三端，提供系统性能提升引擎
- 优化路径从**内核底层架构**切入，不做应用层"清理垃圾"式调优

## 2. Windows 端

- **交付形态**：`.exe` 可执行程序为主，能做多深做多深
- **能力边界**：纯 exe（管理员权限）覆盖约 80%；剩余 20% 必须签名内核驱动
- **驱动约束**：64 位 Windows 强制驱动签名，需 EV 证书 + 微软 Attestation/WHQL；**是否投入待拍板（D1）**
- **反作弊约束**：Vanguard / EAC / BattlEye 会拦截内核驱动与进程注入，引擎禁止 hook 游戏进程，只走系统级策略

纯 exe 已确认可触及的能力域：

1. **调度**：进程/线程优先级、I/O 优先级、CPU 亲和性、MMCSS 多媒体线程、系统计时器精度
2. **内存**：工作集裁剪、大页锁定、页面文件策略、`Memory Management` 内核参数、预取/压缩开关
3. **电源频率**：电源方案、`PERFBOOSTMODE`、核心 parking 下限、最大处理器状态、频率上限
4. **I/O**：预读深度、缓存策略、TRIM、文件 I/O 优先级提示
5. **GPU**：每应用 GPU 偏好、DXGI 低延迟队列、NVAPI / ADL / IGCL
6. **中断亲和**：MSI Affinity Policy 写注册表（重启生效）
7. **遥测**：ETW 采集 DPC/ISR 耗时、核心占用、温度功耗，闭环自适应

仅驱动可及：MSR 读写（锁频/锁压）、IRQ 优先级与 DPC 调度、页管理器内核策略、自定义调度器策略、cache/uncore 分区、文件系统过滤驱动。

## 3. Android 端

- **发布两个 APK**：Full（`com.xg.xse`，API 24+，手机/平板）与 Lite（`com.xg.xse.lite`，API 19+，老手机/手表/TV/盒子/车机），同一 release 密钥签名
- **启动即探测 root**：有 root → 自动进入 T2 深度优化；无 root → 自动降级 T1
- **厂商调度兼容（1.1.0）**：只读探测红魔破坏神、OPPO / 一加 X 模式、华为 / 荣耀性能模式等迹象；识别到高性能状态时保持原调度，只做内存补充，不硬编码私有组件、不叠加
- **自定义温控（1.1.0）**：两版均支持 35–55°C 用户上限并持久化；系统热保护优先，SEVERE/CRITICAL 不写，接近上限先撤 XSE 加成
- **Lite 多形态（1.1.0，仅轻量版）**：手表、圆屏、Android TV、电视盒子、车机、无触控、低内存；Manifest 可选 touchscreen/TV/watch/automotive/Leanback，声明 `LEANBACK_LAUNCHER`，D-pad 可聚焦
- **T2（root）**：`/sys` 节点写入、governor、cgroup v2（cpuctl / stune / cpuset、UClamp）、I/O 调度器、zRAM、LMK、VM 参数
- **T1（无 root）**：ADPF `setPerformanceHintSession`、Game Mode API、本进程 cgroup 提示、内存回收触发、线程亲和与优先级
- 实现要点：
  - root 探测：su 路径与 `su -v` 输出、Magisk / KernelSU / APatch 特征、SELinux 上下文
  - 特权通道走 **native helper**，不逐条调 shell
  - 开机自启：root 走 Magisk `post-fs-data` / `service` 脚本；无 root 走前台服务 + 电池优化白名单
  - 安全线：不越 thermal HAL 保护阈值；改动前快照，异常自动回滚
  - 机型档案按 SoC 指纹匹配（`ro.board.platform` / `ro.soc.model` + 内核版本），未识别机型走保守档
  - 分发：root 类工具不进 Google Play，走侧载/自有渠道

## 4. Linux 端

- 形态：内核模块 + 用户态 daemon + udev 规则；无签名限制

## 5. 三端必备：应用预热与后台压制（2026-11-26 追加）

### 5.1 应用预读 / 预启动（加速启动）

| 平台 | 可达手段 | 深度 |
|---|---|---|
| Windows | `PrefetchVirtualMemory` 把 exe/DLL 读入工作集；顺序读填 standby list；`CREATE_SUSPENDED` 预创建进程，点击即 resume；按历史启动序列预测触发 | 完整可做 |
| Linux | `readahead()` / `posix_fadvise(POSIX_FADV_WILLNEED)` 填 page cache；cgroup 内存保护保住缓存页；按 usage 预测触发 | 完整可做 |
| Android | `dex2oat` 按 `speed-profile` 预编译（需 root）；预读 APK/dex/oat 进 page cache；预创建 Activity 受系统限制 | 无 root 仅限自身可控范围，跨应用预热基本需 root |

统一策略：仅在**空闲 + 非电池低电量 + 内存余量达标**时预热；单次预热设 IO 配额上限，禁止抢占前台负载。

### 5.2 自动识别并关闭"不需要"的应用

- 判定方式：**用户偏好学习模型**，不是随机猜测
- 候选信号：前台停留时长、最近使用间隔、启动次数、用户主动划掉/强停次数、通知点击率、安装后从未打开、后台唤醒频率与资源占用
- 执行动作：先软关闭（正常退出），无响应再强停；对"被关掉后立刻自启"的应用设抑制窗口 + 退避，避免出现关掉—自启的循环
- 平台差异：
  - Windows：ETW 监听进程创建 → `WM_CLOSE` 或 `TerminateProcess`（更高权限进程需服务/驱动）
  - Linux：SIGTERM → SIGKILL；cgroup freezer；`cgroup.kill`
  - Android：`am force-stop` 仅 root 可用；**无 root 无法强停他人进程**，只能做后台限制引导

### 5.2.1 首次引导与偏好建模（2026-11-26 定稿）

**首次启动 → 三步问卷 → 建立初始模型 → 后续行为修正 → 设置内可随时改**

1. **第一步：使用强度**（单选或滑块）
   - 每天常用的应用数量档位、每天使用时长档位
   - 用途：决定预热池上限（Windows ≤8 个 / Android ≤10 个）与自动清理的激进程度
2. **第二步：常用应用**（从已安装应用列表勾选，可搜索）
   - 勾选项直接进**预热白名单**，权重最高
   - 数量超上限时提示"只能预热前 N 个，其余仅保留不清理"
3. **第三步：不需要的应用**（勾选"不常用 / 不想让它后台跑"）
   - 直接进**抑制名单**，不参与行为推断的二次判断
4. **允许跳过**：跳过则不使用问卷先验，纯靠行为学习，但默认走保守档（不主动强停）
5. **权重规则**：用户显式设置 > 行为推断；用户标注永不被静默覆盖
6. **设置内入口**：性能策略 → 常用应用 / 自动清理 / 学习灵敏度，支持随时增删改与一键恢复默认
7. **快捷标记**：应用管理列表中支持单条"常用 / 不用"标记，不必回设置页

### 5.3 调试与授权通道（2026-11-26 追加：用户明确允许使用）

**Windows：调试能力分两层**

| 层级 | 手段 | 解锁能力 | 代价 |
|---|---|---|---|
| W1 | 管理员 + `SeDebugPrivilege`（调试特权） | `TerminateProcess` 可强停绝大多数进程、读写他人进程内存、附加调试器 | 无额外代价，仅需提权 |
| W2 | 测试签名（`bcdedit /set testsigning on`）+ 关闭 Secure Boot | 未签名内核驱动可加载，绕开 EV 证书 | 桌面永久"测试模式"水印；**Vanguard 拒绝启动**；EAC/BattlEye 可能拒载 |
| W2′ | EV 证书 + 微软 Attestation/WHQL | 正式签名内核驱动，可兼顾深度与反作弊 | 证书成本 + 签名流程周期 |

结论：默认走 W1（零成本，自动关闭能力已足够）；W2 仅作为高级选项提供给不玩竞技游戏的机器（**待拍板 D6**）。

**Android：ADB 授权通道（不引入 Shizuku 第三方依赖，机制同源）**

- 权限来源：无线调试配对（Android 11+ 需手动输 6 位配对码），通过 adb 拉起 shell（uid 2000）身份进程，再 Binder 回主 APK
- 解锁能力：
  - `pm compile -m speed -f` 预编译 → 无 root 下真正实现启动加速
  - `am force-stop` → 自动关闭可真实执行
  - `appops set ... RUN_IN_BACKGROUND ignore`、`cmd deviceidle` → 后台压制
  - `dumpsys gfxinfo` → 帧数据采集（对接帧率显示需求）
  - 部分 `/sys` 可写（governor 等多被 root:root 0644 锁死，按机型实测）
- 安卓能力档位最终定为三级：**A0 纯 APK / A1 ADB 授权 / A2 root**，单 APK 内自动探测并选档

### 5.4 安全红线（本条强制）

- 通讯类（微信/QQ/短信/电话）、输入法、安全软件、支付类、闹钟/日历、无障碍服务，**一律不进关闭白名单**
- 系统关键进程、驱动宿主进程、反作弊服务，一律不动
- 关闭行为需可审计：保留 7 天操作日志，支持一键回滚与全局开关

## 6. 运行形态与厂商适配（2026-11-26 追加）

### 6.1 Windows 启动权限检测

- 启动即检测当前进程是否**已提权**（`TokenElevation` / `IsUserAnAdmin`）
- 未提权 → 明确提示"当前为普通权限，深度调优不可用"，并提供**一键以管理员身份重启**
- 已提权 → 进入完整能力档，功能性开关同步解锁
- 禁止静默失败：任何依赖提权的功能在未提权时必须置灰并说明原因

### 6.2 安卓：无线 ADB 为推荐路径

- 单 APK + 图形界面 + 无线调试（Wi-Fi ADB）三合一，用户装完 APK 即可在应用内完成配对
- 授权链断开（重启/换网）→ 引导快速重连，不允许"显示已优化但实际未生效"
- 状态标识必须真实反映当前档位：A2 / A1 / A0

### 6.3 预读策略的"最优方案"选择

- 判定输入：存储介质（NVMe / SATA SSD / HDD / eMMC）、可用内存、页面文件位置、历史启动频次、应用工作集大小
- 候选策略：S1 standby list 顺序预读 / S2 `PrefetchVirtualMemory` / S3 挂起预创建 / S4 常驻服务预热
- 选择规则：按介质与内存分档选策略；每次冷启动记录耗时，**收益 < 15% 或内存代价超阈值即自动降级/关闭**
- 硬上限：预热池 ≤ 可用内存 15%，预热 I/O ≤ 空闲带宽 30%

### 6.4 厂商微架构适配基线（已交付文档）

- 已产出《XSE 厂商微架构适配基线 v0.1》，覆盖 Intel / AMD / NVIDIA / 高通骁龙 / 联发科天玑的 CPU、GPU、NPU 架构与对应调优杠杆
- 核心结论：调优必须**先识别拓扑**（P/E 核、CCD/X3D、骁龙双超大核、天玑全大核三档），再选策略；未识别机型一律走保守档
- NPU 只用于"卸载后台 AI 负载 + 降常驻功耗"，不用于加速前台游戏

### 6.5 老硬件专项（2026-11-26 追加：老机型优先）

- 各家**老旧 CPU、GPU 必须单独做适配**，且老机型是重点收益对象，不能只服务新硬件
- 硬件分级：G0 现代（近 5 年）／G1 中期（5–8 年）／G2 老旧（8 年以上）／G3 临界（≤4GB 内存或纯 HDD）
- 关键差异：
  - 指令集按 CPUID 运行时分发（SSE2 / SSE4.2 / AVX2 三档），老 U 禁走 AVX2
  - Haswell/Broadwell 的 AVX 降频要主动回避
  - HWP 自 Skylake 起才有，老平台回退到电源方案 + 优先级
  - 12 代以前无 P/E 核与 Thread Director，落核切回"物理核优先、避 SMT 兄弟核"
  - Zen 2 以前 CPPC 不可靠；FX/Phenom 只做静态策略
  - Kepler 停更、Maxwell/Pascal 支持末期；GCN 走 legacy 驱动，ADLX 不可用；Intel Gen7/8 无 IGCL
  - HDD 放开顺序预读并保留 SysMain；≤8GB 内存必须收紧预读
- 老机型三铁律：**做减法优先**、**能力探测不做假设**、**保守档默认开启**

### 6.6 覆盖范围下限（2026-11-26 定稿）

- **Windows 最低覆盖 Windows 7 SP1（6.1.7601）**，且 Win7 永不安装内核驱动，只做用户态
  - 关键降级：静态链接 CRT（无 UCRT）、无 `PrefetchVirtualMemory` 走顺序预读、`SetProcessDPIAware` 替代 DPI Context、`PERFBOOSTMODE` 退化为处理器状态设置、ETW provider 逐个探测
- **Android 最低覆盖 Android 7.0（API 24）**，老机型同步适配
  - 老安卓限制：无无线调试配对（需 root 或电脑 `adb tcpip 5555`）、无 ADPF、无 Game Mode API、cgroup v1/v2 双套、需内置 `armeabi-v7a` 与 `arm64-v8a`
- 老机型（手机端）同样适用 G0–G3 分级与"做减法优先"

## 7. 继承自用户既有偏好（待确认是否并入 XSE，D5）

- 应用内显示当前游戏帧率：打开单个游戏显示该游戏帧率；同时打开多个游戏时显示**最顶层窗口**游戏的帧率
- 所有应用图标四周圆角化

## 8. 待拍板决策点

| 编号 | 决策点 | 状态 |
|---|---|---|
| D1 | Windows 内核驱动是否投入（EV 证书 + WHQL 成本） | 待定 |
| D2 | Linux 端交付顺序与范围 | 待定 |
| D3 | 无 root 安卓设备的能力档位 | **已定**：A0 纯 APK / A1 ADB / A2 root 三档自动选，ADB 档确认启用 |
| D4 | "用户不喜欢/不需要"的判定口径（阈值、观察期） | 待定 |
| D5 | 帧率显示与圆角图标是否纳入 XSE | 待定 |
| D6 | Windows 测试模式（未签名驱动）是否作为高级选项保留 | 待定 |
| D7 | Windows UI 壳的运行时方案 | **已定：方案 A**——net8.0-windows 为主，net48 兼容 Win7/8.1，同工程双目标编译 |

## 9. 变更记录

- 2026-11-26：建立清单；录入产品定位、三端形态、应用预热与后台压制需求
- 2026-11-26：追加调试/ADB 授权通道、管理员权限检测、预读策略选择、厂商微架构适配基线

## 交付状态（2026-11-26）

| 阶段 | 内容 | 落点 |
|---|---|---|
| M1 | 拓扑识别、策略预演、4 项可执行动作与回滚、WPF 双目标 | core/topology.cpp、policy.cpp、host/windows/XseShell |
| M2 | 预读执行器（Win7 降级）、应用加速、后台压制与保护名单 | core/preload.cpp、Features.cs OnPreload/OnSuppress |
| M3 | PE 导入表递归预热、启动计时、首启问卷、Linux 端、Android APK | core/preload.cpp、FirstRunWindow、linux/xse_linux.cpp、android/app |
| M4 | 自身开销预算（daemon 12 MB / 0.00% CPU）、资源路由（PDH 采样 + 让路/加速/GPU 首选） | daemon/main.cpp、core/router.cpp |
| M5 | 工作负载识别（大模型/视频/三维/游戏）、显存诊断、模型权重预热、按负载建议 | core/workload.cpp、core/preload.cpp preloadDataFile、UI 资源调度页 |

后续：P/E 核亲和、轻量定时器、Android A1 无线 ADB、Linux cgroup v2。

| M6 | P/E 核亲和（掩码划分、绑定/恢复、自动压核） | core/affinity.cpp、daemon/main.cpp、资源调度页 |
| M7 | 自动压核名单化、安卓无线 ADB、Linux cgroup v2 | cli/main.cpp、core/android.cpp、linux/xse_linux.cpp |

| M8 | EcoQoS 效率模式（Set/Query 双向、UI/CLI/守护接入） | core/affinity.cpp、资源调度页 |

| M9 | 安卓无线 ADB 面板（mDNS 发现 / 配对 / 连接 / 探查 / 应用） | 安卓无线页、core/android.cpp |

| M10 | 安卓优化项勾选（mask）+ mDNS 自动填址 | 安卓无线页、core/android.cpp |


| M11 | CPU Sets 软亲和（Win10 1709+、参数顺序修正、P12/E4 回读验证） | core/affinity.cpp、资源调度页 |
| M12 | 使用频率画像（7 类 0–5 分、自动勾选常用/不需要）、一键工作负载 4 项配置、daemon 读 profile | Config.cs、FirstRunWindow、cli/main.cpp、daemon/main.cpp |
| M13 | 工作集修剪（EmptyWorkingSet、218MB→0MB 实测） | core/capi.cpp、cli/main.cpp、资源调度页 |

| M14 | 低内存模式（启动后 8s / 空闲 30s 回收界面工作集，139.9MB→8.8MB / 92.6MB→3.6MB） | Config.cs、MainWindow.Features.cs、设置页 |
| M15 | 老架构自动优化（让路+EcoQoS+内存 LOW）、内存优先级 API/CLI/UI、负载配置 5 项 | core/affinity.cpp、daemon/main.cpp、cli/main.cpp |

| M16 | 按 PID 写 GPU 高性能偏好（0/1/2）、负载配置 6 项、UI 本进程 GPU 按钮 | core/router.cpp、core/capi.cpp、资源调度页 |
| M17 | 电源计划联动（高性能/平衡/节能/状态、自定义计划友好名）、守护补内存优先级 | core/power.cpp、cli/main.cpp、资源调度页 |

| M18 | 前台负载自动加速（--boost，游戏/视频/3D/大模型 → HIGH + CPU Sets P + GPU 高性能） | daemon/main.cpp |
| M19 | 名单预检跳过采样（空名单 0.061% CPU / 12MB，原 0.516%） | daemon/main.cpp |

| M20 | 守护单实例互斥、UI 守护面板（启动/停止/开机自启/Run 项，UI 自动化实测） | daemon/main.cpp、设置页 |
| M21 | 内存压力自动回收（--trim-mem 85，218.2MB→0MB 强制触发实测） | daemon/main.cpp |

| M22 | 全屏应用识别，未知程序名只要无边框全屏也自动加速（probeapp 实测 5 项） | daemon/main.cpp |
| M23 | 电源计划随负载联动，重负载切高性能、退出 3 轮恢复原计划（实测高→平衡） | daemon/main.cpp |
| M24 | 守护心跳文件 + UI 实时显示 CPU/内存/加速次数/电源（15 秒刷新） | daemon/main.cpp、设置页 |

| M25 | Windows 1.0.0 安装包（Win10/11 + Win7/8）、便携 ZIP、应用图标、安装/卸载实测 | installer/、dist/ |
| A3 | Android 标准版 v1.0.0（minSdk 24，24.5KB，170 方法） | android/full |
| A4 | Android 轻量版 v1.0.0-lite（minSdk 19，20.5KB，手表可选，143 方法） | android/lite |
| A5 | Android 1.1.0：厂商调度兼容、35–55°C 温控、Lite TV/盒子/车机多形态；Full 29,163 B/234 方法，Lite 29,163 B/225 方法 | android/full、android/lite |
| A6 | v1.1.0 发布：GitHub Release / 飞书 / 蓝奏云 / PPT / 视频同步 | dist、docs、发布会 |
