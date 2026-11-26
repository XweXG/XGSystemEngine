#ifndef _WIN32_WINNT
#define _WIN32_WINNT 0x0601
#endif

#include "xse/affinity.h"

#include <windows.h>
#include <vector>

namespace xse {

CorePlan planCores() {
    CorePlan plan;

    DWORD len = 0;
    GetLogicalProcessorInformationEx(RelationProcessorCore, nullptr, &len);
    if (len == 0) {
        plan.message = "枚举处理器拓扑失败";
        return plan;
    }

    std::vector<BYTE> buf(len);
    if (!GetLogicalProcessorInformationEx(
            RelationProcessorCore,
            reinterpret_cast<PSYSTEM_LOGICAL_PROCESSOR_INFORMATION_EX>(buf.data()), &len)) {
        plan.message = "枚举处理器拓扑失败";
        return plan;
    }

    unsigned pCores = 0, eCores = 0;
    DWORD off = 0;
    while (off + sizeof(DWORD) * 2 <= len) {
        auto* rec = reinterpret_cast<PSYSTEM_LOGICAL_PROCESSOR_INFORMATION_EX>(buf.data() + off);
        if (rec->Size == 0) break;
        if (rec->Relationship == RelationProcessorCore && rec->Processor.GroupCount > 0) {
            unsigned long long mask = static_cast<unsigned long long>(rec->Processor.GroupMask[0].Mask);
            WORD group = rec->Processor.GroupMask[0].Group;
            BYTE eff = rec->Processor.EfficiencyClass;
            if (eff > 0) { ++pCores; if (group == 0) plan.pMask |= mask; }
            else         { ++eCores; if (group == 0) plan.eMask |= mask; }
        }
        off += rec->Size;
    }

    // 全部 EfficiencyClass 为 0 视为非混合（AMD 全大核 / 老 Intel）
    plan.hybrid = (pCores > 0 && eCores > 0);
    if (!plan.hybrid) {
        plan.eMask = 0;
        plan.eLogical = 0;
        plan.pLogical = 0;
        DWORD_PTR sysMask = 0;
        DWORD_PTR procMask = 0;
        if (GetProcessAffinityMask(GetCurrentProcess(), &procMask, &sysMask)) {
            plan.pMask = static_cast<unsigned long long>(sysMask);
            for (unsigned i = 0; i < 64; ++i) if ((plan.pMask >> i) & 1ull) ++plan.pLogical;
        }
        plan.message = "非混合架构：全部视作 P 核，无 E 核可分流";
        return plan;
    }

    plan.pLogical = 0;
    for (unsigned i = 0; i < 64; ++i) if ((plan.pMask >> i) & 1ull) ++plan.pLogical;
    plan.eLogical = 0;
    for (unsigned i = 0; i < 64; ++i) if ((plan.eMask >> i) & 1ull) ++plan.eLogical;
    plan.message = "P 核 " + std::to_string(pCores) + " 个 / E 核 " + std::to_string(eCores) +
                   " 个（逻辑处理器 " + std::to_string(plan.pLogical) + " + " +
                   std::to_string(plan.eLogical) + "）";
    return plan;
}

namespace {

bool setMask(int pid, unsigned long long mask, std::string& err, bool needQuery) {
    if (mask == 0) { err = "目标核掩码为空"; return false; }

    DWORD access = PROCESS_SET_INFORMATION | PROCESS_QUERY_LIMITED_INFORMATION;
    if (needQuery) access |= PROCESS_QUERY_INFORMATION;
    HANDLE h = OpenProcess(access, FALSE, static_cast<DWORD>(pid));
    if (!h) {
        err = "打开进程失败（需要管理员权限，或进程受保护）";
        return false;
    }

    DWORD_PTR sysMask = 0, procMask = 0;
    if (!GetProcessAffinityMask(h, &procMask, &sysMask)) {
        CloseHandle(h);
        err = "读取进程亲和掩码失败";
        return false;
    }

    unsigned long long target = mask & static_cast<unsigned long long>(sysMask);
    if (target == 0) {
        CloseHandle(h);
        err = "该机器上不存在此掩码对应的核（可能核数不足或被系统屏蔽）";
        return false;
    }

    if (!SetProcessAffinityMask(h, static_cast<DWORD_PTR>(target))) {
        CloseHandle(h);
        err = "设置亲和掩码失败：错误码 " + std::to_string(GetLastError());
        return false;
    }

    // 回读确认，避免"设置了但没生效"
    DWORD_PTR after = 0;
    GetProcessAffinityMask(h, &after, &sysMask);
    CloseHandle(h);
    if (static_cast<unsigned long long>(after) != target) {
        err = "设置后回读不一致（进程可能已退出或拒绝）";
        return false;
    }
    err.clear();
    return true;
}

} // namespace

bool applyAffinity(int pid, bool foreground, std::string& err) {
    CorePlan plan = planCores();
    if (foreground) return setMask(pid, plan.pMask, err, true);
    if (!plan.hybrid) { err = "非混合架构：没有 E 核，后台进程只能降优先级"; return false; }
    return setMask(pid, plan.eMask, err, true);
}

bool restoreAffinity(int pid, std::string& err) {    HANDLE h = OpenProcess(PROCESS_SET_INFORMATION | PROCESS_QUERY_LIMITED_INFORMATION, FALSE,
                           static_cast<DWORD>(pid));
    if (!h) { err = "打开进程失败（需要管理员权限）"; return false; }
    DWORD_PTR sysMask = 0, procMask = 0;
    bool ok = GetProcessAffinityMask(h, &procMask, &sysMask) &&
              SetProcessAffinityMask(h, sysMask);
    CloseHandle(h);
    if (!ok) { err = "恢复全核失败：错误码 " + std::to_string(GetLastError()); return false; }
    err.clear();
    return true;
}

namespace {

struct PowerThrottlingState {
    unsigned Version;
    unsigned ControlMask;
    unsigned StateMask;
};

const unsigned kThrottlingVersion = 1;
const unsigned kExecutionSpeed = 0x1;
const int kProcessPowerThrottlingClass = 4; // SetProcessInformation 的 ProcessPowerThrottling
const int kNtPowerThrottling = 77;          // NtQueryInformationProcess 的 ProcessPowerThrottling

typedef BOOL(WINAPI* SetProcessInformationFn)(HANDLE, int, void*, unsigned);

SetProcessInformationFn loadSetProcessInformation() {
    HMODULE k32 = GetModuleHandleW(L"kernel32.dll");
    if (!k32) return nullptr;
    return reinterpret_cast<SetProcessInformationFn>(
        GetProcAddress(k32, "SetProcessInformation"));
}

} // namespace

bool setEcoQos(int pid, bool on, std::string& err) {
    SetProcessInformationFn fn = loadSetProcessInformation();
    if (!fn) {
        err = "系统不支持 SetProcessInformation（需 Win8.1 以上）";
        return false;
    }
    HANDLE h = OpenProcess(PROCESS_SET_INFORMATION | PROCESS_QUERY_LIMITED_INFORMATION, FALSE,
                           static_cast<DWORD>(pid));
    if (!h) {
        err = "打开进程失败（需要管理员权限，或进程受保护）";
        return false;
    }
    PowerThrottlingState st{kThrottlingVersion, kExecutionSpeed, on ? kExecutionSpeed : 0u};
    BOOL ok = fn(h, kProcessPowerThrottlingClass, &st, sizeof(st));
    DWORD last = GetLastError();
    CloseHandle(h);
    if (!ok) {
        err = "设置 EcoQoS 失败：错误码 " + std::to_string(last);
        return false;
    }
    err.clear();
    return true;
}

bool queryEcoQos(int pid, bool& on, std::string& err) {
    typedef long(NTAPI * NtQueryInformationProcessFn)(HANDLE, int, void*, unsigned, unsigned*);
    HMODULE ntdll = GetModuleHandleW(L"ntdll.dll");
    if (!ntdll) { err = "ntdll 不可用"; return false; }
    NtQueryInformationProcessFn fn = reinterpret_cast<NtQueryInformationProcessFn>(
        GetProcAddress(ntdll, "NtQueryInformationProcess"));
    if (!fn) { err = "NtQueryInformationProcess 不可用"; return false; }

    HANDLE h = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, FALSE, static_cast<DWORD>(pid));
    if (!h) { err = "打开进程失败（需要管理员权限）"; return false; }

