#include "xse/model.h"

#include <algorithm>

namespace xse {

const char* toString(CpuVendor v) {
    switch (v) {
        case CpuVendor::Intel: return "Intel";
        case CpuVendor::AMD: return "AMD";
        case CpuVendor::Qualcomm: return "Qualcomm";
        case CpuVendor::MediaTek: return "MediaTek";
        case CpuVendor::Arm: return "Arm";
        default: return "Unknown";
    }
}

const char* vendorKey(CpuVendor v) {
    switch (v) {
        case CpuVendor::Intel: return "intel";
        case CpuVendor::AMD: return "amd";
        case CpuVendor::Qualcomm: return "qualcomm";
        case CpuVendor::MediaTek: return "mediatek";
        case CpuVendor::Arm: return "arm";
        default: return "unknown";
    }
}

const char* toString(HardwareTier t) {
    switch (t) {
        case HardwareTier::G0: return "G0 现代";
        case HardwareTier::G1: return "G1 中期";
        case HardwareTier::G2: return "G2 老旧";
        case HardwareTier::G3: return "G3 临界";
        default: return "unknown";
    }
}

const char* toString(Risk r) {
    switch (r) {
        case Risk::Low: return "low";
        case Risk::Medium: return "medium";
        case Risk::High: return "high";
        default: return "unknown";
    }
}

static HardwareTier decideTier(const Topology& t) {
    if (t.ramMB > 0 && t.ramMB <= 4096) return HardwareTier::G3;
    if (t.hybrid || t.x3d) return HardwareTier::G0;
    if (t.avx2) return HardwareTier::G1;
    return HardwareTier::G2;
}

static void addPreloadActions(Plan& plan, const Topology& t, const Capabilities& c) {
    if (c.prefetchVirtualMemory) {
        plan.actions.push_back({
            "preload.pvm", "应用预读（工作集直填）",
            "PrefetchVirtualMemory 将主模块与依赖读入工作集",
            Risk::Low, true,
            t.ramMB <= 8192 ? "内存偏小，单次预热预算收紧到 200MB" : "内存充足，可按应用预算 400MB"
        });
    } else {
        plan.actions.push_back({
            "preload.seq", "应用预读（顺序读填缓存）",
            "CreateFile + ReadFile 顺序读取主模块与依赖，填充 standby list",
            Risk::Low, true,
            "本机无 PrefetchVirtualMemory，走降级路径；HDD 收益显著，SSD 收益有限"
        });
    }

    if (t.ramMB <= 8192) {
        plan.actions.push_back({
            "preload.cap", "预热池上限收紧",
            "按可用内存动态计算预热池，上限 15%",
            Risk::Low, true,
            "低内存机型预热过多会触发换页，反而拖慢冷启动"
        });
    }
}

static void addSchedulingActions(Plan& plan, const Topology& t) {
    if (t.hybrid) {
        plan.actions.push_back({
            "sched.threadDirector", "落核策略（尊重 Thread Director）",
            "仅设置优先级与 QoS，不硬钉核心；由 OS 结合硬件提示落核",
            Risk::Low, true,
            "硬钉 E-core 会摧毁单线程性能"
        });
        plan.actions.push_back({
            "sched.pcore", "前台进程优先吃 P-core",
            "SetPriorityClass(HIGH) + 前台线程 THREAD_PRIORITY_HIGHEST",
            Risk::Low, true,
            "仅在检测到前台全屏/游戏时启用"
        });
    } else {
        plan.actions.push_back({
            "sched.affinity", "物理核优先亲和",
            "SetProcessAffinityMask 避开 SMT 兄弟核",
            Risk::Medium, true,
            "老平台调度器较弱，显式亲和收益明显；但会限制多线程扩展"
        });
    }

    plan.actions.push_back({
        "sched.mmcss", "多媒体线程提升",
        "AvSetMmThreadCharacteristics 注册为 Games/Pro Audio",
        Risk::Low, true,
        "减少被系统后台任务抢占的概率"
    });
}

static void addPowerActions(Plan& plan, const Topology& t, const Capabilities& c) {
    if (c.osBuild >= 10240) {
        plan.actions.push_back({
            "power.boost", "睿频策略（PERFBOOSTMODE）",
            "powercfg 设置处理器性能提升模式为 aggressive",
            Risk::Medium, true,
            "笔记本机型需先读散热能力，温度墙低则保持默认"
        });
    } else {
        plan.actions.push_back({
            "power.legacy", "处理器状态上限",
            "powercfg 设置最大处理器状态 100%",
            Risk::Low, true,
            "本机无 PERFBOOSTMODE，只能调整状态上限"
        });
    }

    if (t.ramMB > 0 && t.ramMB <= 8192) {
        plan.actions.push_back({
            "power.eco", "低内存节能优先",
            "降低后台进程 I/O 优先级，保留前台电源预算",
            Risk::Low, true,
            "内存不足时功耗让位于响应速度"
        });
    }
}

static void addTelemetryActions(Plan& plan, const Capabilities& c) {
    plan.actions.push_back({
        "tele.metrics", "基础遥测",
        "读取进程 CPU/IO/工作集与系统内存压力，作为策略输入",
        Risk::Low, true,
        c.osBuild >= 10240 ? "Win10+ 可叠加 ETW DPC/ISR 采样" : "老系统 ETW provider 不全，仅用基础计数器"
    });
}

Plan buildPlan(const Topology& topo, const Capabilities& caps) {
    Plan plan;
    plan.tier = decideTier(topo);

    addTelemetryActions(plan, caps);
    addSchedulingActions(plan, topo);
    addPowerActions(plan, topo, caps);
    addPreloadActions(plan, topo, caps);

    // G2/G3 默认关闭中高风险项
    if (plan.tier == HardwareTier::G2 || plan.tier == HardwareTier::G3) {
        for (auto& a : plan.actions) {
            if (a.risk != Risk::Low) a.enabledByDefault = false;
        }
        plan.actions.push_back({
            "guard.conservative", "保守档默认开启",
            "高风险项一律置为手动开启，并逐条提示代价",
            Risk::Low, true,
            "老机型散热与供电衰减，激进调优的实际结果是更早降频"
        });
    }

    std::stable_sort(plan.actions.begin(), plan.actions.end(),
                     [](const Action& a, const Action& b) { return !a.enabledByDefault && b.enabledByDefault; });

    return plan;
}

} // namespace xse
