# XG SYSTEM ENGINE (XSE)

面向 Windows / Linux / Android 的**系统性能引擎**。核心逻辑用 C++ 实现，不依赖任何托管运行时；Windows 界面壳按 `.NET 8` 与 `.NET Framework 4.8` 双目标构建，一套代码覆盖 Win7–Win11。

## 当前交付：v1.1.0（Android 更新，Windows 沿用 1.0.0）

| 产物 | 路径 | 说明 |
|---|---|---|
| Win10/11 安装包 | `dist/installer/XSE-Setup-1.0.0-Win10-11.exe` | 48.4 MB，自带 .NET 8，当前用户安装 |
| Win7/8 安装包 | `dist/installer/XSE-Setup-1.0.0-Win7-8.exe` | 2.9 MB，需 .NET Framework 4.8 + UCRT |
| Win10/11 便携包 | `dist/XSE-Portable-1.0.0-Win10-11.zip` | 67.5 MB，解压即用 |
| Win7/8 便携包 | `dist/XSE-Portable-1.0.0-Win7-8.zip` | 2.2 MB，解压即用 |
| Android 标准版 | `dist/android/XSE-Full-1.1.0.apk` | 29,163 B，minSdk 24，`com.xg.xse` |
| Android 轻量版 | `dist/android/XSE-Lite-1.1.0.apk` | 29,163 B，minSdk 19，手表 / TV / 盒子 / 车机，`com.xg.xse.lite` |
| Android 源码 | `dist/android/XSE-Android-Source-1.1.0.zip` | 双版本源码 + 构建脚本，不含 release 密钥 |
| 命令行 / 守护 | `dist/*/xse_cli.exe`、`xse_daemon.exe` | 两目标同步，版本 1.0.0 |

Android 1.1.0 新增：厂商性能调度只读探测与让路、35–55°C 自定义温控上限、轻量版 TV/盒子/手表/车机多形态适配。标准版不再强写 `performance`，AOSP 最多走 `schedutil`；厂商高性能迹象存在时保持原调度。HarmonyOS 3/4 按 Android 兼容，HarmonyOS 5 / NEXT 不兼容 APK。

## 已实现功能

**硬件识别（真实可用）**

- 厂商与型号、物理核 / 逻辑线程、P-core / E-core 拆分
- L3 实例数与容量（AMD 上等价于 CCD 数量）、3D V-Cache 标记
- AVX2 指令集检测、物理内存、操作系统版本、`PrefetchVirtualMemory` 可用性

**策略引擎**

- 硬件分级 G0 / G1 / G2 / G3，按档位生成策略清单
- 每条策略带 id、机制、风险等级、默认开关、说明
- G2/G3 自动关闭中高风险项

**执行与回滚（已接入 7 项）**

- 电源方案切换（`powercfg`，执行前记录原方案）
- 前台进程提至 HIGH 优先级（记录原优先级）
- 应用预读：`CreateFileMapping + MapViewOfFile` 后调 `PrefetchVirtualMemory`
- Win7 无该 API 时自动退化为 4 MB 分块顺序读，填充 standby list
- 全部回滚：读取快照逐条还原，快照文件保留在数据目录
- 日志：`%LOCALAPPDATA%\XGSystemEngine\engine.log`

**M3 新增：依赖递归预热**

- 自写极简 PE 解析器：读 DOS 头 → NT 头 → 节表 → 导入表，取直接依赖 DLL 名
- 按「exe 目录 → System32 / SysWOW64（按目标位数选）→ PATH」顺序解析真实路径
- 递归两层、最多 200 个文件、单个依赖上限 32 MB，主模块上限 128 MB
- 实测 `notepad.exe`：7 个文件（4 个直接依赖）· 7 MB · 29 ms

**M3 新增：启动计时对比**

- 用 `NtSetSystemInformation(SystemMemoryListInformation, MemoryPurgeStandbyList)` 清空 standby，先拿到"近似冷启动"
- 清缓存需 `SeProfileSingleProcessPrivilege`，非管理员会自动标注"未清缓存，仅参考"
- 计时口径：`CreateProcess` → 出现首个不属于既有窗口集的新可见窗口
- 连测两次（直启 / 先预热），结束后自动终止被测进程
- 注意：单实例应用（浏览器等）二次启动会复用原窗口，结果会失真

**M3 新增：首次引导与自动压制**

- 三页问卷：使用强度（轻/中/重）→ 常用应用（开始菜单快捷方式扫描，最多 8 个）→ 不需要的应用
- 结果写入 `%LOCALAPPDATA%\XGSystemEngine\profile.txt`，设置页可改强度、开关，也可重跑引导
- 启动时后台线程按常用名单做依赖预热（低优先级线程）
- 自动压制：每 60 秒检查一次，只处理"用户明确标记为不需要"的进程，且要求无可见窗口、不在前台、不在受保护名单；先记录日志再结束

**应用加速页**

- 添加常用程序（持久化到 `apps.txt`）
- 单文件预读 / 含依赖预热 / 启动计时三档执行，逐项显示结果

**后台管理页**