    PowerThrottlingState st{kThrottlingVersion, 0, 0};
    unsigned retLen = 0;
    long status = fn(h, kNtPowerThrottling, &st, sizeof(st), &retLen);
    CloseHandle(h);
    if (status != 0) {
        err = "查询 PowerThrottling 失败：NTSTATUS " + std::to_string(status);
        return false;
    }
    on = (st.StateMask & kExecutionSpeed) != 0;
    err.clear();
    return true;
}

bool setMemoryPriority(int pid, unsigned priority, std::string& err) {
    SetProcessInformationFn fn = loadSetProcessInformation();
    if (!fn) {
        err = "系统不支持 SetProcessInformation 内存优先级（需 Win8 以上）";
        return false;
    }
    HANDLE h = OpenProcess(PROCESS_SET_INFORMATION | PROCESS_QUERY_LIMITED_INFORMATION, FALSE,
                           static_cast<DWORD>(pid));
    if (!h) {
        err = "打开进程失败（需要管理员权限，或进程受保护）";
        return false;
    }
    struct MemPriorityInfo { ULONG MemoryPriority; } info{priority};
    BOOL ok = fn(h, 0, &info, sizeof(info)); // ProcessMemoryPriority = 0
    DWORD last = GetLastError();
    CloseHandle(h);
    if (!ok) {
        err = "设置内存优先级失败：错误码 " + std::to_string(last);
        return false;
    }
    err.clear();
    return true;
}

