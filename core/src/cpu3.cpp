#ifndef _WIN32_WINNT
#define _WIN32_WINNT 0x0601
#endif

#include "xse/turbo3.h"

#include <windows.h>
#include <powrprof.h>
#include <cpuid.h>

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <map>
#include <vector>

namespace xse {

const char* toString(CoreKind k) {
    switch (k) {
        case CoreKind::P: return "性能核";
        case CoreKind::E: return "能效核";
        case CoreKind::LPE: return "低功耗能效核";
        default: return "统一核";
    }
}

namespace {

// 一个物理核的原始事实
struct RawCore {
    UCHAR effClass = 0;
    bool smt = false;
    WORD group = 0;
    unsigned long long mask = 0;
    unsigned maxMHz = 0;
    std::vector<unsigned> logicalIndex;  // group 内的逻辑序号
};

struct CpuSetRaw {
    ULONG id = 0;
    USHORT group = 0;
    UCHAR logicalIndex = 0;
    UCHAR coreIndex = 0;
    UCHAR effClass = 0;
};

struct CpuSetInfoMin {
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

typedef BOOL(WINAPI* GetSystemCpuSetInformationFn)(CpuSetInfoMin*, ULONG, PULONG, HANDLE, ULONG);

std::vector<CpuSetRaw> readCpuSets() {
    std::vector<CpuSetRaw> out;
    HMODULE k32 = GetModuleHandleW(L"kernel32.dll");
    if (!k32) return out;
    auto fn = reinterpret_cast<GetSystemCpuSetInformationFn>(
        GetProcAddress(k32, "GetSystemCpuSetInformation"));
    if (!fn) return out;

    ULONG len = 0;
    std::vector<BYTE> buf(128 * 1024);
    if (!fn(reinterpret_cast<CpuSetInfoMin*>(buf.data()), static_cast<ULONG>(buf.size()),
            &len, GetCurrentProcess(), 0)) {
        if (GetLastError() != ERROR_INSUFFICIENT_BUFFER || len == 0) return out;
        buf.resize(len + 4096);
        if (!fn(reinterpret_cast<CpuSetInfoMin*>(buf.data()), static_cast<ULONG>(buf.size()),
                &len, GetCurrentProcess(), 0)) {
            return out;
        }
    }

    DWORD off = 0;
    while (off + sizeof(CpuSetInfoMin) <= len) {
        auto* p = reinterpret_cast<CpuSetInfoMin*>(buf.data() + off);
        if (p->Size == 0) break;
        CpuSetRaw r;
        r.id = p->Id;
        r.group = p->Group;
        r.logicalIndex = p->LogicalProcessorIndex;
        r.coreIndex = p->CoreIndex;
        r.effClass = p->EfficiencyClass;
        out.push_back(r);
        off += p->Size;
    }
    return out;
}

// 官方 PROCESSOR_POWER_INFORMATION 的字段布局（部分 MinGW 头未导出该类型）
struct ProcessorPowerInfo {
    ULONG Number;
    ULONG MaxMhz;
    ULONG CurrentMhz;
    ULONG MhzLimit;
    ULONG MaxIdleState;
    ULONG CurrentIdleState;
};

// CallNtPowerInformation(ProcessorInformation) 按逻辑处理器返回频率
std::vector<unsigned> readMaxMhz() {
    std::vector<unsigned> mhz;
    unsigned n = GetActiveProcessorCount(ALL_PROCESSOR_GROUPS);
    if (n == 0) return mhz;

    std::vector<ProcessorPowerInfo> buf(n);
    ULONG size = static_cast<ULONG>(n * sizeof(ProcessorPowerInfo));
    if (CallNtPowerInformation(ProcessorInformation, nullptr, 0, buf.data(), size) != 0) {
        return mhz;
    }
    mhz.resize(n);
    for (unsigned i = 0; i < n; ++i) mhz[i] = buf[i].MaxMhz;
    return mhz;
}

std::vector<RawCore> readCores() {
    std::vector<RawCore> out;
    DWORD len = 0;
    GetLogicalProcessorInformationEx(RelationProcessorCore, nullptr, &len);
    if (len == 0) return out;

    std::vector<BYTE> buf(len);
    if (!GetLogicalProcessorInformationEx(
            RelationProcessorCore,
            reinterpret_cast<PSYSTEM_LOGICAL_PROCESSOR_INFORMATION_EX>(buf.data()), &len)) {
        return out;
    }

    DWORD off = 0;
    while (off + sizeof(DWORD) * 2 <= len) {
        auto* rec = reinterpret_cast<PSYSTEM_LOGICAL_PROCESSOR_INFORMATION_EX>(buf.data() + off);
        if (rec->Size == 0) break;
        if (rec->Relationship == RelationProcessorCore && rec->Processor.GroupCount > 0) {
            RawCore c;
            const BYTE* base = reinterpret_cast<const BYTE*>(rec);
            c.smt = (rec->Size >= 9 && (base[8] & 0x01) != 0);
            c.effClass = rec->Processor.EfficiencyClass;
            for (WORD g = 0; g < rec->Processor.GroupCount; ++g) {
                WORD group = rec->Processor.GroupMask[g].Group;
                unsigned long long mask =
                    static_cast<unsigned long long>(rec->Processor.GroupMask[g].Mask);
                if (g == 0) { c.group = group; c.mask = mask; }
                // 记录逻辑序号，用于和 CPU Set 对照
                for (unsigned b = 0; b < 64; ++b) {
                    if ((mask >> b) & 1ull) c.logicalIndex.push_back(b);
                }
            }
            out.push_back(c);
        }
        off += rec->Size;
    }
    return out;
}

unsigned maxMhzOfCore(const RawCore& c, const std::vector<unsigned>& perLogical, unsigned& idx) {
    unsigned best = 0;
    // group 0 的 logicalIndex 与 perLogical 下标直接对应；非 0 group 时
    // perLogical 是全系统按序号排，这里用 idx 递增保守取值
    for (size_t i = 0; i < c.logicalIndex.size(); ++i) {
        unsigned li = c.logicalIndex[i];
        if (li < perLogical.size()) best = std::max(best, perLogical[li]);
    }
    if (best == 0 && idx < perLogical.size()) best = perLogical[idx];
    ++idx;
    return best;
}

} // namespace

CpuProfile3 profileCpu3() {
    CpuProfile3 p;

    std::vector<RawCore> cores = readCores();
    std::vector<unsigned> mhz = readMaxMhz();
    std::vector<CpuSetRaw> sets = readCpuSets();
    p.cpuSetsOk = !sets.empty();

    if (cores.empty()) {
        p.mode = "兜底统一";
        p.fallback = true;
        p.detail = "枚举处理器拓扑失败：按统一调度运行，功能不缺失";
        SYSTEM_INFO si = {};
        GetSystemInfo(&si);
        p.totalLogical = si.dwNumberOfProcessors;
        CoreGroup g;
        g.kind = CoreKind::Uniform;
        g.logical = p.totalLogical;
        p.groups.push_back(g);
        return p;
    }

    // 每个核的最高频率
    unsigned idx = 0;
    for (auto& c : cores) c.maxMHz = maxMhzOfCore(c, mhz, idx);

    // 按 EfficiencyClass 聚类，同时算组内最高频
    std::map<unsigned, std::vector<RawCore*>> byEff;
    for (auto& c : cores) byEff[c.effClass].push_back(&c);

    struct Cluster {
        UCHAR eff = 0;
        unsigned physical = 0;
        unsigned logical = 0;
        unsigned maxMHz = 0;
        bool anySmt = false;
        bool allSmt = true;
        unsigned long long mask = 0;
    };
    std::vector<Cluster> clusters;
    for (auto& kv : byEff) {
        Cluster cl;
        cl.eff = kv.first;
        for (auto* c : kv.second) {
            ++cl.physical;
            cl.logical += static_cast<unsigned>(c->logicalIndex.size());
            cl.maxMHz = std::max(cl.maxMHz, c->maxMHz);
            cl.anySmt = cl.anySmt || c->smt;
            cl.allSmt = cl.allSmt && c->smt;
            if (c->group == 0) cl.mask |= c->mask;
        }
        clusters.push_back(cl);
    }

    // 无有效频率信息时用 SMT 作判据；有频率时按频率排序
    bool freqUsable = false;
    for (auto& c : clusters) if (c.maxMHz > 0) freqUsable = true;

    std::stable_sort(clusters.begin(), clusters.end(), [freqUsable](const Cluster& a, const Cluster& b) {
        if (freqUsable) return a.maxMHz > b.maxMHz;   // 高频在前
        return a.anySmt && !b.anySmt;                 // 有 SMT 的组在前
    });

    // 只有一类 → 统一核
    if (clusters.size() == 1) {
        p.hybrid = false;
        p.mode = "统一调度";
        p.detail = "该机型无大小核设计，按统一核全力调度，不做核间分流";
        p.fallback = true;
        p.pPhysical = clusters[0].physical;
        p.pLogical = clusters[0].logical;
        p.totalLogical = clusters[0].logical;
        CoreGroup g;
        g.kind = CoreKind::Uniform;
        g.physical = clusters[0].physical;
        g.logical = clusters[0].logical;
        g.maxMHz = clusters[0].maxMHz;
        g.maskGroup0 = clusters[0].mask;
        for (auto& s : sets) if (s.group == 0) g.cpuSetIds.push_back(s.id);
        p.groups.push_back(g);
        return p;
    }

    // 若两组频率几乎相同（±8%），用 SMT 兜底判断，避免把 E 当 P
    if (clusters.size() == 2 && freqUsable &&
        clusters[1].maxMHz > 0 &&
        std::fabs(static_cast<double>(clusters[0].maxMHz) - clusters[1].maxMHz) /
            static_cast<double>(clusters[0].maxMHz) < 0.08) {
        unsigned si = clusters[0].anySmt ? 0 : (clusters[1].anySmt ? 1 : 0);
        std::swap(clusters[0], clusters[si]);
    }

    // 两/三类：按频率分 P / E / LPE
    unsigned pPh = clusters[0].physical;
    unsigned ePh = clusters.size() >= 2 ? clusters[1].physical : 0;
    unsigned lPh = clusters.size() >= 3 ? clusters[2].physical : 0;

    p.hybrid = (pPh > 0 && ePh > 0);
    p.pPhysical = pPh;
    p.pLogical = clusters[0].logical;
    p.ePhysical = ePh;
    p.eLogical = ePh ? clusters[1].logical : 0;

    if (clusters.size() >= 3) {
        p.lpePhysical = lPh;
        p.lpeLogical = clusters[2].logical;
        p.threeTier = true;
        p.mode = "三档混合";
    } else {
        p.mode = "双档混合";
    }
    if (!p.hybrid) {
        p.mode = "兜底统一";
        p.fallback = true;
    }

    p.totalLogical = 0;
    for (auto& cl : clusters) {
        CoreGroup g;
        g.physical = cl.physical;
        g.logical = cl.logical;
        g.maxMHz = cl.maxMHz;
        g.maskGroup0 = cl.mask;
        p.totalLogical += cl.logical;
        p.groups.push_back(g);
    }

    // 把 CPU Set 按 EfficiencyClass 归入对应组
    if (p.cpuSetsOk) {
        for (auto& s : sets) {
            for (size_t i = 0; i < clusters.size(); ++i) {
                if (s.effClass == clusters[i].eff) {
                    p.groups[i].cpuSetIds.push_back(s.id);
                    break;
                }
            }
        }
    } else {
        // 没有 CPU Sets 时用 group0 掩码逐位展开（限 64 逻辑处理器）
        for (auto& g : p.groups) {
            for (unsigned b = 0; b < 64; ++b) {
                if ((g.maskGroup0 >> b) & 1ull) g.logicalIndex.push_back(b);
            }
        }
    }

    for (size_t i = 0; i < p.groups.size(); ++i) {
        if (i == 0) p.groups[i].kind = CoreKind::P;
        else if (i == 1) p.groups[i].kind = CoreKind::E;
        else p.groups[i].kind = CoreKind::LPE;
    }
    if (!p.hybrid) p.groups[0].kind = CoreKind::Uniform;

    char buf[256];
    if (p.hybrid) {
        std::snprintf(buf, sizeof(buf), "P %u 核/%u 线程 · E %u 核/%u 线程%s",
                      p.pPhysical, p.pLogical, p.ePhysical, p.eLogical,
                      p.threeTier ? " · LP-E 已识别" : "");
        p.detail = buf;
    } else {
        std::snprintf(buf, sizeof(buf), "统一调度：%u 逻辑处理器，兜底路径已启用",
                      p.totalLogical);
        p.detail = buf;
    }
    return p;
}

// ---------------------------------------------------------------- 指令集

namespace {

void cpuidCount(unsigned leaf, unsigned sub, unsigned out[4]) {
#if defined(__GNUC__) || defined(__clang__)
    __cpuid_count(leaf, sub, out[0], out[1], out[2], out[3]);
#else
    // MSVC 由 <cpuid.h> 无实现时退化到 _cpuinfo
    out[0] = out[1] = out[2] = out[3] = 0;
#endif
}

void cpuidOne(unsigned leaf, unsigned out[4]) {
#if defined(__GNUC__) || defined(__clang__)
    __cpuid(leaf, out[0], out[1], out[2], out[3]);
#else
    out[0] = out[1] = out[2] = out[3] = 0;
#endif
}

unsigned long long readXcr0() {
#if defined(__GNUC__) || defined(__clang__)
    unsigned lo = 0, hi = 0;
    __asm__ __volatile__("xgetbv" : "=a"(lo), "=d"(hi) : "c"(0));
    return (static_cast<unsigned long long>(hi) << 32) | lo;
#else
    return 0;
#endif
}

} // namespace

IsaMatrix detectIsa() {
    IsaMatrix m;
    unsigned r[4] = {0, 0, 0, 0};

    cpuidOne(0, r);
    unsigned maxBasic = r[0];

    cpuidOne(1, r);
    m.sse2 = (r[3] & (1u << 26)) != 0;
    m.sse42 = (r[2] & (1u << 20)) != 0;
    m.aesni = (r[2] & (1u << 25)) != 0;
    m.fma3 = (r[2] & (1u << 12)) != 0;
    bool osxsave = (r[2] & (1u << 27)) != 0;
    bool avxFlag = (r[2] & (1u << 28)) != 0;

    unsigned long long xcr0 = osxsave ? readXcr0() : 0;
    m.xcr0 = static_cast<unsigned>(xcr0);

    bool ymmOn = (xcr0 & 0x06ull) == 0x06ull;   // XMM + YMM
    bool zmmOn = (xcr0 & 0xE6ull) == 0xE6ull;  // opmask + ZMM_Hi256 + Hi16_ZMM

    m.avx = avxFlag && ymmOn;

    if (maxBasic >= 7) {
        cpuidCount(7, 0, r);
        unsigned ebx = r[1], ecx = r[2];
        m.avx2 = m.avx && (ebx & (1u << 5)) != 0;
        m.bmi1 = (ebx & (1u << 3)) != 0;
        m.bmi2 = (ebx & (1u << 8)) != 0;
        m.sha = (ebx & (1u << 29)) != 0;
        m.avx512f = (ebx & (1u << 16)) != 0;
        m.avx512dq = (ebx & (1u << 17)) != 0;
        m.avx512bw = (ebx & (1u << 30)) != 0;
        m.avx512vl = (ebx & (1u << 31)) != 0;
        m.avx512vnni = (ecx & (1u << 11)) != 0;
        m.gfni = (ecx & (1u << 8)) != 0;
        m.vaes = (ecx & (1u << 9)) != 0;

        // AMX 在 leaf 7 sub 1 的 EAX；还必须确认 OS 打开了 tile 状态
        // （XCR0 bit17 = XTILECFG、bit18 = XTILEDATA），否则只是 CPU 位虚报
        cpuidCount(7, 1, r);
        unsigned eax1 = r[0];
        bool tileOn = (xcr0 & (1ull << 17)) != 0 && (xcr0 & (1ull << 18)) != 0;
        m.amx_bf16 = tileOn && (eax1 & (1u << 22)) != 0;
        m.amx_int8 = tileOn && (eax1 & (1u << 25)) != 0;
    }

    if (m.avx512f && !zmmOn) {
        m.avx512f = m.avx512dq = m.avx512bw = m.avx512vl = m.avx512vnni = false;
        m.limitReason = "操作系统未开启 AVX-512 状态（XCR0 位未置位）";
    } else if (!m.avx && avxFlag) {
        m.limitReason = "CPU 支持 AVX，但操作系统未保存 YMM 状态";
    }

    if (m.amx_int8 || m.amx_bf16) {
        m.level = 4;
        m.levelName = "AMX 矩阵加速档";
    } else if (m.avx512f) {
        m.level = 3;
        m.levelName = "AVX-512 档";
    } else if (m.avx2) {
        m.level = 2;
        m.levelName = "AVX2 档";
    } else if (m.sse42) {
        m.level = 1;
        m.levelName = "SSE4.2 档";
    } else {
        m.level = 0;
        m.levelName = "通用档";
    }

    std::string f;
    auto add = [&f](const char* name) {
        if (!f.empty()) f += " ";
        f += name;
    };
    if (m.sse2) add("SSE2");
    if (m.sse42) add("SSE4.2");
    if (m.avx) add("AVX");
    if (m.fma3) add("FMA3");
    if (m.avx2) add("AVX2");
    if (m.bmi1) add("BMI1");
    if (m.bmi2) add("BMI2");
    if (m.aesni) add("AES-NI");
    if (m.sha) add("SHA");
    if (m.gfni) add("GFNI");
    if (m.vaes) add("VAES");
    if (m.avx512f) add("AVX-512F");
    if (m.avx512dq) add("AVX-512DQ");
    if (m.avx512bw) add("AVX-512BW");
    if (m.avx512vl) add("AVX-512VL");
    if (m.avx512vnni) add("AVX-512VNNI");
    if (m.amx_bf16) add("AMX-BF16");
    if (m.amx_int8) add("AMX-INT8");
    m.features = f;
    return m;
}

} // namespace xse