- 按工作集内存占用列出最高的 60 个进程
- 受保护名单硬编码：系统关键进程、输入法、微信/QQ/支付宝、Vanguard / EAC / BattlEye / ACE 反作弊
- 关闭流程：先 `CloseMainWindow` 正常退出，2 秒未退才 `Kill`；关闭前二次确认

**Linux 端（M3）**

- `status` 读 `/proc/cpuinfo`、`/proc/meminfo`、cpufreq、根块设备预读窗口
- `apply --dry-run` 默认只预演；`apply --yes` 才写 `scaling_governor=performance` 与 `read_ahead_kb=4096`
- 写前快照到 `/var/lib/xse/rollback.tsv`，`rollback` 逆序还原
- `preload` 用 `posix_fadvise(WILLNEED)` + 分块读；`watch` 常驻按名单循环预热
- 容器/虚拟机无 cpufreq 或 root 时，逐条如实报告"不可用/跳过"，不假装成功

**Android 端（M3）**

- 单 APK，A0 纯应用 / A2 root 自动识别；无 root 只读并给出无线 ADB 配对步骤（A1）
- root 下执行：各核 governor → performance、`sm fstrim`、`am kill-all`
- 预热：读取用户应用 APK 前 24 MB 进页缓存（明确标注安卓无 standby 精确控制，收益有限）
- 深色界面，日志逐条可滚动、可复制

## 目录结构

```
XGSystemEngine/
├─ core/                      # Windows 引擎核心（C++17）
│  ├─ include/xse/model.h · preload.h
│  └─ src/ topology.cpp · policy.cpp · format.cpp · preload.cpp · capi.cpp
├─ cli/main.cpp               # 命令行：预演 / 预热 / 计时
├─ host/windows/XseShell/     # WPF 双目标壳 + 引导窗口
├─ linux/                     # Linux 源码与打包（systemd / install.sh）
├─ android/app/               # Android 源码（Java，无第三方依赖）
├─ dist/                      # win10-11 · win7-8 · linux · android
├─ docs/架构设计.md
└─ CMakeLists.txt
```

## 构建

**Windows**

```powershell
cmake -S . -B build -G Ninja `
  -DCMAKE_CXX_COMPILER='D:\XG-GFX\tools\mingw\mingw64\bin\g++.exe' `
  -DCMAKE_MAKE_PROGRAM='D:\XG-GFX\tools\mingw\mingw64\bin\ninja.exe'
cmake --build build

cd host\windows\XseShell
dotnet publish -c Release -f net8.0-windows -r win-x64 --self-contained true `
  -p:PublishSingleFile=true -p:IncludeNativeLibrariesForSelfExtract=true -o ..\..\..\dist\win10-11