namespace {

// 与 SYSTEM_CPU_SET_INFORMATION 前 32 字节一致的最小结构
struct XseCpuSetInfo {
    ULONG Size;
    ULONG Type;
    ULONG Id;
    USHORT Group;
    UCHAR LogicalProcessorIndex;
    UCHAR CoreIndex;
    UCHAR LastLevelCacheIndex;
    UCHAR NumaNodeIndex;
    UCHAR EfficiencyClass;
    UCHAR AllFlags;
    ULONG Reserved;
    unsigned long long AllocationTag;
};

// 注意参数顺序：Information, BufferLength, ReturnedLength, Process, Flags
typedef BOOL(WINAPI* GetSystemCpuSetInformationFn)(XseCpuSetInfo*, ULONG, PULONG, HANDLE, ULONG);
typedef BOOL(WINAPI* SetProcessDefaultCpuSetsFn)(HANDLE, const ULONG*, ULONG);
typedef BOOL(WINAPI* GetProcessDefaultCpuSetsFn)(HANDLE, ULONG*, ULONG, PULONG);

struct CpuSetApis {
    GetSystemCpuSetInformationFn getSystem = nullptr;
    SetProcessDefaultCpuSetsFn setDefault = nullptr;
    GetProcessDefaultCpuSetsFn getDefault = nullptr;
};

CpuSetApis loadCpuSetApis() {
    CpuSetApis a;
    HMODULE k32 = GetModuleHandleW(L"kernel32.dll");
    if (!k32) return a;
    a.getSystem = reinterpret_cast<GetSystemCpuSetInformationFn>(
        GetProcAddress(k32, "GetSystemCpuSetInformation"));
    a.setDefault = reinterpret_cast<SetProcessDefaultCpuSetsFn>(
        GetProcAddress(k32, "SetProcessDefaultCpuSets"));
    a.getDefault = reinterpret_cast<GetProcessDefaultCpuSetsFn>(
        GetProcAddress(k32, "GetProcessDefaultCpuSets"));
    return a;
}

std::vector<XseCpuSetInfo> enumerateCpuSets(const CpuSetApis& api, std::string& err) {
    std::vector<XseCpuSetInfo> out;
    if (!api.getSystem) { err = "系统不支持 GetSystemCpuSetInformation（需 Win10 1709+）"; return out; }

    ULONG len = 0;
    std::vector<BYTE> buf(64 * 1024);
    if (!api.getSystem(reinterpret_cast<XseCpuSetInfo*>(buf.data()),
                       static_cast<ULONG>(buf.size()), &len, GetCurrentProcess(), 0)) {
        if (GetLastError() == ERROR_INSUFFICIENT_BUFFER && len > 0) {
            buf.resize(len + 1024);
            if (!api.getSystem(reinterpret_cast<XseCpuSetInfo*>(buf.data()),
                               static_cast<ULONG>(buf.size()), &len, GetCurrentProcess(), 0)) {
                err = "读取 CPU Sets 失败：错误码 " + std::to_string(GetLastError());
                return out;
            }
        } else {
            err = "读取 CPU Sets 失败：错误码 " + std::to_string(GetLastError());
            return out;
        }
    }

    DWORD off = 0;
    while (off + sizeof(XseCpuSetInfo) <= len) {
        auto* info = reinterpret_cast<XseCpuSetInfo*>(buf.data() + off);
        if (info->Size == 0) break;
        out.push_back(*info);
        off += info->Size;
    }
    err.clear();
    return out;
}

} // namespace

