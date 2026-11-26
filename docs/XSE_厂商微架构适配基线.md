# XSE 厂商微架构适配基线 v0.1

> 用途：把"厂商架构特性"翻译成 XSE 可执行的调优动作。每条动作必须能落到具体接口，落不到的写"需实测"，不写空话。
> 编制日期：2026-11-26

---

## 一、统一抽象模型

XSE 不按厂商写五套逻辑，而是先抽象出**五类可调资源**，再按厂商微架构映射到不同杠杆：

| 资源面 | 可调对象 | 目标 |
|---|---|---|
| 算力调度 | 核心类型选择、频率、优先级、亲和性 | 前台任务落在最合适的核上 |
| 缓存与内存 | L2/L3 命中、工作集、页缓存、内存带宽 | 减少访存停顿 |
| I/O 与存储 | 队列深度、预读、调度器 | 冷启动与加载提速 |
| 功耗与散热 | 功耗墙、boost 策略、温度墙 | 维持可持续高频，而非瞬时冲刺 |
| 专用加速器 | NPU / 媒体引擎 / 光追单元 | 把负载从通用核卸载走 |

**三层控制面**（决定"能做多深"）：

- **L1 策略面**（全平台可用）：电源方案、优先级、亲和性、预读、缓存策略
- **L2 特权面**（管理员/ADB/root）：MSR、/sys、cgroup、驱动厂商 API
- **L3 内核面**（签名驱动/内核模块）：调度器策略、IRQ/DPC、页管理器

---

## 二、Intel（x86 桌面/移动）

### 架构要点

- **性能混合架构**：P-core 追求高 IPC 与高睿频，支持超线程；E-core 以能效和多线程吞吐为目标，四个一组共享 L2。
- **Thread Director**：硬件级遥测，以纳秒精度监控每线程指令组合与核心状态，向操作系统输出"工作负载类别 + 性能分 + 能效分"，由 OS 调度器决定落核，硬件本身不直接搬线程。
- **缓存层次**：P-core 独享 L2，E-core 簇共享 L2，全核共享 L3（Ring/LLC）。
- **功耗管理**：HWP（Hardware P-States）接管 DVFS，PL1/PL2/PL4 多级功耗墙，Tau 决定 PL2 维持时长。

### 可执行杠杆

| 动作 | 接口 | 说明 | 风险 |
|---|---|---|---|
| 开启 HWP / Speed Shift | `IA32_PM_ENABLE`(0x770)、`IA32_HWP_REQUEST`(0x774) | 让硬件自主调频，比 OS 轮询快一个量级 | 需驱动或厂商工具 |
| 设置 EPP（能效偏好） | Windows 电源方案 / Linux `energy_performance_preference` | 性能模式给 `performance`，续航给 `balance_power` | 过低 EPP 会拉高温 |
| 放开 PL1/PL2 | `MSR_PKG_POWER_LIMIT`(0x610)、`MSR_RAPL_POWER_UNIT`(0x606) | 笔记本需受 EC/BIOS 约束，不能盲调 | 触发降频或供电保护 |
| 核心 parking 下限 | `powercfg` CPMINCORES | 游戏/编译场景把 parking 关掉 | 闲置功耗上升 |
| Boost 策略 | `PERFBOOSTMODE` | 桌面可设 aggressive | 笔记本散热吃不消 |
| Uncore/ring 频率 | `MSR_UNCORE_RATIO_LIMIT`(0x620) | 内存敏感型负载收益明显 | 需驱动 |
| 线程落核 | 亲和性 + 优先级 + QoS | 尊重 Thread Director 提示，别硬钉 E-core | 硬钉会毁掉单线程性能 |
| 中断亲和 | MSI Affinity Policy（注册表） | 网卡/显卡中断绑到非游戏核 | 重启生效，配错会掉帧 |

**反模式**：把游戏主线程强行绑到 E-core、全核锁死最高频、关闭 C-State 却不处理散热——这三条在混合架构上都是负优化。

---

## 三、AMD（Zen 5 / Zen 5c）

### 架构要点