dotnet publish -c Release -f net48 -o ..\..\..\dist\win7-8
```

**Linux**

```bash
g++ -std=c++17 -O2 -o xse_linux xse_linux.cpp
sudo ./install.sh          # 安装到 /usr/local/bin + systemd
systemctl enable --now xse
```

**Android（无需 Gradle）**

```bash
javac --release 8 -classpath android.jar -d classes app/src/main/java/com/xg/xse/MainActivity.java
d8 --release --lib android.jar --output dex classes/com/xg/xse/*.class
aapt2 link -o unsigned.apk --manifest AndroidManifest.xml -I android.jar \
  --min-sdk-version 24 --target-sdk-version 33
cd dex && zip ../unsigned.apk classes.dex && cd ..
zipalign -f 4 unsigned.apk aligned.apk
apksigner sign --ks xse.keystore --ks-key-alias xse --out XGSystemEngine.apk aligned.apk
```

工具链版本：JDK 17.0.21、build-tools 34.0.0、platform android-13（compileSdk 33）。

## 踩过的坑（已修复，勿回退）

1. **P/E 核判别**：不能只信 `EfficiencyClass`，实测 Windows 在该机器上给出与文档相反的等级。主判据用 `PROCESSOR_RELATIONSHIP.Flags` 的 SMT 位。
2. **CoreCLR 字符串封送**：`[return: MarshalAs(UnmanagedType.LPStr)] string` 会让 .NET 8 释放引擎静态缓冲区，导致 `0xC0000374`。全部改为返回 `IntPtr` + `Marshal.PtrToStringAnsi`。
3. **MinGW 运行库依赖**：默认依赖 `libstdc++-6.dll` / `libwinpthread-1.dll`。改为 `-static` 全静态链接。
4. **PE 解析偏移**：`DataDirectory[1]` 位于 `PE 头 + 24 + (PE32 ? 96 : 112)`；32 位目标的依赖要优先去 `SysWOW64` 找，否则会误配 64 位同名 DLL。
5. **启动计时口径**：`WaitForInputIdle` 对 WinUI / 打包应用不可靠（Windows 11 记事本会超时）。改为轮询"新出现的可见窗口"。
6. **清 standby 权限**：`NtSetSystemInformation` 需要 `SeProfileSingleProcessPrivilege`，普通用户调用失败但不报错——必须把 `purged` 状态透出到 UI，否则会拿脏数据当冷启动。

## 已知限制

- 依赖预热只覆盖 PE 导入表（静态导入），不含 `LoadLibrary` 动态加载与 delay-load；加壳程序会解析失败并如实提示。
- 启动计时只对 GUI 单实例程序可靠；UWP/打包应用与多实例应用需另做识别。
- 自动压制只在"用户标记 + 无窗口 + 非前台"三重条件下动作，不做猜测式清理。
- Android 预热收益有限；真正的深度优化依赖 root 或 PC 侧 ADB（A1）。
- Linux 端在容器/无 cpufreq 平台上大部分动作会被跳过，这是环境限制而非实现缺失。

## M4：自身开销预算与资源路由

**常驻形态（满足 ≤1%）**

- `xse_daemon.exe`：纯原生、无 .NET、无 UI，按名单每轮只预热一个目标
- 实测 16 核 / 16 GB 机器：**工作集 11.9–12.7 MB（约 0.07%）· CPU 0.00%**
- 采样自身开销用 `GetProcessTimes` + `GetProcessMemoryInfo`，超标自动加长休眠
- 图形界面按需启动：net8 版 147.4 MB（16 GB 机器上 0.9%）、net48 版 103.7 MB；空闲 CPU 0%
- 边界说明：8 GB 机器上 WPF 界面无法压到 80 MB 以内，要绝对 1% 只能用 daemon + CLI，不开界面

**资源路由（判定该由谁干活）**

- CPU：PDH `\Process(*)\% Processor Time` + `\Process(*)\ID Process`，一次查询拿全机，单核口径（单线程≈100%）
- GPU：PDH `\GPU Engine(*)\Utilization Percentage`，按实例名里的 `pid_` 归到进程，同进程多引擎求和
- 分类：`GPU 主导` / `CPU 单干（GPU 闲置）` / `CPU+GPU 协同` / `轻负载`
- 剪辑类（Premiere、DaVinci、VEGAS、剪映、ffmpeg、OBS、Blender 等）命中时，建议改硬件编码（NVENC / QSV / AMF）并可直接写系统级 GPU 首选
- 可执行动作（不是建议）：
  - `让路`：`BELOW_NORMAL` 优先级 + `NtSetInformationProcess(ProcessIoPriority=VeryLow)`
  - `加速`：`HIGH` 优先级
  - `设为高性能 GPU`：写 `HKCU\Software\Microsoft\DirectX\UserGpuPreferences`，值为 `GpuPreference=2;`
- 命令行：`xse_cli --route` 输出分类表
- **能力边界**：外部引擎无法重写第三方程序的算管线。能把"哪个设备干活"落到实处的只有三件事——选 GPU、调优先级/亲和、改 I/O 优先级；CPU-GPU 拆分必须由程序自己用 CUDA / NVENC / QSV / Media Foundation 实现

**实测输出（本机 16 核）**

```
扫描 356 个进程 · GPU 计数器 可用
pwsh    pid=38244  cpu=100.0% gpu=0.0%   CPU 单干（GPU 闲置）
python  pid=7036   cpu=100.0% gpu=77.4%  GPU 主导
```

## M5：工作负载识别（大模型 / 视频 / 三维）与显存诊断

**为什么必须做这一层**：通用"CPU 单干"结论对这两类用户是误导。跑本地大模型时，显存不够会把层退回 CPU，CPU 跑满恰恰是显存不足的结果；剪视频时 CPU 跑满往往是编码器还停在 x264，而不是 CPU 不行。

**工作负载识别**（`core/src/workload.cpp`，按进程名）

- 本地大模型：ollama / lmstudio / llama-cli / llama-server / koboldcpp / vLLM / text-generation-webui / ComfyUI / stable-diffusion / sd-webui / InvokeAI / whisper
- 视频剪辑：Premiere / DaVinci Resolve / VEGAS / After Effects / Media Encoder / 剪映 / CapCut / ffmpeg / HandBrake / OBS / Shotcut / Topaz
- 三维渲染：Blender / C4D / Maya / 3ds Max / Houdini / KeyShot / Unreal / Unity / D5
- 游戏：Valorant / CS2 / 原神 / 崩铁 / 鸣潮 / 三角洲 / 黑神话 / 赛博朋克 / Apex / PUBG 等

**显存诊断**（`queryVram`）

- 总量：注册表 `HardwareInformation.qwMemorySize`（64 位，绕开 DXGI 32 位字段在 8GB 卡上的截断）
- 已用：PDH `\GPU Adapter Memory(*)\Dedicated Usage` 求和
- 实测本机：**3495 / 8188 MB（42%）**

**建议改为"按负载说人话"**

- 大模型 + 显存 ≥85%：直接指出"层被挤到 CPU，CPU 单干是结果不是原因"，给降量化 / 减 offload 层数
- 大模型 + CPU 忙 GPU 闲：给 `num_gpu` / `-ngl` 该调高的具体参数名
- 视频 + CPU 忙 GPU 闲：编码器改 NVENC / QSV / AMF，预览开 GPU 加速
- 三维 + CPU 忙 GPU 闲：渲染器切 OptiX / CUDA / HIP

**模型权重预热**

- 新增 `preloadDataFile(path, capMB)` 与 `xse_preload_data`，上限 1 GB（因为要进物理内存，需明确代价）
- 支持 `.gguf` / `.safetensors` / `.bin` / `.onnx` / `.pt` 与任意素材文件
- 实测：157 MB 文件 **PrefetchVirtualMemory · 13 ms**

**接口与入口**

- C API 新增：`xse_route_workload(i)`、`xse_vram_ok/total_mb/used_mb()`、`xse_preload_data(path, capMB)`
- CLI：`--what <程序名>` 单测分类与建议、`--preload-model <文件>` 预热权重、`--route` 输出新增显存行与 `[工作负载]` 列
- UI「资源调度」页：列表新增工作负载徽章、顶部显示显存占用百分比、新增「预热模型/素材」按钮（打开文件对话框，1 GB 上限）

**实测输出**

```
ollama.exe -> 本地大模型
显存 3495 / 8188 MB
建议 大模型推理却在 CPU 上跑：把 GPU offload 层数调高（Ollama 的 num_gpu / llama.cpp 的 -ngl）…

Adobe Premiere Pro.exe -> 视频剪辑
建议 剪辑在 CPU 单干：软件内把导出编码器改成硬件（NVENC / QSV / AMF）…

blender.exe -> 三维渲染
建议 渲染器仍在 CPU：Blender 切 Cycles 的 GPU（OptiX / CUDA / HIP）…
```

## M6：P/E 核亲和（把线程真的挪到 E 核）

**核划分**（`core/src/affinity.cpp`）

- 用 `GetLogicalProcessorInformationEx(RelationProcessorCore)` 读 `EfficiencyClass`：>0 为 P 核，=0 为 E 核；全 0 视为非混合（AMD 全大核 / 老 Intel），全部按 P 核处理
- 掩码按 `GROUP_AFFINITY.Mask` 聚合，P 核的 SMT 兄弟一起算进去
- 本机 i5-12600KF 实测：**P 核 6 个（0xFFF，12 线程）/ E 核 4 个（0xF000，4 线程）**

**可执行动作（不是建议）**

- `xse_cli --cores` 打印划分与掩码
- `xse_cli --affinity <pid> [p|e]` 绑核；`--affinity-restore <pid>` 恢复全核
- 实测 notepad：`0xFFFF → 0xF000 → 0xFFFF`，设置后回读一致
- 受保护进程（如 System）会明确失败："打开进程失败（需要管理员权限，或进程受保护）"
- UI「资源调度」新增 **后台→E 核 / 前台→P 核 / 恢复全核** 三个按钮

**自动压核（`xse_daemon --auto`，默认关闭）**

- 每轮采样后，只处理 CPU ≥15%、无可见窗口、非系统关键进程、非大模型/视频/三维/游戏负载、非终端/浏览器/编辑器/本产品的进程
- PDH 的同名实例（多个 pwsh）会把 pid 串错，因此按映像名用 Toolhelp 重新取候选，再用 `GetProcessTimes` 120ms 实测量出真正在忙的那个才动手
- 实测：隐藏窗口的 python 忙循环，候选实测 104% 后绑到 E 核（0xFFFF → 0xF000）；空闲机 0 个被压
- `--verbose` 打印每个候选的实测占用与窗口状态，便于核对是否压错
- 日志示例：`[auto] 压核 python pid=36796 实测单核 104.167%`

**边界**

- `SetProcessAffinityMask` 是整进程默认掩码，不能按线程分配；程序自己改线程亲和会覆盖本设置
- 只处理 group 0，>64 逻辑处理器的多 group 机器需要 `SetThreadGroupAffinity`，当前未做
- 把重负载压到 E 核只会更慢，所以自动模式主动排除大模型/视频/三维/游戏

## M7：自动压核收紧 + 安卓 A1 + Linux cgroup v2

**守护进程（Windows）**

- `--auto` 现在必须配 `--auto-list <名单.txt>`，名单为空直接拒绝执行："未提供 --auto-list，自动压核不执行（避免压错）"
- 新增 `--sample-ms`（默认 400ms，范围 100–3000），把采样窗口从 1 秒降到 0.4 秒
- 开销实测（`--auto --auto-list python`，5 秒一轮跑 20 秒）：**整机 CPU 0.513%、工作集 20.4 MB、9 线程**；30 秒一轮约 0.1%
- 名单命中 + 实测忙（91%）才压：python 0xFFFF → 0xF000；名单外进程不动

**安卓 A1（PC 侧无线 ADB，`xse_cli`）**

- `--adb-devices` 列设备
- `--adb-pair <IP:配对端口> <六位码>` 首次配对
- `--adb-connect <IP:调试端口>` 连接
- `--adb-optimize [--apply]`：默认只读（机型 / SDK / ABI / root / governor）；`--apply` 才写动画 0.5x、`app_standby_enabled`、自适应电池、`am kill-all`，有 root 再切 governor=performance
- 已在本机验证调用链：`adb pair 127.0.0.1:37000 123456` 返回 `protocol fault`（无设备），`--adb-optimize` 明确报"未检测到已授权设备"，不会误写
- 手机端 APK 仍是 A0/A2：有 root 自动识别并执行 governor / fstrim / am kill-all，无 root 只读

**Linux cgroup v2**

- 新增 `xse_linux cgroup [--apply]`：建 `/sys/fs/cgroup/xse-bg`，写 `cpu.weight=50`、`io.weight default 50`
- 新增 `xse_linux bg <pid>`：把进程写进 `xse-bg/cgroup.procs`
- 代码在 Ubuntu 22.04 / g++ 11.4 编译通过，静态二进制 2.53 MB，sha256 `2e4ff579…9d57`
- 实测环境 `/sys/fs/cgroup` 是只读挂载（云主机/容器），建组被内核拒绝，程序给出明确原因而不是假装成功；要在真机验证需要可写的 cgroup2 根

## M8：EcoQoS 效率模式（GitHub 参考实现落地）

**做了什么**

- 按 GitHub 上的实现（Alfroul/proc 的 ADR、RyzenTuner 的 EnergyManager、nshcpuset 的 QoS 说明）确认路径：`SetProcessInformation(ProcessPowerThrottling=4)` + `PROCESS_POWER_THROTTLING_STATE{Version=1, ControlMask=EXECUTION_SPEED, StateMask=EXECUTION_SPEED}`
- 查询用 `NtQueryInformationProcess(ProcessPowerThrottling=77)` 读回 `StateMask`，不是"设了就算成功"
- C API：`xse_eco_set(pid,on)` / `xse_eco_query(pid)`；CLI：`--eco <pid> [on|off|q]`；UI 资源调度新增 **节能（EcoQoS） / 退出节能**
- 守护进程 `--auto` 命中名单后同时做两件事：绑 E 核 + 进入 EcoQoS；日志会分别打印，EcoQoS 失败不掩盖绑核结果

**实测**

```
--eco <pid> on   -> [OK] 已进入 EcoQoS
--eco <pid> q    -> pid 18364 EcoQoS=on
--eco <pid> off  -> [OK] 已退出 EcoQoS
daemon --auto --auto-list -> [auto] 压核 python pid=18364 实测单核 91.1% · 已进入 EcoQoS
```

**顺带验证了 P/E 掩码没搞反**（同一段 Python 单线程 2000 万次累加）：

```
绑 0xFFF（P 核）：1.037 秒
绑 0xF000（E 核）：1.612 秒
```

P 比 E 快 1.55 倍，说明 `EfficiencyClass>0` 判为 P 核、`0xFFF` 这组确实是 P 核。

**边界**

- EcoQoS 在 Win10 部分版本只部分生效、Win7/8 不支持（走 `SetProcessInformation` 存在性检查，直接报"系统不支持"）
- 它影响的是调度优先级与能效提示，不等于把进程冻结；真正停算仍要挂起/降优先级
- 对前台游戏/渲染开 EcoQoS 会掉性能，UI 只对选中进程生效，自动模式只碰名单内的后台进程

## M9：安卓无线 ADB 面板（不再只靠 CLI）

- 新增标签页「安卓无线」：地址框（IP:调试端口）、配对码框，六个按钮 **发现（mDNS）/ 检测设备 / 配对 / 连接 / 只读探查 / 应用优化**
- 新增 `adb mdns services` 发现通道：Android 11+ 无线调试会广播 `_adb-tls-connect._tcp`，能省掉手抄 IP
- 所有 ADB 调用走后台线程，结果整段回填到只读日志框，不冻结界面
- 配对与连接分开：配对端口来自"使用配对码配对设备"弹窗，连接端口来自无线调试主页，界面上写清了这条
- 实测：`--adb-discover` 在本机返回 `List of discovered mdns services`（没有手机在网，属正常空结果）；`--adb-pair 127.0.0.1:37000 123456` 返回 `protocol fault`（无设备），失败路径不会写手机
- 版本 v0.8.0，net8 / net48 双目标均编译通过；启动烟测 152.1MB 工作集

**边界**：仍需要 PATH 上有 `adb.exe`；没有真机就无法给出实际优化收益数字，面板只保证调用链正确。

## M10：安卓优化项可勾选 + 发现结果自动填址

- 「安卓无线」页新增 5 个勾选框：动画 0.5x(1)、待机冻结(2)、自适应电池(4)、清理后台(8)、root governor(16)，按位掩码下发
- `--adb-optimize --apply` 等于 mask 31；新增 `--mask N` 精确指定，例如只清后台就是 `--mask 8`
- 点「发现（mDNS）」后自动解析 `adb mdns services` 输出里 `_adb-tls-connect` 那行的 `IP:端口`，直接填进地址框，不用手抄
- 一项都没勾时点「应用优化」会直接提示，不会发空请求
- 实测：`--adb-optimize --mask 1` 参数解析正常，无设备时仍然拒绝执行并给出配对指引
- 版本 v0.9.0，启动烟测 152.3MB 工作集

**cgroup 复测（这次还是没成）**

- 在云主机上执行 `sudo mount -o remount,rw /sys/fs/cgroup`，返回 `permission denied`（容器缺 CAP_SYS_ADMIN），`/sys/fs/cgroup` 依旧只读
- 结论：这套环境无法真实验证 cgroup 建组与迁移，需要裸机 / 真 VM / `--privileged --cgroupns=host` 的容器；代码侧只能保证编译通过与失败提示准确

## M11：CPU Sets 软亲和（Win10 1709+）

- 新增 `planCpuSets / applyCpuSets / clearCpuSets / queryCpuSetCount`，走 `GetSystemCpuSetInformation` + `SetProcessDefaultCpuSets`
- 踩坑：MinGW 头文件里 `GetSystemCpuSetInformation` 的参数顺序是 `(Information, BufferLength, ReturnedLength, Process, Flags)`，最初写成 `(…, Process, ReturnedLength, …)`，把 `&len` 当进程句柄传、`nullptr` 当长度指针写，直接 0xC0000005；同时自定义结构字段顺序也错（必须 `Size` 在前）
- 修正后实测本机：P 组 12 个 CPU Set / E 组 4 个；`--cpusets <pid> e` 回读 4、`p` 回读 12、`--cpusets-clear` 回读 0，再设 e 仍回读 4
- 不可用时（Win7/8/8.1 或旧版 Win10）返回“系统不支持”，不会崩
- UI 资源调度页新增「CPU Sets 绑 E/P/清除」三个按钮，概览行显示 `CPU Sets 12/4`

## M12：使用频率画像 + 一键工作负载

- 首启问卷第 1 页新增 7 类软件使用频率（办公 / 浏览器 / 游戏 / 剪辑 / 大模型 / 3D / 开发，0–5 分）
- 第 2 页新增「按使用频率自动勾选」：按程序名与类别关键词匹配，自动勾最高频档位的常用程序（上限 8 个）；频率为 0 的类别对应程序自动进入“不需要”名单
- 频率写进 `profile.txt` 的 `usage=office=4,web=5,...`，设置页显示摘要，重跑引导即可调整
- `xse_daemon --auto-profile profile.txt` 直接读取问卷里的 `deny=` 程序名做自动压核名单，不再要求另写 `--auto-list`
- 新增 `xse_cli --profile <game|video|llm|3d|office> <pid>`，一次完成 4 项：优先级、P/E 亲和、CPU Sets、EcoQoS；实测同一进程四种配置均返回 `4/4 项已生效`
  - 游戏 / 大模型：HIGH + P 核 + CPU Sets P 组 + 退出节能
  - 剪辑 / 3D：HIGH + 恢复全核 + 清 CPU Sets + 退出节能
  - 办公 / 后台：让路 + E 核 + CPU Sets E 组 + 进 EcoQoS
- UI 资源调度页新增「游戏 / 剪辑 / 大模型 / 3D / 后台省电」一键按钮

## M13：工作集修剪（释放物理内存）

- 新增 `xse_cli --trim <pid>` 与 UI「释放内存（修剪工作集）」按钮，走 `EmptyWorkingSet`
- 实测：一个占用 218.1MB 工作集的 Python 进程，执行修剪后工作集降到 0MB（页面全部归还，进程仍存活）
- 失败路径（权限不足 / 进程已退出）返回明确提示，不会误报成功
- daemon 实测：`--auto --auto-profile build\profile-test.txt --once` 打印「从问卷画像读取 2 个“不需要”的程序」，随后正常扫描 358 个进程

**版本**：v0.12.0；net8 / net48 双目标发布，启动烟测 153.4MB 工作集、32 线程。

## M14：低内存模式（界面工作集回收）

- `profile.txt` 新增 `lowmemory=1`，默认开启；设置页新增勾选框「低内存模式（空闲 / 最小化时回收界面工作集，适合 8GB 及以下）」
- 启动后 8 秒执行一次强制回收；之后每 30 秒检查一次，仅当窗口最小化或已空闲 5 秒且工作集超过 40MB 时才回收，避免用户正在操作时抖动
- 实测（本机）：net8 单文件版启动 3 秒 139.9MB → 13 秒 **8.8MB**；net48 版 92.6MB → **3.6MB**
- 回收后用 UI Automation 切到「设置」页验证：进程存活、页面正常，工作集按需回升到 79.7MB，不是假死
- 修了一个配置回写 bug：`ApplyConfigToUi` 赋值勾选框会触发 `OnPreferenceChanged`，把刚读到的 `lowmemory` 又写成 0；加 `_applyingConfig` 守卫后不再自我覆盖

## M15：老架构自动优化 + 内存优先级

- 新增 `setMemoryPriority`（`SetProcessInformation` 的 `ProcessMemoryPriority`，Win8+ 动态取地址，Win7 上返回“不支持”不崩）
- CLI：`xse_cli --mem <pid> [low|normal]`；UI 资源调度页新增「内存优先级低 / 恢复正常」两个按钮
- `xse_daemon --auto` 不再要求 P/E 混合架构：
  - 混合架构：绑 E 核 + EcoQoS（原逻辑）
  - 老架构（无大小核）：`让路（BELOW_NORMAL + I/O 最低） + EcoQoS + 内存优先级 LOW`，不绑核
  - 新增 `--legacy` 参数可强制走老架构分支，方便在大小核机器上验证
- 实测 `--legacy --auto --auto-list autolist.txt --once`：python 忙进程命中，日志为「老架构让路 … 已降优先级 · 已进入 EcoQoS · 内存优先级低」，自动优化 1 个
- 一键负载配置从 4 项扩到 5 项（加入内存优先级）：`game` / `office` 实测均 `5/5 项已生效`
- 版本 v0.13.0：net8 / net48 双目标重新发布，启动烟测通过

## M16：按进程写 GPU 高性能偏好

- 新增 `setGpuPreferenceForPid`：`QueryFullProcessImageNameW` 取 PID 可执行路径，再写 `HKCU\Software\Microsoft\DirectX\UserGpuPreferences` 的 `GpuPreference`
- 偏好支持 `0=自动、1=省电、2=高性能`；原来只允许 1/2，现在可恢复自动
- 一键负载配置接入 GPU：游戏/剪辑/大模型/3D 写 2，后台省电写 0；配置项从 5 项扩到 **6 项**，实测 `game` 为 `6/6 项已生效`
- 实测注册表出现 python 路径的 `GpuPreference=2;`；提示文案明确“下次启动该程序生效”，不谎称立即生效
- UI 资源调度页新增「本进程→高性能 GPU」，直接对列表里选中的运行中进程操作
- 边界：该注册表项仅 Win10 1803+ 的 DirectX 用户 GPU 偏好支持，Win7/8 会返回失败提示

## M17：电源计划联动

- 新增 `core/src/power.cpp`：`PowerSetActiveScheme` 切换高性能 / 平衡 / 节能，`PowerGetActiveScheme` 回读
- 支持读取自定义计划的友好名（`PowerReadFriendlyName`），不再把厂商自定义计划显示成“未知”
- CLI：`xse_cli --power high|balanced|saver|status`
- 实测：初始 `平衡 · 平衡` → 切高性能 → 回读 `高性能` → 切回平衡 → 回读 `平衡`
- UI 资源调度页新增「高性能 / 平衡 / 查看当前」三个按钮
- 守护进程大小核路径也补上内存优先级 LOW：实测日志 `压核 python … 已进入 EcoQoS · 内存优先级低`
- 版本 v0.14.0：双目标重新发布；低内存模式复测 13 秒工作集 **7.6MB**

## M18：前台负载自动加速（--boost）

- daemon 新增 `--boost`：只对**前台窗口**做负载识别，命中游戏 / 视频 / 3D / 大模型关键词时自动执行
  - `HIGH` 优先级
  - CPU Sets 绑 P 组（软亲和，不硬绑掩码，避免游戏多线程被砍）
  - 退出 EcoQoS、内存优先级恢复 NORMAL
  - 写入 GPU 高性能偏好（下次启动该程序生效）
  - 同一 PID 只执行一次，避免每轮反复写
- 排除 GameBar / Explorer / 浏览器 / 编辑器 / 豆包等，防止把 shell 当游戏
- 实测：强制把某进程置前，daemon 日志 `[boost] 前台游戏 gameviewer pid=… · 5 项已生效（HIGH + GPU 高性能 + CPU Sets P 组）`
- `--boost` 可单独使用，不依赖 `--auto`；两者同时开时，前台进程会被排除在后台压制之外

## M19：名单预检，名单程序没开就直接跳过采样

- daemon 每轮先用 Toolhelp 快照做一次轻量检查：名单里的程序是否真的在运行
- 一个都没运行就不调用 `routeSample`（PDH + GPU 计数器 + 进程枚举全部跳过），只打一行日志
- 实测空名单：`[auto] 名单程序均未运行，跳过本轮采样（省 CPU）`，扫描 0、显存 0/0
- 16 秒实测常驻开销：**0.061% CPU / 12.0MB 工作集**（优化前同条件 0.516%）
- 名单里有程序运行时才走完整采样，不影响原有压制逻辑
- 版本 v0.15.0，双目标重新发布

## M20：守护进程单实例 + UI 开机自启面板

- daemon 启动即持有 `Local\XGSystemEngineDaemon` 互斥体，重复启动直接提示并退出，避免多份守护同时采样；进程结束后自动释放
- 实测：先起一个守护，再跑第二个 → `[guard] 已有守护进程在运行，本次退出`，退出码 0；杀掉第一个后可正常再起
- 设置页新增「引擎守护（常驻后台）」面板：状态行、启用开机自启、停用、立即启动、停止守护、刷新
- 开机自启写 `HKCU\Software\Microsoft\Windows\CurrentVersion\Run`，命令为
  `"<目录>\xse_daemon.exe" --auto --boost --auto-profile "<profile.txt>" --trim-mem 85 --interval 30`
- 全程 UI Automation 实测：点「立即启动」→ 守护进程数 1；点「停止守护」→ 0；点「启用开机自启」→ Run 项写入且守护启动；点「停用」→ Run 项删除
- 不需要管理员权限；关界面不会杀掉守护，引擎继续常驻

## M21：内存压力自动回收

- daemon 新增 `--trim-mem <百分比>`：每轮读 `GlobalMemoryStatusEx` 的 `dwMemoryLoad`，达到阈值才动手
- 只回收名单里**没有可见窗口**的后台进程工作集（`EmptyWorkingSet`），正在用的前台窗口不动
- 实测用 `--trim-mem 1` 强制触发：218.2MB 的 Python 进程被回收到 **0MB**，日志 `[mem] 内存压力 67% ≥ 1%，回收 1 个后台进程工作集`
- 默认守护命令启用 `--trim-mem 85`，即只在内存占用 ≥85% 时介入，平时不折腾
- 版本 v0.17.0：双目标重新发布；低内存模式复测 13 秒 **8.5MB**

## M22：全屏应用识别（不认识的游戏也能加速）

- 之前 `--boost` 只认程序名关键词，改名过的游戏 / 独立小众游戏会漏
- 新增窗口矩形与显示器边界比对：无边框全屏、独占全屏都算前台重负载
- 实测用一个与游戏无关的 `probeapp.exe` 创建全屏窗口：日志 `[boost] 前台全屏应用 probeapp pid=… · 5 项已生效 …（按全屏识别）`
- 浏览器、编辑器、Explorer、GameBar、豆包仍在排除名单里，避免把网页全屏误判成游戏

## M23：电源计划随负载联动

- daemon 新增 `--power-auto`：前台重负载出现在高性能电源计划上时自动切「高性能」，负载退出 3 轮后恢复**原来的**计划（原来是节能就回节能，不是一律回平衡）
- 实测：游戏期间 `高性能`，退出后 3 轮恢复 `平衡`；日志 `[power] 前台重负载，电源计划切到高性能` / `[power] 重负载已退出 3 轮，恢复原电源计划`
- 只在前台窗口全屏或命中游戏/视频/3D/大模型时触发，普通办公不来回切

## M24：守护心跳落盘 + UI 实时状态

- daemon 新增 `--status <文件>`，每轮原子写入：版本、轮次、自身 CPU、工作集、系统内存占用、累计加速次数、当前电源计划、最近加速目标、心跳时间
- 设置页守护面板每 15 秒读取一次，直接显示：`实时：CPU 0.00% · 13.1MB · 系统内存 69% · 已加速 1 次 · 电源 平衡`
- 写入先落 `.tmp` 再 `MoveFileEx` 替换，UI 不会读到半截文件；状态文件只有几百字节
- v0.18.0 双目标发布

## 发布打包 v1.0.0

Windows 两个安装目标 + 两个便携包，均为 x64：

| 文件 | 体积 | 说明 |
|---|---:|---|
| `dist/installer/XSE-Setup-1.0.0-Win10-11.exe` | 48.4 MB | 自带 .NET 8，当前用户安装，不需要管理员 |
| `dist/installer/XSE-Setup-1.0.0-Win7-8.exe` | 2.9 MB | .NET Framework 4.8 + UCRT（KB2999226） |
| `dist/XSE-Portable-1.0.0-Win10-11.zip` | 67.5 MB | 解压即用 |
| `dist/XSE-Portable-1.0.0-Win7-8.zip` | 2.2 MB | 解压即用 |

- 安装目录默认 `%LOCALAPPDATA%\Programs\XGSystemEngine`（Win7/8 版为 `...\XGSystemEngine-Win7`）
- 开始菜单快捷方式必建，桌面快捷方式可选；卸载在 Windows「应用和功能」里
- 实测安装：静默安装退出码 0，文件齐全，文件版本 1.0.0.0，图标 32×32 已嵌入，界面 10 秒工作集 7.2MB；卸载后目录与卸载注册表项均清空
- Win7/8 安装程序会检查 .NET Framework 4.8，缺失时提示并允许继续（需自行补装）
- 应用图标 `host/windows/XseShell/XSE.ico` 已加入 csproj，exe 与安装程序共用

## Android 双版本打包

| APK | 包名 | minSdk | APK | classes.dex | 方法数 |
|---|---|---|---:|---:|---:|
| `XSE-Full-1.1.0.apk` | com.xg.xse | 24（Android 7.0+） | 29,163 B | 32,544 B | 234 |
| `XSE-Lite-1.1.0.apk` | com.xg.xse.lite | 19（Android 4.4+） | 29,163 B | 30,148 B | 225 |

- 轻量版比标准版：APK 小 **16.3%**，dex 小 **23.1%**，方法数少 **27 个**
- 轻量版单 Activity、无第三方库、无动画、`hardwareAccelerated=false`，已声明 `android.hardware.type.watch` 可选特性，手表可独立安装
- 两版无任何 `uses-permission`，不申请存储/网络权限；无 root 只读，有 root 才写运行时状态
- 同一 release 密钥签名，证书 SHA-256 `9e58b539…884276`；源码与构建脚本在 `android/`，Linux 下直接跑 `build_apk.sh`
- 未连接安卓真机/模拟器，因此只给出可测的安装包与 dex 量化，不虚构 PSS 数字

## 下一步

1. 路由采样做成按需定时器，空闲时降到 0.1% 以下
2. UI 增加安卓无线 ADB 面板（配对 / 连接 / 一键优化），不再只靠 CLI
3. 找一台可写 cgroup2 的 Linux 真机跑通 `xse-bg` 并实测后台让路效果
4. 找一台安卓真机验证 ADB 优化链路的实际收益
