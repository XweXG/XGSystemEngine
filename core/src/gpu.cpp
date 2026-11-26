#ifndef _WIN32_WINNT
#define _WIN32_WINNT 0x0601
#endif

#include "xse/gpu.h"

#include <windows.h>
#include <pdh.h>
#include <pdhmsg.h>
#include <psapi.h>
#include <tlhelp32.h>
#include <algorithm>
#include <chrono>
#include <map>
#include <string>
#include <vector>

namespace xse {

namespace {

// PDH 实例名形如 pid_1234_luid_0x00000000_0x0000ABCD_phys_0_eng_0_engtype_3D
int parsePid(const std::wstring& instance) {
    size_t p = instance.find(L"pid_");
    if (p == std::wstring::npos) return 0;
    p += 4;
    int pid = 0;
    while (p < instance.size() && instance[p] >= L'0' && instance[p] <= L'9') {
        pid = pid * 10 + (instance[p] - L'0');
        ++p;
    }
    return pid;
}

} // namespace

GpuSnapshot sampleGpu(unsigned settleMs) {
    GpuSnapshot snap;
    snap.settleMs = settleMs;

    PDH_HQUERY query = nullptr;
    PDH_HCOUNTER counter = nullptr;

    if (PdhOpenQueryW(nullptr, 0, &query) != ERROR_SUCCESS) {
        snap.message = "PDH 查询创建失败";
        return snap;
    }

    // 英文计数器在本地化系统上也能用
    PDH_STATUS st = PdhAddEnglishCounterW(query, L"\\GPU Engine(*)\\Utilization Percentage", 0, &counter);
    if (st != ERROR_SUCCESS) {
        PdhCloseQuery(query);
        snap.message = "本机没有 GPU Engine 计数器（虚拟机或驱动未注册）";
        return snap;
    }

    PdhCollectQueryData(query);
    Sleep(settleMs);
    PdhCollectQueryData(query);

    DWORD bufSize = 0;
    DWORD itemCount = 0;
    st = PdhGetFormattedCounterArrayW(counter, PDH_FMT_DOUBLE, &bufSize, &itemCount, nullptr);
    if (st != PDH_MORE_DATA || bufSize == 0) {
        PdhCloseQuery(query);
        snap.message = "GPU 计数器读取为空";
        return snap;
    }

    std::vector<BYTE> buffer(bufSize);
    PDH_FMT_COUNTERVALUE_ITEM_W* items =
        reinterpret_cast<PDH_FMT_COUNTERVALUE_ITEM_W*>(buffer.data());

    st = PdhGetFormattedCounterArrayW(counter, PDH_FMT_DOUBLE, &bufSize, &itemCount, items);
    if (st != ERROR_SUCCESS) {
        PdhCloseQuery(query);
        snap.message = "GPU 计数器解析失败";
        return snap;
    }

    std::map<int, double> perPid;
    for (DWORD i = 0; i < itemCount; ++i) {
        if (items[i].FmtValue.CStatus != PDH_CSTATUS_VALID_DATA &&
            items[i].FmtValue.CStatus != PDH_CSTATUS_NEW_DATA) continue;
        int pid = parsePid(items[i].szName);
        if (pid <= 0) continue;
        double v = items[i].FmtValue.doubleValue;
        if (v < 0) v = 0;
        perPid[pid] += v;
    }

    PdhCloseQuery(query);

    snap.available = true;
    for (auto& kv : perPid) {
        GpuPidUsage u;
        u.pid = kv.first;
        u.percent = std::min(100.0, kv.second);
        snap.items.push_back(u);
    }
    std::sort(snap.items.begin(), snap.items.end(),
              [](const GpuPidUsage& a, const GpuPidUsage& b) { return a.percent > b.percent; });
    return snap;
}

SelfUsage measureSelf(unsigned sampleMs) {
    SelfUsage out;

    FILETIME c0, e0, k0, u0;
    if (!GetProcessTimes(GetCurrentProcess(), &c0, &e0, &k0, &u0)) return out;

    ULARGE_INTEGER k1, u1;
    k1.LowPart = k0.dwLowDateTime; k1.HighPart = k0.dwHighDateTime;
    u1.LowPart = u0.dwLowDateTime; u1.HighPart = u0.dwHighDateTime;
    unsigned long long startKernel = k1.QuadPart;
    unsigned long long startUser = u1.QuadPart;

    auto begin = std::chrono::steady_clock::now();
    Sleep(sampleMs);
    auto end = std::chrono::steady_clock::now();

    FILETIME c1, e1, k1f, u1f;
    if (!GetProcessTimes(GetCurrentProcess(), &c1, &e1, &k1f, &u1f)) return out;

    ULARGE_INTEGER k2, u2;
    k2.LowPart = k1f.dwLowDateTime; k2.HighPart = k1f.dwHighDateTime;
    u2.LowPart = u1f.dwLowDateTime; u2.HighPart = u1f.dwHighDateTime;

    unsigned long long cpu100ns = (k2.QuadPart - startKernel) + (u2.QuadPart - startUser);
    double wallMs = std::chrono::duration_cast<std::chrono::milliseconds>(end - begin).count();
    if (wallMs <= 0) wallMs = 1;

    SYSTEM_INFO si;
    GetSystemInfo(&si);

    // cpu100ns / 10000 = 毫秒 CPU 时间
    double cpuMs = static_cast<double>(cpu100ns) / 10000.0;
    out.cpuPercent = (cpuMs / (wallMs * si.dwNumberOfProcessors)) * 100.0;

    PROCESS_MEMORY_COUNTERS_EX pmc = {};
    pmc.cb = sizeof(pmc);
    if (GetProcessMemoryInfo(GetCurrentProcess(),
                             reinterpret_cast<PROCESS_MEMORY_COUNTERS*>(&pmc), sizeof(pmc))) {
        out.workingSetKB = static_cast<unsigned long long>(pmc.WorkingSetSize) / 1024;
    }
    return out;
}

} // namespace xse
