#pragma once

#include <string>

namespace xse {

struct CorePlan {
    bool hybrid = false;          // 是否为 P/E 混合架构（Intel 12 代起）
    unsigned pLogical = 0;        // P 核逻辑处理器数（含 SMT 兄弟）
    unsigned eLogical = 0;        // E 核逻辑处理器数
    unsigned long long pMask = 0; // P 核亲和掩码（group 0）
    unsigned long long eMask = 0; // E 核亲和掩码（group 0）
    std::string message;
};

CorePlan planCores();

// 把进程整体绑到 P 核（foreground=true）或 E 核（false）；失败时 err 带原因
bool applyAffinity(int pid, bool foreground, std::string& err);

// 恢复到系统全部可用核
bool restoreAffinity(int pid, std::string& err);

// EcoQoS（Windows 11 效率模式 / 任务管理器绿叶）：把进程标成可降速
bool setEcoQos(int pid, bool on, std::string& err);

// 查询当前是否处于 EcoQoS（走 NtQueryInformationProcess 的 ProcessPowerThrottling=77）
bool queryEcoQos(int pid, bool& on, std::string& err);

// 进程内存优先级（Win8+）：2=LOW、5=NORMAL；老机器上可让后台页更早被回收
bool setMemoryPriority(int pid, unsigned priority, std::string& err);

struct CpuSetPlan {
    bool ok = false;
    unsigned pCount = 0;
    unsigned eCount = 0;
    std::string message;
};

// CPU Sets：Win10 1709+ 的软亲和，比掩码更适合未来大小核与 >64 逻辑处理器
CpuSetPlan planCpuSets();

// 把进程默认 CPU Sets 设为 P 组（foreground=true）或 E 组；0 个可用时失败
bool applyCpuSets(int pid, bool foreground, std::string& err);

// 清空默认 CPU Sets，恢复"任意核"（不是掩码恢复）
bool clearCpuSets(int pid, std::string& err);

// 查询当前默认 CPU Sets 数量；0 表示未限制
unsigned queryCpuSetCount(int pid, std::string& err);

} // namespace xse
