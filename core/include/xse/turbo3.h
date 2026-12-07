#pragma once

// XSE 3.0 · Windows 内核级性能面
// 目标：把“大小核怎么用、指令集能吃到哪一档、NPU/驱动有没有、系统调度参数怎么落”
// 四件事做成可读、可写、可回滚的一条链路。所有写操作都遵循 读原值 → 快照 → 写 →
// 回读校验 → 不一致回滚，绝不静默改坏系统。

#include <string>
#include <vector>

namespace xse {

// ---------------------------------------------------------------- 核心分档

enum class CoreKind {
    Uniform = 0,  // 统一核（无大小核设计的机型：AMD 全大核、老 Intel、部分至强）
    P = 1,        // 性能核
    E = 2,        // 能效核
    LPE = 3       // 低功耗能效核（Intel 14 代 / Lunar Lake 的 LP E-core）
};

const char* toString(CoreKind k);

struct CoreGroup {
    CoreKind kind = CoreKind::Uniform;
    unsigned physical = 0;   // 物理核数
    unsigned logical = 0;    // 逻辑处理器数
    unsigned maxMHz = 0;     // 组内最高频率（拿不到为 0）
    unsigned long long maskGroup0 = 0;       // group 0 掩码（>64 逻辑处理器时仅供参考）
    std::vector<unsigned> cpuSetIds;         // 跨 group 的完整 CPU Set 列表
    std::vector<unsigned> logicalIndex;      // 逻辑处理器序号
};

struct CpuProfile3 {
    bool hybrid = false;       // 是否混合架构
    bool threeTier = false;    // 是否存在 P / E / LPE 三级
    bool cpuSetsOk = false;    // CPU Sets 是否可用
    bool fallback = false;     // 是否走“无大小核兜底”
    unsigned pPhysical = 0, ePhysical = 0, lpePhysical = 0;
    unsigned pLogical = 0, eLogical = 0, lpeLogical = 0;
    unsigned totalLogical = 0;
    std::string mode;          // 统一调度 / 双档混合 / 三档混合 / 兜底统一
    std::string detail;
    std::vector<CoreGroup> groups;
};

// 按 EfficiencyClass + SMT 标志 + CPU Sets 做三级分档；
// 任何一步拿不到就降级到统一调度，并在 fallback 里标记，不阻断调用方。
CpuProfile3 profileCpu3();

// ---------------------------------------------------------------- 指令集矩阵

struct IsaMatrix {
    bool sse2 = false, sse42 = false;
    bool avx = false, avx2 = false, fma3 = false;
    bool bmi1 = false, bmi2 = false;
    bool aesni = false, sha = false, gfni = false, vaes = false;
    bool avx512f = false, avx512bw = false, avx512dq = false, avx512vl = false,
         avx512vnni = false;
    bool amx_bf16 = false, amx_int8 = false;
    unsigned xcr0 = 0;      // XSAVE 状态位：1=SSE 2=AVX 4=AVX-512
    unsigned level = 0;     // 0 通用 / 1 SSE4.2 / 2 AVX2 / 3 AVX-512 / 4 AMX
    std::string levelName;  // 人话档位
    std::string features;   // 逗号分隔的能力串，供 UI 直接展示
    std::string limitReason; // 为什么没到更高档（OS 未开 ZMM 状态 / CPU 不支持）
};

IsaMatrix detectIsa();

// ---------------------------------------------------------------- 加速器

struct AccelDevice {
    std::string name;
    std::string kind;        // GPU / NPU / 计算加速器
    std::string vendor;      // Intel / AMD / NVIDIA / Qualcomm / Microsoft
    std::string driver;      // 驱动版本（拿得到就填）
    unsigned memoryMB = 0;   // 显存 / 专用内存，拿不到为 0
    bool npu = false;
};

struct AccelReport {
    bool ok = false;
    bool npuPresent = false;
    bool gpuPresent = false;
    unsigned count = 0;
    std::string message;
    std::string aiHint;      // NPU 存在时给用户的“能干什么”一句话
    std::vector<AccelDevice> devices;
};

// 走注册表 Enum\PCI 的 ComputeAccelerator 设备类（NPU 官方类 GUID）
// + Display 类（GPU），不依赖 DXGI/DXCore，Win7 起可用。
AccelReport detectAccelerators();

// ---------------------------------------------------------------- 内核参数写入

struct TuneStep {
    std::string id;
    std::string target;      // 注册表路径或电源设置 GUID
    std::string before;
    std::string after;
    bool ok = false;
    bool reboot = false;     // 是否需要重启才生效
    bool skipped = false;    // 值本来就是目标值
    std::string detail;
};

struct TuneReport {
    int level = 1;
    int total = 0, applied = 0, failed = 0, skipped = 0, reboot = 0;
    bool elevated = false;
    std::string profile;     // 日常 / 游戏 / 极限
    std::string summary;
    std::vector<TuneStep> steps;
};

// level：1=日常（低延迟优先，温和）2=游戏（前台独占优先）3=极限（满频满核，发热明显）
// dryRun=true 只读原值不写，供“诊断”页预览。
TuneReport applyKernelTune(int level, bool dryRun);

// 把上一次 applyKernelTune 的每一步按 before 值写回；返回回滚结果。
TuneReport revertKernelTune();

// 是否还有可回滚的持久快照
bool hasTuneSnapshot();
std::string tuneSnapshotPath();

// 查询当前关键参数现状（不写），用于诊断页
TuneReport queryKernelTune();

// ---------------------------------------------------------------- 进程/线程级

struct BoostResult {
    bool ok = false;
    int mode = 0;              // 1 前台 2 后台 3 游戏 4 恢复
    std::string binding;       // P 核 / E 核 / 全核
    std::string detail;
    std::vector<std::string> applied;   // 实际生效的动作
    std::vector<std::string> failed;    // 失败的动作与原因
};

// mode：1 前台加速、2 后台让路、3 游戏（前台 + MMCSS）、4 恢复默认
// 无大小核机型自动走“全核 + 优先级 + 关节流”的兜底路径，不报错。
BoostResult boostProcess(int pid, int mode);

// 全局一键：按当前画像把系统级参数与自身进程拉到性能态
BoostResult boostSystem(int level);

} // namespace xse
