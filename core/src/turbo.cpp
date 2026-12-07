#ifndef _WIN32_WINNT
#define _WIN32_WINNT 0x0601
#endif

#include "xse/turbo3.h"
#include "xse/affinity.h"
#include "xse/power.h"
#include "xse/router.h"

#include <windows.h>
#include <tlhelp32.h>

#include <cstdio>
#include <string>
#include <vector>

namespace xse {

namespace {

// ---------------------------------------------------------------- 动态 API

typedef BOOL(WINAPI* SetProcessDefaultCpuSetsFn)(HANDLE, const ULONG*, ULONG);
typedef BOOL(WINAPI* GetProcessDefaultCpuSetsFn)(HANDLE, ULONG*, ULONG, PULONG);
typedef BOOL(WINAPI* SetProcessInformationFn)(HANDLE, int, void*, unsigned);
typedef long(NTAPI* NtSetInformationProcessFn)(HANDLE, unsigned, void*, unsigned);
typedef HANDLE(WINAPI* AvSetMmThreadCharacteristicsWFn)(const wchar_t*, DWORD*);
typedef BOOL(WINAPI* AvRevertMmThreadCharacteristicsFn)(HANDLE);
typedef int(WINAPI* TimeBeginPeriodFn)(unsigned);

struct Api {
    SetProcessDefaultCpuSetsFn setCpuSets = nullptr;
    GetProcessDefaultCpuSetsFn getCpuSets = nullptr;
    SetProcessInformationFn setProcInfo = nullptr;
    NtSetInformationProcessFn ntSetProcInfo = nullptr;
    AvSetMmThreadCharacteristicsWFn avSet = nullptr;
    AvRevertMmThreadCharacteristicsFn avRevert = nullptr;
    TimeBeginPeriodFn timeBegin = nullptr;
    bool loaded = false;
};

Api& api() {
    static Api a;
    if (a.loaded) return a;
    a.loaded = true;
    HMODULE k32 = GetModuleHandleW(L"kernel32.dll");
    if (k32) {
        a.setCpuSets = reinterpret_cast<SetProcessDefaultCpuSetsFn>(
            GetProcAddress(k32, "SetProcessDefaultCpuSets"));
        a.getCpuSets = reinterpret_cast<GetProcessDefaultCpuSetsFn>(
            GetProcAddress(k32, "GetProcessDefaultCpuSets"));
        a.setProcInfo = reinterpret_cast<SetProcessInformationFn>(
            GetProcAddress(k32, "SetProcessInformation"));
    }
    HMODULE nt = GetModuleHandleW(L"ntdll.dll");
    if (nt) {
        a.ntSetProcInfo = reinterpret_cast<NtSetInformationProcessFn>(
            GetProcAddress(nt, "NtSetInformationProcess"));
    }
    HMODULE av = LoadLibraryW(L"avrt.dll");
    if (av) {
        a.avSet = reinterpret_cast<AvSetMmThreadCharacteristicsWFn>(
            GetProcAddress(av, "AvSetMmThreadCharacteristicsW"));
        a.avRevert = reinterpret_cast<AvRevertMmThreadCharacteristicsFn>(
            GetProcAddress(av, "AvRevertMmThreadCharacteristics"));
    }
    HMODULE winmm = LoadLibraryW(L"winmm.dll");
    if (winmm) {
        a.timeBegin = reinterpret_cast<TimeBeginPeriodFn>(GetProcAddress(winmm, "timeBeginPeriod"));
    }
    return a;
}

const unsigned kProcessPowerThrottling = 4;
const unsigned kExecutionSpeed = 0x1;
const unsigned kProcessIoPriority = 33;
const unsigned kIoPriorityLow = 0;
const unsigned kIoPriorityNormal = 2;
const unsigned kIoPriorityHigh = 3;

bool openProc(int pid, DWORD access, HANDLE& h) {
    h = OpenProcess(access, FALSE, static_cast<DWORD>(pid));
    return h != nullptr;
}

bool setPowerThrottling(HANDLE h, bool off) {
    if (!api().setProcInfo) return false;
    struct State { unsigned Version; unsigned ControlMask; unsigned StateMask; } st{
        1, kExecutionSpeed, off ? 0u : kExecutionSpeed};
    return api().setProcInfo(h, kProcessPowerThrottling, &st, sizeof(st)) != 0;
}

bool setIoPriority(HANDLE h, unsigned prio) {
    if (!api().ntSetProcInfo) return false;
    unsigned value = prio;
    long st = api().ntSetProcInfo(h, kProcessIoPriority, &value, sizeof(value));
    return st == 0;
}

bool setPriority(int pid, DWORD cls, std::string& detail) {
    HANDLE h = nullptr;
    if (!openProc(pid, PROCESS_SET_INFORMATION, h)) {
        detail = "打开进程失败（需要管理员）";
        return false;
    }
    bool ok = SetPriorityClass(h, cls) != 0;
    CloseHandle(h);
    if (!ok) detail = "设置优先级类失败：错误码 " + std::to_string(GetLastError());
    return ok;
}

// 给进程内所有线程设优先级；失败不致命（受保护进程会拒绝）
unsigned setThreadsPriority(int pid, int prio) {
    HANDLE snap = CreateToolhelp32Snapshot(TH32CS_SNAPTHREAD, 0);
    if (snap == INVALID_HANDLE_VALUE) return 0;
    THREADENTRY32 te = {};
    te.dwSize = sizeof(te);
    unsigned changed = 0;
    if (Thread32First(snap, &te)) {
        do {
            if (te.th32OwnerProcessID != static_cast<DWORD>(pid)) continue;
            HANDLE th = OpenThread(THREAD_SET_INFORMATION, FALSE, te.th32ThreadID);
            if (th) {
                if (SetThreadPriority(th, prio)) ++changed;
                CloseHandle(th);
            }
        } while (Thread32Next(snap, &te));
    }
    CloseHandle(snap);
    return changed;
}

bool applyGroupCpuSets(int pid, const CoreGroup& g, std::string& detail) {
    if (!api().setCpuSets) {
        detail = "系统不支持 CPU Sets";
        return false;
    }
    if (g.cpuSetIds.empty()) {
        detail = "该核组没有可用 CPU Set";
        return false;
    }
    HANDLE h = nullptr;
    if (!openProc(pid, PROCESS_SET_INFORMATION | PROCESS_QUERY_LIMITED_INFORMATION, h)) {
        detail = "打开进程失败（需要管理员）";
        return false;
    }
    std::vector<ULONG> ids(g.cpuSetIds.begin(), g.cpuSetIds.end());
    BOOL ok = api().setCpuSets(h, ids.data(), static_cast<ULONG>(ids.size()));
    DWORD last = GetLastError();
    CloseHandle(h);
    if (!ok) {
        detail = "设置 CPU Sets 失败：错误码 " + std::to_string(last);
        return false;
    }
    return true;
}

bool clearCpuSetsFor(int pid, std::string& detail) {
    if (!api().setCpuSets) { detail = "系统不支持 CPU Sets"; return false; }
    HANDLE h = nullptr;
    if (!openProc(pid, PROCESS_SET_INFORMATION, h)) { detail = "打开进程失败"; return false; }
    BOOL ok = api().setCpuSets(h, nullptr, 0);
    CloseHandle(h);
    if (!ok) { detail = "清空 CPU Sets 失败：错误码 " + std::to_string(GetLastError()); return false; }
    return true;
}

// 把本进程加入 MMCSS Games 任务（后台高优先级媒体调度）
HANDLE g_mmTask = nullptr;

bool enterMmcss(std::string& detail) {
    if (!api().avSet) { detail = "avrt.dll 不可用"; return false; }
    if (g_mmTask) return true;
    DWORD taskIndex = 0;
    HANDLE h = api().avSet(L"Games", &taskIndex);
    if (!h) { detail = "MMCSS 注册失败：错误码 " + std::to_string(GetLastError()); return false; }
    g_mmTask = h;
    return true;
}

bool leaveMmcss() {
    if (g_mmTask && api().avRevert) {
        api().avRevert(g_mmTask);
        g_mmTask = nullptr;
        return true;
    }
    return false;
}

} // namespace

BoostResult boostProcess(int pid, int mode) {
    BoostResult r;
    r.mode = mode;
    if (pid <= 0) {
        r.detail = "目标进程无效";
        return r;
    }

    CpuProfile3 prof = profileCpu3();
    bool hybrid = prof.hybrid && prof.groups.size() >= 2;

    if (mode == 4) {
        std::string d;
        if (clearCpuSetsFor(pid, d)) r.applied.push_back("已清空 CPU Sets（回到全核）");
        else r.failed.push_back("清空 CPU Sets：" + d);
        if (setPriority(pid, NORMAL_PRIORITY_CLASS, d)) r.applied.push_back("优先级恢复为正常");
        else r.failed.push_back("恢复优先级：" + d);
        HANDLE h = nullptr;
        if (openProc(pid, PROCESS_SET_INFORMATION, h)) {
            setPowerThrottling(h, false);
            setIoPriority(h, kIoPriorityNormal);
            CloseHandle(h);
            r.applied.push_back("电源节流与 I/O 优先级恢复");
        }
        if (leaveMmcss()) r.applied.push_back("已退出 MMCSS Games 调度类");
        r.binding = "全核";
        r.ok = r.applied.size() > 0;
        r.detail = r.ok ? "已恢复到系统默认" : "恢复失败";
        return r;
    }

    bool fg = (mode == 1 || mode == 3);

    // 1) 核绑定
    if (hybrid) {
        const CoreGroup& target = fg ? prof.groups[0] : prof.groups[prof.groups.size() - 1];
        std::string d;
        if (applyGroupCpuSets(pid, target, d)) {
            r.binding = fg ? "P 核" : (target.kind == CoreKind::LPE ? "LP-E 核" : "E 核");
            r.applied.push_back("绑定到" + r.binding + "（" + std::to_string(target.logical) + " 线程）");
        } else {
            r.failed.push_back("核绑定：" + d);
            r.binding = "全核（绑定失败已降级）";
        }
    } else {
        // 无大小核兜底：不绑核，改为全核 + 优先级 + 关节流
        r.binding = "全核（本机无大小核，走兜底路径）";
        r.applied.push_back("全核调度（不限制核心）");
    }

    // 2) 优先级 + 线程优先级
    std::string d;
    if (fg) {
        if (setPriority(pid, HIGH_PRIORITY_CLASS, d)) r.applied.push_back("进程优先级 HIGH");
        else r.failed.push_back("进程优先级：" + d);
        unsigned n = setThreadsPriority(pid, THREAD_PRIORITY_HIGHEST);
        if (n > 0) r.applied.push_back("线程优先级提升（" + std::to_string(n) + " 个线程）");
    } else {
        if (setPriority(pid, BELOW_NORMAL_PRIORITY_CLASS, d)) r.applied.push_back("进程优先级 低于正常");
        else r.failed.push_back("进程优先级：" + d);
        setThreadsPriority(pid, THREAD_PRIORITY_BELOW_NORMAL);
    }

    // 3) 电源节流 + I/O
    HANDLE h = nullptr;
    if (openProc(pid, PROCESS_SET_INFORMATION, h)) {
        bool off = setPowerThrottling(h, fg);
        if (off) r.applied.push_back(fg ? "关闭电源节流（满血调度）" : "开启 EcoQoS 节流");
        else r.failed.push_back("电源节流设置失败");
        bool io = setIoPriority(h, fg ? kIoPriorityHigh : kIoPriorityLow);
        if (io) r.applied.push_back(fg ? "I/O 优先级 High" : "I/O 优先级 Low");
        CloseHandle(h);
    } else {
        r.failed.push_back("打开进程失败（电源节流未设置）");
    }

    // 4) 游戏模式：GPU 高性能偏好（MMCSS 是线程级，只能作用于本进程，
    //    跨进程设置无效，这里不假装能替目标程序注册调度类）
    if (mode == 3) {
        std::string ge;
        if (setGpuPreferenceForPid(pid, 2, &ge)) r.applied.push_back("GPU 首选已设为高性能");
        else r.failed.push_back("GPU 偏好：" + ge);
    }

    r.ok = !r.applied.empty();
    char buf[160];
    std::snprintf(buf, sizeof(buf), "%s：生效 %zu 项 / 失败 %zu 项", fg ? "前台加速" : "后台让路",
                  r.applied.size(), r.failed.size());
    r.detail = buf;
    return r;
}

BoostResult boostSystem(int level) {
    BoostResult r;
    r.mode = 4;
    r.binding = "整机";

    // 1) 电源方案：高性能
    std::string err;
    if (setPowerPlan(1, err)) r.applied.push_back("电源方案切换为高性能");
    else r.failed.push_back("电源方案：" + err);

    // 2) 内核参数
    TuneReport tune = applyKernelTune(level, false);
    r.applied.push_back("系统参数：" + tune.summary);
    for (auto& s : tune.steps) {
        if (!s.ok && !s.skipped) r.failed.push_back(s.id + "：" + s.detail);
    }

    // 3) 本进程：关电源节流 + MMCSS + 1ms 计时器
    HANDLE self = GetCurrentProcess();
    if (setPowerThrottling(self, true)) r.applied.push_back("本进程关闭电源节流");
    std::string mm;
    if (enterMmcss(mm)) r.applied.push_back("本进程进入 MMCSS Games");
    if (api().timeBegin && api().timeBegin(1) == 0) r.applied.push_back("计时器精度 1ms");

    // 4) 自身优先级
    if (setPriority(GetCurrentProcessId(), HIGH_PRIORITY_CLASS, err))
        r.applied.push_back("本进程优先级 HIGH");

    r.ok = !r.applied.empty();
    char buf[160];
    std::snprintf(buf, sizeof(buf), "%s档一键提速：生效 %zu 项 / 失败 %zu 项",
                  level == 1 ? "日常" : (level == 2 ? "游戏" : "极限"), r.applied.size(),
                  r.failed.size());
    r.detail = buf;
    return r;
}

} // namespace xse
