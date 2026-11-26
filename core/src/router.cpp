#ifndef _WIN32_WINNT
#define _WIN32_WINNT 0x0601
#endif

#include "xse/router.h"
#include "xse/workload.h"

#include <windows.h>
#include <pdh.h>
#include <pdhmsg.h>
#include <algorithm>
#include <map>
#include <string>
#include <vector>

namespace xse {

namespace {

std::wstring widenPath(const std::string& s) {
    if (s.empty()) return std::wstring();
    int len = MultiByteToWideChar(CP_UTF8, 0, s.c_str(), static_cast<int>(s.size()), nullptr, 0);
    if (len <= 0) return std::wstring();
    std::wstring w(static_cast<size_t>(len), L'\0');
    MultiByteToWideChar(CP_UTF8, 0, s.c_str(), static_cast<int>(s.size()), &w[0], len);
    return w;
}

std::string narrowName(const std::wstring& w) {
    if (w.empty()) return std::string();
    int len = WideCharToMultiByte(CP_UTF8, 0, w.c_str(), static_cast<int>(w.size()), nullptr, 0, nullptr, nullptr);
    std::string s(static_cast<size_t>(len), '\0');
    WideCharToMultiByte(CP_UTF8, 0, w.c_str(), static_cast<int>(w.size()), &s[0], len, nullptr, nullptr);
    return s;
}

bool isMediaWorkload(const std::string& lower) {
    static const char* keys[] = {
        "premiere", "resolve", "vegas", "fusion", "after effects", "media encoder",
        "capcut", "jianying", "\xe5\x89\xaa\xe6\x98\xa0", "ffmpeg", "handbrake", "obs", "blender",
        "davinci", "shotcut", "kdenlive", "topaz"
    };
    for (const char* k : keys) {
        if (lower.find(k) != std::string::npos) return true;
    }
    return false;
}

struct PdhItem {
    std::wstring instance;
    double value;
};

bool readCounterArray(PDH_HCOUNTER counter, std::vector<PdhItem>& out) {
    DWORD bufSize = 0;
    DWORD count = 0;
    PDH_STATUS st = PdhGetFormattedCounterArrayW(counter, PDH_FMT_DOUBLE, &bufSize, &count, nullptr);
    if (st != PDH_MORE_DATA || bufSize == 0) return false;

    std::vector<BYTE> buffer(bufSize);
    PDH_FMT_COUNTERVALUE_ITEM_W* items =
        reinterpret_cast<PDH_FMT_COUNTERVALUE_ITEM_W*>(buffer.data());
    st = PdhGetFormattedCounterArrayW(counter, PDH_FMT_DOUBLE, &bufSize, &count, items);
    if (st != ERROR_SUCCESS) return false;

    out.clear();
    for (DWORD i = 0; i < count; ++i) {
        if (items[i].FmtValue.CStatus != PDH_CSTATUS_VALID_DATA &&
            items[i].FmtValue.CStatus != PDH_CSTATUS_NEW_DATA) continue;
        PdhItem item;
        item.instance = items[i].szName;
        item.value = items[i].FmtValue.doubleValue;
        out.push_back(item);
    }
    return true;
}

int pidFromGpuInstance(const std::wstring& instance) {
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

RouteReport routeSample(unsigned settleMs, int maxEntries) {
    RouteReport report;
    if (settleMs < 500) settleMs = 1000;
    if (maxEntries <= 0) maxEntries = 20;

    VramInfo vram = queryVram();
    report.vramOk = vram.ok;
    report.vramTotalMB = vram.totalMB;
    report.vramUsedMB = vram.usedMB;

    PDH_HQUERY query = nullptr;
    if (PdhOpenQueryW(nullptr, 0, &query) != ERROR_SUCCESS) {
        report.message = "PDH 查询创建失败";
        return report;
    }

    PDH_HCOUNTER cpuCounter = nullptr;
    PDH_HCOUNTER pidCounter = nullptr;
    PDH_HCOUNTER gpuCounter = nullptr;

    PDH_STATUS s1 = PdhAddEnglishCounterW(query, L"\\Process(*)\\% Processor Time", 0, &cpuCounter);
    PDH_STATUS s2 = PdhAddEnglishCounterW(query, L"\\Process(*)\\ID Process", 0, &pidCounter);
    PDH_STATUS s3 = PdhAddEnglishCounterW(query, L"\\GPU Engine(*)\\Utilization Percentage", 0, &gpuCounter);

    bool cpuOk = (s1 == ERROR_SUCCESS && s2 == ERROR_SUCCESS);
    report.gpuAvailable = (s3 == ERROR_SUCCESS);

    PdhCollectQueryData(query);
    Sleep(settleMs);
    PdhCollectQueryData(query);

    std::vector<PdhItem> cpuItems, pidItems, gpuItems;
    if (cpuOk) {
        readCounterArray(cpuCounter, cpuItems);
        readCounterArray(pidCounter, pidItems);
    }

    std::map<std::wstring, int> pidByName;
    for (size_t i = 0; i < pidItems.size(); ++i) {
        pidByName[pidItems[i].instance] = static_cast<int>(pidItems[i].value);
    }

    std::map<int, double> gpuByPid;
    if (report.gpuAvailable && readCounterArray(gpuCounter, gpuItems)) {
        for (size_t i = 0; i < gpuItems.size(); ++i) {
            int pid = pidFromGpuInstance(gpuItems[i].instance);
            if (pid > 0) gpuByPid[pid] += gpuItems[i].value;
        }
    } else {
        report.message = "本机没有 GPU Engine 计数器（虚拟机或驱动未注册）";
        report.gpuAvailable = false;
    }

    PdhCloseQuery(query);

    if (!cpuOk) {
        report.message = "本机 Process 计数器不可用";
        return report;
    }

    SYSTEM_INFO si;
    GetSystemInfo(&si);
    double cores = si.dwNumberOfProcessors > 0 ? si.dwNumberOfProcessors : 1;

    struct Row {
        RouteEntry entry;
        double weight;
    };
    std::vector<Row> rows;
    int scanned = 0;

    for (size_t i = 0; i < cpuItems.size(); ++i) {
        std::wstring nameW = cpuItems[i].instance;
        if (nameW == L"_Total") continue;
        if (nameW == L"Idle") continue;
        scanned++;

        auto it = pidByName.find(nameW);
        if (it == pidByName.end() || it->second <= 0) continue;
        int pid = it->second;

        // PDH 的 % Processor Time 是相对整机的，折算到单核口径
        double corePct = cpuItems[i].value; // PDH 的 Process 计数器本身即"单核求和"口径，最大 = 核数×100
        if (corePct < 0) corePct = 0;
        if (corePct > 100.0 * cores) corePct = 100.0 * cores;

        double gpuPct = 0.0;
        auto git = gpuByPid.find(pid);
        if (git != gpuByPid.end()) gpuPct = std::min(100.0, git->second);

        if (corePct < 3.0 && gpuPct < 3.0) continue;

        RouteEntry e;
        e.pid = pid;
        std::string name = narrowName(nameW);
        size_t hash = name.find('#');
        e.name = hash == std::string::npos ? name : name.substr(0, hash);

        HANDLE ph = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, FALSE, static_cast<DWORD>(pid));
        if (ph) {
            WCHAR full[MAX_PATH] = {};
            DWORD len = MAX_PATH;
            if (QueryFullProcessImageNameW(ph, 0, full, &len)) e.path = narrowName(full);
            CloseHandle(ph);
        }
        e.cpuPercent = corePct;
        e.gpuPercent = gpuPct;

        WorkloadTag wt = detectWorkload(e.name);
        e.workload = wt.label.empty() ? "通用" : wt.label;

        std::string lower = e.name;
        std::transform(lower.begin(), lower.end(), lower.begin(), ::tolower);
        bool media = isMediaWorkload(lower);

        if (gpuPct >= 30.0) {
            e.kind = "GPU 主导";
            e.advice = gpuPct > 90.0
                ? "GPU 接近饱和：降低预览分辨率或限制帧率，比再压 CPU 更有效"
                : "负载已落在 GPU，保持现状即可";
        } else if (corePct >= 70.0 && gpuPct < 10.0) {
            e.kind = "CPU 单干（GPU 闲置）";
            if (media) {
                e.advice = "剪辑/渲染类：软件内把导出编码器改为硬件（NVENC / QSV / AMF），"
                           "预览开启 GPU 加速；系统层可把该程序首选 GPU 设为高性能";
            } else {
                e.advice = "CPU 单干：确认该程序是否支持硬件加速；不支持时外部无法改写其算管线，"
                           "只能降低其优先级，把 CPU 让给前台";
            }
        } else if (corePct >= 30.0 && gpuPct >= 15.0) {
            e.kind = "CPU+GPU 协同";
            e.advice = "已在协同，无需干预；若想更快，应调整软件内部的并行度而不是系统参数";
        } else {
            e.kind = "轻负载";
            e.advice = "占用低，不参与调度";
        }

        // 有明确工作负载时，用更贴合的建议覆盖通用话术
        if (wt.kind != WorkKind::Unknown) {
            std::string specific = adviseWorkload(wt, corePct, gpuPct, vram);
            if (!specific.empty()) e.advice = specific;
        }
        Row row;
        row.entry = e;
        row.weight = corePct + gpuPct;
        rows.push_back(row);
    }

    // 同名实例可能重复（PDH 进程名截断到 15 字符），按 pid 合并，保留权重更高的一条
    std::map<int, Row> merged;
    for (size_t i = 0; i < rows.size(); ++i) {
        auto it = merged.find(rows[i].entry.pid);
        if (it == merged.end() || it->second.weight < rows[i].weight) merged[rows[i].entry.pid] = rows[i];
    }
    rows.clear();
    for (auto& kv : merged) rows.push_back(kv.second);

    std::sort(rows.begin(), rows.end(),
              [](const Row& a, const Row& b) { return a.weight > b.weight; });

    report.scanned = scanned;
    for (size_t i = 0; i < rows.size() && static_cast<int>(i) < maxEntries; ++i) {
        report.entries.push_back(rows[i].entry);
    }
    return report;
}

bool applyRoute(int pid, int mode, std::string* message) {
    if (pid <= 4) {
        if (message) *message = "无效进程";
        return false;
    }

    DWORD access = PROCESS_SET_INFORMATION | PROCESS_QUERY_LIMITED_INFORMATION;
    HANDLE h = OpenProcess(access, FALSE, static_cast<DWORD>(pid));
    if (!h) {
        if (message) *message = "无法打开进程（可能已退出或权限不足）";
        return false;
    }

    bool ok = false;
    if (mode == 1) {
        ok = SetPriorityClass(h, HIGH_PRIORITY_CLASS) != 0;
        if (message) *message = ok ? "已提升为 HIGH 优先级" : "提升失败";
    } else if (mode == 2) {
        bool prio = SetPriorityClass(h, BELOW_NORMAL_PRIORITY_CLASS) != 0;

        typedef LONG(WINAPI * NtSetInformationProcessFn)(HANDLE, UINT, PVOID, ULONG);
        static NtSetInformationProcessFn fn = []() -> NtSetInformationProcessFn {
            HMODULE ntdll = GetModuleHandleW(L"ntdll.dll");
            if (!ntdll) return nullptr;
            return reinterpret_cast<NtSetInformationProcessFn>(
                reinterpret_cast<void*>(GetProcAddress(ntdll, "NtSetInformationProcess")));
        }();

        ULONG ioPriority = 0; // 0 = Very Low
        bool ioOk = false;
        if (fn) ioOk = fn(h, 33, &ioPriority, sizeof(ioPriority)) == 0; // ProcessIoPriority = 33

        ok = prio;
        if (message) {
            *message = std::string(prio ? "优先级已降为 BELOW_NORMAL" : "优先级调整失败") +
                       (ioOk ? " · I/O 已降为最低" : " · I/O 优先级未生效");
        }
    } else {
        ok = SetPriorityClass(h, NORMAL_PRIORITY_CLASS) != 0;
        if (message) *message = ok ? "已恢复 NORMAL 优先级" : "恢复失败";
    }

    CloseHandle(h);
    return ok;
}

bool setGpuPreference(const std::string& utf8ExePath, int pref, std::string* error) {
    if (utf8ExePath.empty()) {
        if (error) *error = "路径为空";
        return false;
    }
    if (pref != 0 && pref != 1 && pref != 2) pref = 2;
    std::wstring path = widenPath(utf8ExePath);
    std::wstring data = L"GpuPreference=" + std::to_wstring(pref) + L";";

    HKEY key = nullptr;
    LONG rc = RegCreateKeyExW(HKEY_CURRENT_USER,
                              L"Software\\Microsoft\\DirectX\\UserGpuPreferences",
                              0, nullptr, 0, KEY_SET_VALUE, nullptr, &key, nullptr);
    if (rc != ERROR_SUCCESS) {
        if (error) *error = "无法打开 GPU 首选项注册表（错误码 " + std::to_string(rc) + "）";
        return false;
    }

    rc = RegSetValueExW(key, path.c_str(), 0, REG_SZ,
                        reinterpret_cast<const BYTE*>(data.c_str()),
                        static_cast<DWORD>((data.size() + 1) * sizeof(wchar_t)));
    RegCloseKey(key);

    if (rc != ERROR_SUCCESS) {
        if (error) *error = "写入失败（错误码 " + std::to_string(rc) + "）";
        return false;
    }
    return true;
}

bool setGpuPreferenceForPid(int pid, int pref, std::string* error) {
    HANDLE h = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, FALSE, static_cast<DWORD>(pid));
    if (!h) {
        if (error) *error = "打开进程失败（权限不足或进程不存在）";
        return false;
    }
    wchar_t buf[1024];
    DWORD n = static_cast<DWORD>(sizeof(buf) / sizeof(buf[0]));
    BOOL ok = QueryFullProcessImageNameW(h, 0, buf, &n);
    CloseHandle(h);
    if (!ok) {
        if (error) *error = "拿不到进程可执行路径（权限不足）";
        return false;
    }
    std::string utf8 = narrowName(std::wstring(buf, n));
    return setGpuPreference(utf8, pref, error);
}

} // namespace xse