CpuSetPlan planCpuSets() {
    CpuSetPlan plan;
    CpuSetApis api = loadCpuSetApis();
    if (!api.getSystem || !api.setDefault) {
        plan.message = "系统不支持 CPU Sets（需 Win10 1709+）";
        return plan;
    }

    CorePlan cores = planCores();
    std::string err;
    std::vector<XseCpuSetInfo> sets = enumerateCpuSets(api, err);
    if (sets.empty()) { plan.message = err; return plan; }

    unsigned p = 0, e = 0;
    for (size_t i = 0; i < sets.size(); ++i) {
        if (sets[i].Group != 0) continue;
        unsigned bit = 1u << sets[i].LogicalProcessorIndex;
        if (cores.pMask & bit) ++p;
        else if (cores.eMask & bit) ++e;
    }
    plan.ok = true;
    plan.pCount = p;
    plan.eCount = e;
    plan.message = "CPU Sets：P 组 " + std::to_string(p) + " 个 / E 组 " +
                   std::to_string(e) + " 个（共 " + std::to_string(sets.size()) + " 个）";
    return plan;
}

bool applyCpuSets(int pid, bool foreground, std::string& err) {
    CpuSetApis api = loadCpuSetApis();
    if (!api.getSystem || !api.setDefault) {
        err = "系统不支持 CPU Sets（需 Win10 1709+）";
        return false;
    }

    CorePlan cores = planCores();
    if (!foreground && !cores.hybrid) {
        err = "非混合架构：没有 E 核，CPU Sets 只支持 P 组";
        return false;
    }

    std::string e;
    std::vector<XseCpuSetInfo> sets = enumerateCpuSets(api, e);
    if (sets.empty()) { err = e; return false; }

    std::vector<ULONG> ids;
    for (size_t i = 0; i < sets.size(); ++i) {
        if (sets[i].Group != 0) continue;
        unsigned bit = 1u << sets[i].LogicalProcessorIndex;
        bool match = foreground ? (cores.pMask & bit) != 0 : (cores.eMask & bit) != 0;
        if (match) ids.push_back(sets[i].Id);
    }
    if (ids.empty()) {
        err = foreground ? "没有可用的 P 组 CPU Set" : "没有可用的 E 组 CPU Set";
        return false;
    }

    HANDLE h = OpenProcess(PROCESS_SET_INFORMATION | PROCESS_QUERY_LIMITED_INFORMATION, FALSE,
                           static_cast<DWORD>(pid));
    if (!h) { err = "打开进程失败（需要管理员权限，或进程受保护）"; return false; }

    BOOL ok = api.setDefault(h, ids.data(), static_cast<ULONG>(ids.size()));
    DWORD last = GetLastError();
    CloseHandle(h);
    if (!ok) { err = "设置默认 CPU Sets 失败：错误码 " + std::to_string(last); return false; }

    unsigned got = queryCpuSetCount(pid, e);
    if (got == 0) { err = "设置后回读为 0，可能被系统忽略"; return false; }
    err.clear();
    return true;
}

bool clearCpuSets(int pid, std::string& err) {
    CpuSetApis api = loadCpuSetApis();
    if (!api.setDefault) { err = "系统不支持 SetProcessDefaultCpuSets"; return false; }
    HANDLE h = OpenProcess(PROCESS_SET_INFORMATION | PROCESS_QUERY_LIMITED_INFORMATION, FALSE,
                           static_cast<DWORD>(pid));
    if (!h) { err = "打开进程失败（需要管理员权限）"; return false; }
    BOOL ok = api.setDefault(h, nullptr, 0);
    CloseHandle(h);
    if (!ok) { err = "清空 CPU Sets 失败：错误码 " + std::to_string(GetLastError()); return false; }
    err.clear();
    return true;
}

unsigned queryCpuSetCount(int pid, std::string& err) {
    CpuSetApis api = loadCpuSetApis();
    if (!api.getDefault) { err = "系统不支持 GetProcessDefaultCpuSets"; return 0; }
    HANDLE h = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION | PROCESS_SET_INFORMATION, FALSE,
                           static_cast<DWORD>(pid));
    if (!h) { err = "打开进程失败"; return 0; }

    ULONG ids[256];
    ULONG count = 0;
    BOOL ok = api.getDefault(h, ids, 256, &count);
    CloseHandle(h);
    if (!ok) { err = "读取默认 CPU Sets 失败：错误码 " + std::to_string(GetLastError()); return 0; }
    err.clear();
    return count;
}

} // namespace xse