- **Chiplet 结构**：CCD 含 8 核与 32MB L3，跨 CCD 通信走 Infinity Fabric，延迟高于片内。
- **3D V-Cache**：二代把 64MB 缓存裸片放在核心**下方**，单 CCD 达 96MB L3；双 CCD 的 X3D 型号只有一颗 CCD 带堆叠缓存，另一颗频率更高。
- **调度依赖软件**：3D V-Cache Performance Optimizer 驱动 + PPM Provisioning 驱动，通过 CPPC "preferred core" 标记把游戏线程导向带缓存的 CCD，并把另一颗 CCD 的核 park 掉。
- **功耗与频率**：Precision Boost 2 受 PPT/TDC/EDC 三墙约束，Curve Optimizer 做逐核降压。

### 可执行杠杆

| 动作 | 接口 | 说明 |
|---|---|---|
| 识别 CCD 拓扑 | `core id` / `physical id` / CPPC 排名 | X3D 机型必须把前台线程钉在带缓存那颗 CCD |
| preferred core 利用 | Windows CPPC / Linux `amd_pstate` preferred core | 单线程任务优先吃最高体质核 |
| EPP 调节 | `amd-pstate-epp`、`energy_performance_preference` | Linux 上比 `acpi-cpufreq` 更细 |
| 功耗墙 | PBO 的 PPT/TDC/EDC | 只调 PPT 收益最快，但散热必须跟上 |
| 逐核降压 | Curve Optimizer | 收益大、风险高，必须逐核验证稳定性 |
| 内存与 FCLK | EXPO + FCLK 1:1 | DDR5-6000 + FCLK 2000 是甜点，超过就分频掉性能 |
| CCD park | PPM Provisioning | 游戏时 park 非缓存 CCD，省电且降延迟 |

**反模式**：在双 CCD X3D 上不做拓扑识别就按"全核平均"调优——结果是一半线程跑在没缓存的 CCD 上，帧率反而不如默认。

---

## 四、AMD 集显 / RDNA 4

- **RDNA 4**：统一计算单元，第三代光追加速器（光追吞吐 2×），第二代 AI 加速器支持 FP8/INT4。
- 调优点：驱动侧功耗上限、显存频率与电压曲线、电源效率模式；Windows 走 ADLX SDK，Linux 走 `amdgpu` 的 `pp_od_clk_voltage` / `power_dpm_force_performance_level`。
- **现实约束**：集显与 CPU 共享功耗预算与内存带宽，拉高 GPU 频率必然挤压 CPU 睿频。XSE 的策略必须是**总预算分配**，不是两边各拉各的。

---

## 五、Intel 显卡（Xe / Arc）

- **Xe-core** 内含向量引擎，Arc 独显具备 **XMX（Xe Matrix Extensions）** 矩阵单元，XeSS 超分就靠它；无 XMX 的竞品退回 DP4a。
- 世代：Alchemist（Xe-HPG）→ Battlemage（Xe2）→ Celestial（Xe3）。
- 调优点：IGCL（Intel Graphics Control Library）可读功耗、温度、频率并设定上限；驱动内 "Application Optimal Mode" 逐游戏配置。
- **注意**：Arc 的驱动开销对 DX9/DX11 老游戏不友好，逐游戏配置比全局强拉更有效。

---

## 六、NVIDIA（Blackwell / Ada）

### 架构要点

- **SM**：Blackwell SM 针对神经渲染重构，与 Tensor Core 结合更紧；RTX 5090 为 21760 CUDA、32GB GDDR7、1792 GB/s。
- **第五代 Tensor Core** 原生支持 FP4；**第四代 RT Core** 三角形求交率为上代 2×。
- **Reflex**：同步 CPU 与 GPU 工作节奏，降低从输入到显示的端到端延迟；Reflex 2 的 Frame Warp 在送显前用最新鼠标输入重投影，官方口径最高降 75% 延迟。
- **DLSS 4/5**：多帧生成 + 神经渲染，属游戏内开关，引擎不能替代游戏开启，但可以通过驱动侧 override 对支持的游戏生效。

### 可执行杠杆

| 动作 | 接口 | 说明 |
|---|---|---|
| 低延迟模式 | NVAPI `NvAPI_D3D_SetSleepMode` / `NvAPI_D3D_Sleep` | Reflex 的底层实现，需游戏配合 |
| 功耗与温度墙 | NVAPI / NVML | 读 `power.draw`、`temp.gpu`，做闭环 |
| 性能状态 | `nvidia-smi -lgc`（Linux）、NVAPI 锁频 | 定频比动态 boost 更稳，适合竞技 |
| 着色器缓存 | 驱动设置放大缓存 | 减少首次编译卡顿，收益集中在新游戏首启 |
| 线程优化 | 驱动 "Threaded Optimization" | 老 DX9 游戏需逐游戏判断，全局开会适得其反 |

