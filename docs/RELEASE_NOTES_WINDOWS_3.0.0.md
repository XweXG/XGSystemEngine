# XSE Windows 3.0.0 · 内核级调度与硬件画像

3.0 把 Windows 端从「按进程调优先级」推进到「按硬件事实分核调度」，并把系统里那些
平时藏在电源选项和注册表里的调度参数做成可读、可写、可一键回滚的一屏。

## 这一版做了什么

### 1. 核心分档：P / E / LP-E 三级，无大小核也有兜底

- 走 `GetLogicalProcessorInformationEx` + `GetSystemCpuSetInformation` + 每核最高频率三条事实，
  按 `EfficiencyClass` 聚类后再用频率排序，识别 **性能核 / 能效核 / 低功耗能效核** 三档。
- 频率几乎相同的两组（±8%）改用 SMT 标志兜底判断，避免把 E 核当 P 核用。
- **无大小核设计的机型**（AMD 全大核、老 Intel、部分至强、虚拟机）自动进入 `兜底统一`：
  不绑核、跑全核，只做优先级、电源节流与 I/O 优先级，功能不缺失、不降性能。
- CPU Sets 不再只看 group 0，跨 group 枚举，**>64 逻辑处理器** 也能正确分核。

### 2. 指令集矩阵：L0–L4 五档，探测到就用得上

| 档 | 判据 | 代表能力 |
|---|---|---|
| L0 | 通用 | SSE2 基线 |
| L1 | SSE4.2 | SSE4.2 / AES-NI / SHA |
| L2 | AVX2 | AVX2 / FMA3 / BMI1-2 / GFNI / VAES |
| L3 | AVX-512 | F/DQ/BW/VL/VNNI |
| L4 | AMX | AMX-BF16 / AMX-INT8 |

判定同时检查 `XCR0`，操作系统没开 YMM/ZMM 状态时会如实报「限制原因」并降档，
不会出现「CPU 支持但用不了」的假档位。

### 3. 加速器清单：GPU + NPU 一起看

- 走 `Enum\PCI` 的 **Compute Accelerator 设备类**（`{f01a9d53-3ff6-48d2-9f97-c8a7004be10c}`）
  识别 Intel AI Boost / AMD XDNA / Qualcomm Hexagon 等 NPU，读 Display 类拿 GPU 与显存。
- 不依赖 DXGI/DXCore，Win7 起可用；识别到 NPU 时给出「AI 任务交给它、独显留给游戏」的提示。
- 游戏档会给目标进程写入 Windows 图形设置里的「高性能 GPU 首选」。

### 4. 内核级参数写入：改前存快照，改后可回滚

Windows 没有 sysfs，能写的是内核暴露的调度与电源策略。3.0 写入下列项，每项都
**读原值 → 存快照 → 写 → 回读校验 → 不一致自动回滚**：

| 项 | 位置 | 日常 | 游戏 | 极限 |
|---|---|---|---|---|
| 前台时间片优先 | `Win32PrioritySeparation` | — | 38 | 38 |
| 游戏任务 GPU 优先级 | MMCSS `Tasks\Games` | 8 | 8 | 8 |
| 游戏任务 CPU 优先级 / 调度类别 / I/O | MMCSS `Tasks\Games` | 6 / High / High | 同左 | 同左 |
| 系统响应优先前台 | `SystemResponsiveness` | — | 0 | 0 |
| 网络节流 | `NetworkThrottlingIndex` | — | 关闭 | 关闭 |
| 处理器最低状态 | `PROCTHROTTLEMIN` | — | 50% | 100% |
| 处理器最高状态 | `PROCTHROTTLEMAX` | — | — | 100% |
| 性能提升模式 | `PERFBOOSTMODE` | — | 开启 | 激进 |
| 核心停放 | `CPMINCORES` / `CPMAXCORES` | — | 禁用 | 禁用 |
| 散热策略 | `SYSCOOLPOL` | — | — | 主动 |

- 快照落在 `%LOCALAPPDATA%\XGSystemEngine\ktune-snapshot.tsv`，
  「恢复系统默认」逐项写回；回滚成功后清空快照，不会重复回滚。
- 需要重启才生效的项（网络节流）会在结果里单独标注。
- 未提权时不做任何写入，直接提示「右键以管理员身份运行」。

### 5. 界面：还是三件事，多了一个内核面板

- 简洁首页保持三张大卡片：**一键加速 / 清理空间 / 保持常用软件**。
  「一键加速」现在先走内核级一次性提速（电源 + 系统参数 + 本进程调度），失败才回退旧路径。
- 底部新增 **「内核面板 3.0」**：核心分档、指令集档位、NPU/GPU 清单、系统参数现状，
  以及日常 / 游戏 / 极限三档与「恢复系统默认」。
- 高级模式照旧保留概览 / 优化 / 应用加速 / 后台管理 / 存储治理 / 资源调度 / 安卓无线 / 设置。

## 兼容性

- Windows 7 / 8 / 8.1 / 10 / 11，x64。
- 无大小核、无 NPU、无 AVX2 的老机器全部走降级路径，不报错、不蓝屏、不锁死。
- CPU Sets 需要 Win10 1709+；更低版本自动退回掩码与优先级路径。

## 已知边界

- 极限档会锁高频，笔记本请留意温度与续航；桌面端更合适。
- Windows 不存在可写的「内核参数文件」，本版写入的是内核暴露的电源与调度策略接口，
  不涉及驱动、不打内核补丁、不注入系统进程。

## 校验和

构建完成后随 Release 附 `SHA256SUMS-Windows-3.0.0.txt`。

## 实机验证（i5-12600KF + RTX 4060 Ti / Win11 26200）

- 核心分档：双档混合 · P 6 核/12 线程 · E 4 核/4 线程，CPU Sets 12 + 4
- 指令集：L2 · AVX2 档（SSE2 / SSE4.2 / AVX / FMA3 / AVX2 / BMI1 / BMI2 / AES-NI / SHA / GFNI / VAES）
- 加速器：GPU NVIDIA GeForce RTX 4060 Ti，无 NPU（AI 负载走 GPU 更划算）
- 日常档：生效 3 项 / 已是目标 1 项 / 失败 0 项
- 极限档：生效 9 项 / 已是目标 4 项 / 失败 0 项（处理器最低状态为该电源方案未暴露项，已跳过）
- 回滚：全部恢复原值，0 失败，快照已清空

## 文件与校验

- `XSE-Setup-3.0.0-Win10-11.exe` — Win10/11 x64 安装包
- `XSE-Setup-3.0.0-Win7-8.exe` — Win7/8/8.1 安装包（.NET Framework 4.8 版）
- `XSE-Windows-Source-3.0.0.zip` — 完整源码（C++17 核心 + WPF 壳）
- `SHA256SUMS-Windows-3.0.0.txt` — 上述文件与主程序的 SHA-256
