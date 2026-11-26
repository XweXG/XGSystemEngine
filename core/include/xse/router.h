#pragma once

#include <string>
#include <vector>

namespace xse {

struct RouteEntry {
    int pid = 0;
    std::string name;
    std::string path;
    std::string workload; // 工作负载标签（大模型 / 视频剪辑 / 三维渲染 / 游戏）
    double cpuPercent = 0.0;
    double gpuPercent = 0.0;
    std::string kind;    // 分类
    std::string advice;  // 可执行建议
};

struct RouteReport {
    bool gpuAvailable = false;
    int scanned = 0;
    std::string message;
    bool vramOk = false;
    unsigned vramTotalMB = 0;
    unsigned vramUsedMB = 0;
    std::vector<RouteEntry> entries;
};

// 采样 CPU（进程 CPU 时间差分）与 GPU（PDH），给出"该由谁干活"的判定。
RouteReport routeSample(unsigned settleMs, int maxEntries);

// 写入 Windows 图形设置里的每程序 GPU 首选。
// pref: 1 = 省电, 2 = 高性能
bool setGpuPreference(const std::string& utf8ExePath, int pref, std::string* error);

// 按 PID 取可执行路径后写 GPU 首选项；pref：0=自动、1=省电、2=高性能
bool setGpuPreferenceForPid(int pid, int pref, std::string* error);

// 进程级调度：1 = 前台加速（HIGH）；2 = 后台让路（低于正常 + I/O 最低）；3 = 恢复默认。
bool applyRoute(int pid, int mode, std::string* message);

} // namespace xse