**反模式**：全局强开垂直同步 + 低延迟模式叠加、盲目拉功率墙而不管热点温度、用"游戏加速"名义注入 DLL——后者会直接触发反作弊。

---

## 七、Qualcomm（骁龙 8 Elite / Elite Gen 5）

- **Oryon**：自研核，2 超大核 + 6 性能核，无小核；8 Elite 峰值 4.47GHz，Gen 5 达 4.74GHz；共享大缓存（官方称移动端最大共享缓存，12MB 级）。
- **Adreno**："sliced" 切片式架构，独立 GMEM（8 Elite 12MB，Gen 5 引入 HPM 18MB）。
- **Hexagon NPU**：标量 + 向量 + 张量融合架构，支持 INT4/INT8/INT16/FP16（Gen 5 增加 INT2/FP8），45% 代际提升。
- **Snapdragon Adaptive Performance Engine 4.0**：官方明确用于**优化游戏线程调度策略**——这正是 XSE 在骁龙平台要对齐的机制。

**XSE 落点**：

- CPU：`/sys/devices/system/cpu/cpufreq/policy*/` 的频率上下限与 governor；UClamp 决定任务落在哪个性能档。
- GPU：`/sys/class/kgsl/kgsl-3d0/` 的 `max_gpuclk`、`devfreq/governor`。
- 平台限流：`msm_performance` 节点是厂商的性能上限管理，绕过它会和 thermal 打架，只能读不能用。
- 线程策略：优先复用 ADPF（`setPerformanceHintSession`）向系统申请持续性能，比硬写频率更安全。

---

## 八、MediaTek（天玑 9400 / 9400+）

- **全大核**：1×Cortex-X925（3.62GHz，2MB L2）+ 3×Cortex-X4（1MB L2）+ 4×Cortex-A720（512KB L2），12MB L3 + 10MB SLC，无小核。
- **GPU**：Immortalis-G925 MC12，Arm 第五代 GPU 架构，支持 OMM 不透明度微图，光追吞吐提升 40%。
- **NPU**：第八代 NPU 890，支持端侧 LoRA 训练、MoE、DiT。
- **MAGT 3.0（天玑星速引擎自适应技术）**：厂商侧的游戏性能调控接口，通过游戏与芯片协商帧率与功耗目标。

**XSE 落点**：

- 全大核架构下"关小核省电"的思路失效，调度重点变成**X925 / X4 / A720 三档的落核选择**与 UClamp 档位。
- MediaTek 的 PPM（性能与电源管理）属内核私有实现，公开接口不全；XSE 只走标准 cpufreq/devfreq + UClamp，不碰私有 ioctl，避免机型翻车。
- MAGT 需游戏接入，XSE 可读取其状态但不能代替它决策。

---

## 九、NPU / APU 的统一处理原则

先统一术语，避免混淆：

- **APU**（AMD 语境）= CPU + iGPU 融合芯片，不是 AI 加速器。
- **NPU** = 专用 AI 加速单元（Intel AI Boost、AMD XDNA、Hexagon、MediaTek NPU 890、NVIDIA Tensor Core 属 GPU 内 AI 单元而非独立 NPU）。

**XSE 对 NPU 的正确用法只有两条**：

1. **卸载**：把后台 AI 类负载（超分、降噪、语音、本地小模型）从 CPU/GPU 挪到 NPU，腾出通用算力给前台。
2. **降耗**：NPU 每瓦算力远高于 CPU 跑同样任务，用于监控与预测模型推理可降低常驻开销。

**错误用法**：把前台游戏或渲染负载硬塞给 NPU——架构与算子都不匹配，只会更慢。

---

## 十、三端接口落点对照

| 资源面 | Windows | Linux | Android |
|---|---|---|---|
| 频率/功耗 | powercfg + 厂商 SDK（IGCL/ADLX/NVAPI） | `cpufreq` governor、`amd_pstate`、`pp_od_clk_voltage` | `cpufreq policy`、`devfreq`、UClamp |
| 调度 | 优先级/亲和/QoS + Thread Director | `sched` + `uclamp` + `cgroup` | `cgroup v2`（cpuctl/stune/cpuset）+ ADPF |
| 内存 | 工作集、standby list、`PrefetchVirtualMemory` | `fadvise`、`readahead`、cgroup 内存保护 | `am kill`/LMK、`appops`、page cache 预热 |
| 中断 | MSI Affinity Policy | `irqaffinity`、`RPS/XPS` | 不可控（需内核） |
| 厂商加速器 | NVAPI / ADLX / IGCL | NVML / ROCm | Hexagon / MTK 私有（只读） |

