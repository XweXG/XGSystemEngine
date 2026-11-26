#pragma once

#include <string>
#include <vector>

namespace xse {

struct GpuPidUsage {
    int pid = 0;
    double percent = 0.0;
};

struct GpuSnapshot {
    bool available = false;
    unsigned settleMs = 0;
    std::string message;
    std::vector<GpuPidUsage> items;
};

// 通过 PDH 英文计数器 \GPU Engine(*)\Utilization Percentage 采样每进程 GPU 占用。
// 系统无 GPU 计数器（虚拟机/老驱动）时 available=false，调用方需如实展示。
GpuSnapshot sampleGpu(unsigned settleMs);

// 自身开销：CPU 百分比（相对整机）与工作集（KB）
struct SelfUsage {
    double cpuPercent = 0.0;
    unsigned long long workingSetKB = 0;
};

SelfUsage measureSelf(unsigned sampleMs);

} // namespace xse
