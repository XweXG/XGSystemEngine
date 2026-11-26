#ifndef _WIN32_WINNT
#define _WIN32_WINNT 0x0601
#endif

#include "xse/model.h"

#include <windows.h>
#include <cpuid.h>

#include <cctype>
#include <cstdio>
#include <cstring>
#include <vector>

namespace xse {

static void cpuidEx(unsigned leaf, unsigned sub, unsigned out[4]) {
    __cpuid_count(leaf, sub, out[0], out[1], out[2], out[3]);
}

static void cpuidLeaf(unsigned leaf, unsigned out[4]) {
    __cpuid(leaf, out[0], out[1], out[2], out[3]);
}

static CpuVendor vendorFromString(const char* v) {
    if (std::strcmp(v, "GenuineIntel") == 0) return CpuVendor::Intel;
    if (std::strcmp(v, "AuthenticAMD") == 0) return CpuVendor::AMD;
    if (std::strncmp(v, "ARM", 3) == 0) return CpuVendor::Arm;
    return CpuVendor::Unknown;
}

// 读取 CPU 品牌字符串（0x80000002..0x80000004 共 48 字节）
static std::string readBrand() {
    unsigned maxExt = 0;
    unsigned r[4];
    cpuidLeaf(0x80000000u, r);
    maxExt = r[0];
    if (maxExt < 0x80000004u) return "unknown";

    char buf[49] = {0};
    for (unsigned i = 0; i < 3; ++i) {
        cpuidLeaf(0x80000002u + i, r);
        std::memcpy(buf + i * 16, r, 16);
    }
    // 去掉首尾空白
    std::string s(buf);
    const char* ws = " \t";
    size_t b = s.find_first_not_of(ws);
    size_t e = s.find_last_not_of(ws);
    if (b == std::string::npos) return "unknown";
    return s.substr(b, e - b + 1);
}

static bool hasAvx2() {
    unsigned r[4];
    cpuidLeaf(1, r);
    // ECX bit 27 = OSXSAVE，28 = AVX
    if ((r[2] & (1u << 27)) == 0 || (r[2] & (1u << 28)) == 0) return false;

    unsigned maxBasic = 0;
    cpuidLeaf(0, r);
    maxBasic = r[0];
    if (maxBasic < 7) return false;

    cpuidEx(7, 0, r);
    return (r[1] & (1u << 5)) != 0; // EBX bit 5 = AVX2
}

static bool isHybridSupported(unsigned maxBasic, CpuVendor vendor) {
    return vendor == CpuVendor::Intel && maxBasic >= 0x1Au;
}

// 通过 GetLogicalProcessorInformationEx 统计物理核、P/E 核、L3 实例
static void enumerateProcessorTopology(Topology& t) {
    DWORD len = 0;
    GetLogicalProcessorInformationEx(RelationProcessorCore, nullptr, &len);
    if (len == 0) return;

    std::vector<BYTE> buf(len);
    if (!GetLogicalProcessorInformationEx(
            RelationProcessorCore,
            reinterpret_cast<PSYSTEM_LOGICAL_PROCESSOR_INFORMATION_EX>(buf.data()),
            &len)) {
        return;
    }

    DWORD off = 0;
    unsigned total = 0, smtCores = 0, nonSmtCores = 0, effZero = 0, effNonZero = 0;
    while (off + sizeof(DWORD) * 2 <= len) {
        auto* rec = reinterpret_cast<PSYSTEM_LOGICAL_PROCESSOR_INFORMATION_EX>(buf.data() + off);
        if (rec->Size == 0) break;
        if (rec->Relationship == RelationProcessorCore) {
            ++total;
            // PROCESSOR_RELATIONSHIP: Flags(1) EfficiencyClass(1) Reserved(20) ...
            const BYTE* base = reinterpret_cast<const BYTE*>(rec);
            if (rec->Size >= 24) {
                BYTE flags = base[8];
                BYTE eff = base[9];
                // Flags bit0 = 该核具备 SMT（一个物理核多个逻辑处理器）
                if (flags & 0x01) ++smtCores; else ++nonSmtCores;
                if (eff == 0) ++effZero; else ++effNonZero;
            }
        }
        off += rec->Size;
    }

    t.physicalCores = total;
    t.smtCores = smtCores;
    t.efficiencyClassSupported = (effNonZero > 0 && effZero > 0);

    if (t.hybrid) {
        if (smtCores > 0 && smtCores < total) {
            // 12 代及以后：E-core 不支持 SMT，P-core 支持，这是最可靠的判别信号
            t.pCores = smtCores;
            t.eCores = nonSmtCores;
        } else if (effZero > 0 && effNonZero > 0) {
            // 退路：按 EfficiencyClass 分组（实测 Alder Lake 上 P-core 为 1、E-core 为 0）
            t.pCores = effNonZero;
            t.eCores = effZero;
        } else {
            t.pCores = total;
            t.eCores = 0;
        }
    } else {
        // 非混合架构：全部视作性能核，避免 UI 上出现 "0 个 P 核"
        t.pCores = total;
        t.eCores = 0;
    }
}

static void enumerateCacheTopology(Topology& t) {
    DWORD len = 0;
    GetLogicalProcessorInformationEx(RelationCache, nullptr, &len);
    if (len == 0) return;

    std::vector<BYTE> buf(len);
    if (!GetLogicalProcessorInformationEx(
            RelationCache,
            reinterpret_cast<PSYSTEM_LOGICAL_PROCESSOR_INFORMATION_EX>(buf.data()),
            &len)) {
        return;
    }

    DWORD off = 0;
    while (off + sizeof(DWORD) * 2 <= len) {
        auto* rec = reinterpret_cast<PSYSTEM_LOGICAL_PROCESSOR_INFORMATION_EX>(buf.data() + off);
        if (rec->Size == 0) break;
        if (rec->Relationship == RelationCache) {
            const BYTE* base = reinterpret_cast<const BYTE*>(rec);
            // CACHE_RELATIONSHIP: Level(1) Associativity(1) LineSize(2) CacheSize(4) Type(4)
            BYTE level = base[8];
            DWORD cacheSize = *reinterpret_cast<const DWORD*>(base + 12);
            if (level == 3) {
                ++t.l3Instances;
                t.l3SizeKB = cacheSize / 1024;
            }
        }
        off += rec->Size;
    }
}

static void readOsVersion(Capabilities& c) {
    // RtlGetVersion 不受兼容性清单影响，比 GetVersionEx 可靠
    typedef LONG(WINAPI * RtlGetVersionFn)(PRTL_OSVERSIONINFOW);
    HMODULE ntdll = GetModuleHandleW(L"ntdll.dll");
    if (!ntdll) return;
    auto fn = reinterpret_cast<RtlGetVersionFn>(
        reinterpret_cast<void*>(GetProcAddress(ntdll, "RtlGetVersion")));
    if (!fn) return;

    RTL_OSVERSIONINFOW vi = {};
    vi.dwOSVersionInfoSize = sizeof(vi);
    if (fn(&vi) != 0) return;

    c.osVersion = std::to_string(vi.dwMajorVersion) + "." +
                  std::to_string(vi.dwMinorVersion) + "." +
                  std::to_string(vi.dwBuildNumber);
    c.osBuild = vi.dwBuildNumber;

    if (vi.dwMajorVersion == 6 && vi.dwMinorVersion == 1) c.osName = "Windows 7";
    else if (vi.dwMajorVersion == 6 && vi.dwMinorVersion == 2) c.osName = "Windows 8";
    else if (vi.dwMajorVersion == 6 && vi.dwMinorVersion == 3) c.osName = "Windows 8.1";
    else if (vi.dwMajorVersion == 10 && vi.dwBuildNumber >= 22000) c.osName = "Windows 11";
    else if (vi.dwMajorVersion == 10) c.osName = "Windows 10";
    else c.osName = "Windows (unknown)";
}

Topology detectTopology() {
    Topology t;

    unsigned r[4];
    cpuidLeaf(0, r);
    char vendorId[13] = {0};
    std::memcpy(vendorId, &r[1], 4);
    std::memcpy(vendorId + 4, &r[3], 4);
    std::memcpy(vendorId + 8, &r[2], 4);
    t.vendor = vendorFromString(vendorId);

    t.brand = readBrand();
    t.hybrid = isHybridSupported(r[0], t.vendor);
    t.avx2 = hasAvx2();

    std::string lower = t.brand;
    for (auto& ch : lower) ch = static_cast<char>(::tolower(ch));
    t.x3d = lower.find("x3d") != std::string::npos;

    enumerateProcessorTopology(t);
    enumerateCacheTopology(t);

    SYSTEM_INFO si = {};
    GetSystemInfo(&si);
    t.logicalCores = si.dwNumberOfProcessors;

    MEMORYSTATUSEX ms = {};
    ms.dwLength = sizeof(ms);
    if (GlobalMemoryStatusEx(&ms)) {
        t.ramMB = static_cast<unsigned>(ms.ullTotalPhys / (1024ull * 1024ull));
    }

    return t;
}

Capabilities detectCapabilities() {
    Capabilities c;
    readOsVersion(c);

    // PrefetchVirtualMemory 仅在 Win8+ 的 kernel32 中导出
    HMODULE k32 = GetModuleHandleW(L"kernel32.dll");
    c.prefetchVirtualMemory =
        (k32 != nullptr) && (GetProcAddress(k32, "PrefetchVirtualMemory") != nullptr);

    // Game Mode 相关能力在 Win10 1803+ 才具备
    c.gameMode = (c.osBuild >= 17134);

    return c;
}

} // namespace xse