---

## 十一、实施优先级

- **P0（必须先做）**：拓扑识别（P/E 核、CCD/X3D、全大核三档）、电源方案与 EPP、线程落核、预读策略选择、温度闭环。
- **P1**：功耗墙微调、中断亲和、GPU 定频、着色器缓存、ADPF 接入。
- **P2**：MSR 直调（驱动）、PBO/Curve Optimizer 类高风险调优、NPU 卸载调度。

**总原则**：任何调优必须先测量再执行，改完 30 秒内复测；没有收益的动作自动撤销，不做"看起来很深"的无效操作。

---

## 十二、老硬件（Legacy）适配基线

### 12.1 分级

| 档位 | 判定 | 典型硬件 | 优化思路 |
|---|---|---|---|
| G0 现代 | 近 5 年 | 12 代酷睿及以后、Zen 3+、RTX 30/40/50、RDNA 2+ | 靠微架构特性做精细调度 |
| G1 中期 | 5–8 年 | 6–11 代酷睿、Zen 1/2、GTX 10 系、RX 5000 | 靠策略与优先级，少碰硬件寄存器 |
| G2 老旧 | 8 年以上 | 4 代酷睿及以前、FX/Phenom、Kepler/Maxwell、GCN | **以减负为主**，预读与后台压制收益最大 |
| G3 临界 | 内存 ≤4GB 或 纯 HDD | 任何年代的低配机 | 只做保守项，禁止任何激进调优 |

### 12.2 逐项差异

**CPU**

- **指令集基线**：G2 及以前大量机器没有 AVX2，甚至只有 SSE2。引擎必须按 CPUID 运行时分发，SSE2 / SSE4.2 / AVX2 三档编译，绝不能让老 U 跑 AVX2 路径。
- **Haswell/Broadwell 的 AVX 降频**：这两个世代跑重 AVX2 会触发频率下调，重负载场景反而更慢。老平台要主动回避重度向量化路径。
- **HWP 缺失**：HWP 从 Skylake 开始，Sandy/Ivy/Haswell 仍是传统 ACPI P-State。老平台只能靠电源方案 + 线程优先级 + MMCSS，不能套用 EPP 那套。
- **混合架构缺失**：12 代以前没有 P/E 核与 Thread Director，落核逻辑要切回"物理核优先、避开 SMT 兄弟核"的老规则。
- **AMD 老平台**：Zen 2 之前 CPPC 不完善，preferred core 不可靠，别指望靠它选核；FX/Phenom 连现代电源管理都不完整，只能做静态策略。

**GPU**

- **NVIDIA**：Kepler 早已停更，Maxwell/Pascal 处于支持末期。老卡不要碰 Reflex/DLSS 相关路径，重点放在**驱动开销**与**着色器缓存**；DX9 老游戏的"最大预渲染帧数"是真实有效的旋钮。
- **AMD**：GCN 及以前走 legacy 驱动分支，ADLX 不可用，只能走旧 ADL 或驱动面板等价设置。
- **Intel**：Gen7/Gen8 集显（HD 4000/4600）驱动早已停更，IGCL 不可用，别做任何"驱动级"承诺。
- **共性**：老卡显存小（2GB 级），纹理流送与分辨率缩放比"提频"更有效；老卡没有光追单元，任何 DXR 相关开关都是纯负担。

**存储与内存**

- **HDD 机型**：预读收益最大，顺序预读要放开；SuperFetch/SysMain 保留，别学 SSD 教程去关。
- **≤8GB 内存**：预读必须收紧，否则预读本身把可用内存吃光，触发换页，冷启动更慢。
- **老机器散热与电源**：风扇老化、硅脂干涸、电源衰减是常态。激进调优在老机上不是"更快"，而是"更早降频"甚至蓝屏。

### 12.3 操作系统下限：Windows 7 SP1 / Android 7.0

**Windows 7 SP1（6.1.7601）落地清单**

