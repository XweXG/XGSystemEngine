#pragma once

#include <string>
#include <vector>

namespace xse {

enum class CpuVendor { Unknown, Intel, AMD, Qualcomm, MediaTek, Arm };
enum class HardwareTier { G0, G1, G2, G3 };
enum class Risk { Low, Medium, High };

// 机器拓扑：引擎做任何决策前的唯一事实来源。
struct Topology {
    CpuVendor vendor = CpuVendor::Unknown;
    std::string brand;

    unsigned physicalCores = 0;
    unsigned logicalCores = 0;
    unsigned pCores = 0;          // 性能核（Intel 混合架构）
    unsigned eCores = 0;          // 能效核（Intel 混合架构）
    unsigned smtCores = 0;        // 支持 SMT 的物理核数
    unsigned packages = 1;        // 物理封装数
    unsigned l3Instances = 0;     // L3 实例数，AMD 上等价于 CCD 数
    unsigned l3SizeKB = 0;        // 单个 L3 实例容量

    bool hybrid = false;          // 是否 P/E 混合架构
    bool x3d = false;             // 是否 3D V-Cache
    bool avx2 = false;            // 指令集基线
    bool efficiencyClassSupported = false;

    unsigned ramMB = 0;
};

// 能力探测结果：所有 API 调用前必须先过这一层。
struct Capabilities {
    std::string osName;
    std::string osVersion;
    unsigned osBuild = 0;
    bool prefetchVirtualMemory = false;  // Win8+
    bool gameMode = false;               // Win10 1803+
    bool adpf = false;                   // Android 12+
    bool seDebugPrivilege = true;        // 提权后可获得
};

struct Action {
    std::string id;
    std::string title;
    std::string mechanism;   // 具体接口/机制
    Risk risk = Risk::Low;
    bool enabledByDefault = true;
    std::string note;
};

struct Plan {
    HardwareTier tier = HardwareTier::G1;
    std::vector<Action> actions;
};

const char* toString(CpuVendor v);
const char* toString(HardwareTier t);
const char* toString(Risk r);
const char* vendorKey(CpuVendor v);

Topology detectTopology();
Capabilities detectCapabilities();
Plan buildPlan(const Topology& topo, const Capabilities& caps);

std::string toText(const Topology& topo, const Capabilities& caps, const Plan& plan);
std::string toJson(const Topology& topo, const Capabilities& caps, const Plan& plan);

} // namespace xse