| 项 | Win7 现状 | XSE 的降级路径 |
|---|---|---|
| C 运行库 | 默认无 UCRT（需 KB2999226） | 静态链接 CRT，不依赖系统运行库 |
| 预读 API | 无 `PrefetchVirtualMemory`（Win8+） | 退回 `CreateFile` + `ReadFile` 顺序读填 standby list |
| DPI | 无 `SetProcessDpiAwarenessContext` | `SetProcessDPIAware` |
| 电源 | `PERFBOOSTMODE` 在 Win7 不稳定 | 退到"最小/最大处理器状态 + 系统散热方式" |
| 调度 | 无 Thread Director（硬件也没有） | 显式设亲和性，物理核优先，避开 SMT 兄弟核 |
| 图形 | WDDM 1.1 / DXGI 1.1，无强制 flip model | 保留旧交换链，帧延迟控制降级 |
| 遥测 | 部分 ETW provider 缺失 | 逐个探测 provider，失败即降级，不阻塞启动 |
| 驱动 | Win7 已停服，SHA-2 与交叉签名通道实际关闭 | **Win7 永不安装内核驱动，只做用户态** |
| 系统特性 | 无 Game Mode、无每应用 GPU 偏好、无内存压缩 | 全部走能力探测，UI 上明确标注"本机不支持" |

**Android 7.0（API 24）落地清单**

| 项 | 老安卓现状 | XSE 的降级路径 |
|---|---|---|
| 无线调试 | Android 11+ 才有配对机制 | Android 7–10 只能：① root；② 电脑执行 `adb tcpip 5555` 一次性开端口 |
| ADPF | Android 12+ | 缺失时退回线程优先级 + 亲和性 |
| Game Mode API | Android 12+ | 缺失时退回 cgroup 提示 |
| cgroup | Android 12 前为 v1（`/dev/cpuctl`、`/dev/stune`） | v1 / v2 双套探测，路径按版本分支 |
| ABI | 老机大量 `armeabi-v7a` | 单 APK 同时内置 `arm64-v8a` + `armeabi-v7a` |
| 内存 | 32 位进程地址空间受限 | 预读与常驻进一步收紧，优先释放后台 |



### 12.4 三条铁律（对全部老档位生效）

1. **做减法优先**：关后台、降动画、减常驻，收益远大于任何寄存器级调优。
2. **能力探测，不做假设**：每个 API 调用前先探测（`PrefetchVirtualMemory` 仅 Win8+，ADLX 仅新卡），缺失就降级，不允许"调用了但没生效"。
3. **保守档默认开启**：G2/G3 默认关闭全部高风险项，用户手动开启时逐条告知代价。

## 参考来源

- Intel 混合架构与 Thread Director：[Intel 官方](https://www.intel.com/content/www/us/en/gaming/resources/how-hybrid-design-works.html)、[Intel Newsroom](https://www.intel.com/content/www/us/en/newsroom/news/directing-traffic-maximize-use-hybrid-chips.html)
- Intel 混合架构开发者资料（P/E 核 L2、parking 参数）：[Intel GameDev PDF](https://game.intel.com/wp-content/uploads/2023/03/GameDev2023_Hybrid_Profiling-2023_v1.pdf)
- AMD 3D V-Cache：[AMD 官方](https://www.amd.com/en/products/processors/technologies/3d-v-cache.html)
- AMD Zen 5 微架构与 CCD/缓存结构：[Zen 5 资料](http://www.shturl.cc/50cff7d322ad02785ceb1dfd2c5f691d)
- AMD XDNA / XDNA 2 NPU：[AMD 官方](https://www.amd.com/en/technologies/xdna.html)
- AMD RDNA 4：[AMD 官方](https://www.amd.com/en/technologies/rdna.html)
- 高通骁龙 8 Elite 产品简报：[Qualcomm PDF](https://docs.qualcomm.com/bundle/publicresource/87-83196-1_REV_B_Snapdragon_8_Elite_Mobile_Platform_Product_Brief.pdf)
- 高通骁龙 8 Elite Gen 5：[Qualcomm 官方](https://www.qualcomm.com/smartphones/products/8-series/snapdragon-8-elite-gen-5)
- 天玑 9400 规格：[MediaTek 官方](https://www.mediatek.com/products/smartphones/mediatek-dimensity-9400)
- NVIDIA Blackwell / RTX 50 系 / Reflex 2：[NVIDIA 官方](https://www.nvidia.com/en-in/geforce/news/rtx-50-series-graphics-cards-gpu-laptop-announcements/)
- Intel Arc / Xe 架构与 XMX：[Arc 架构资料](http://www.shturl.cc/d86afc26c4e308abb4c1dab7e0fee836)
