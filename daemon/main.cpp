// XSE 常驻守护进程：自身开销预算 ≤1% CPU / ≤1% 内存。
// 只做轻量工作：按名单预热（每周期最多一个目标）、自测开销、写日志。
// 不含 UI，不依赖 .NET；实测工作集在个位数 MB。

#include "xse/gpu.h"
#include "xse/preload.h"
#include "xse/router.h"
#include "xse/affinity.h"
#include "xse/workload.h"
#include "xse/power.h"
#include "xse/brute.h"

#include <windows.h>
#include <psapi.h>
#include <tlhelp32.h>
#include <algorithm>
#include <map>
#include <set>

#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <iostream>
#include <sstream>
#include <string>
#include <thread>
#include <vector>

namespace {

bool imageMatches(int pid, const std::string& pdhName) {
    HANDLE h = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, FALSE, static_cast<DWORD>(pid));
    if (!h) return false;
    wchar_t buf[512];
    DWORD n = 512;
    bool ok = QueryFullProcessImageNameW(h, 0, buf, &n) != 0;
    CloseHandle(h);
    if (!ok) return false;
    char narrow[512] = {0};
    WideCharToMultiByte(CP_UTF8, 0, buf, -1, narrow, 512, nullptr, nullptr);
    std::string full(narrow);
    size_t slash = full.find_last_of("\\/");
    std::string base = slash == std::string::npos ? full : full.substr(slash + 1);
    size_t dot = base.find_last_of('.');
    std::string stem = dot == std::string::npos ? base : base.substr(0, dot);
    for (auto& ch : stem) ch = static_cast<char>(::tolower(ch));
    std::string want = pdhName;
    for (auto& ch : want) ch = static_cast<char>(::tolower(ch));
    if (want.empty() || stem.empty()) return false;
    // PDH 实例名截断到 15 字符，允许互相做前缀匹配
    return stem.find(want) == 0 || want.find(stem) == 0;
}

std::string imageStem(int pid) {
    HANDLE h = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, FALSE, static_cast<DWORD>(pid));
    if (!h) return "";
    wchar_t buf[512];
    DWORD n = 512;
    bool ok = QueryFullProcessImageNameW(h, 0, buf, &n) != 0;
    CloseHandle(h);
    if (!ok) return "";
    char narrow[512] = {0};
    WideCharToMultiByte(CP_UTF8, 0, buf, -1, narrow, 512, nullptr, nullptr);
    std::string full(narrow);
    size_t slash = full.find_last_of("\\/");
    std::string base = slash == std::string::npos ? full : full.substr(slash + 1);
    size_t dot = base.find_last_of('.');
    std::string stem = dot == std::string::npos ? base : base.substr(0, dot);
    for (auto& ch : stem) ch = static_cast<char>(::tolower(ch));
    return stem;
}

std::vector<int> pidsWithStem(const std::string& wantRaw) {
    std::vector<int> out;
    std::string want = wantRaw;
    for (auto& ch : want) ch = static_cast<char>(::tolower(ch));

    PROCESSENTRY32W pe;
    pe.dwSize = sizeof(pe);
    HANDLE snap = CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0);
    if (snap == INVALID_HANDLE_VALUE) return out;
    if (Process32FirstW(snap, &pe)) {
        do {
            char narrow[260] = {0};
            WideCharToMultiByte(CP_UTF8, 0, pe.szExeFile, -1, narrow, 260, nullptr, nullptr);
            std::string stem(narrow);
            size_t dot = stem.find_last_of('.');
            if (dot != std::string::npos) stem = stem.substr(0, dot);
            for (auto& ch : stem) ch = static_cast<char>(::tolower(ch));
            if (stem.empty() || want.empty()) continue;
            if (stem.find(want) == 0 || want.find(stem) == 0)
                out.push_back(static_cast<int>(pe.th32ProcessID));
        } while (Process32NextW(snap, &pe));
    }
    CloseHandle(snap);
    return out;
}

bool anyListedRunning(const std::vector<std::string>& list) {
    if (list.empty()) return false;
    PROCESSENTRY32W pe;
    pe.dwSize = sizeof(pe);
    HANDLE snap = CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0);
    if (snap == INVALID_HANDLE_VALUE) return true; // 拿不到快照就别跳过，保持原行为
    bool found = false;
    if (Process32FirstW(snap, &pe)) {
        do {
            char narrow[260] = {0};
            WideCharToMultiByte(CP_UTF8, 0, pe.szExeFile, -1, narrow, 260, nullptr, nullptr);
            std::string stem(narrow);
            size_t dot = stem.find_last_of('.');
            if (dot != std::string::npos) stem = stem.substr(0, dot);
            for (auto& ch : stem) ch = static_cast<char>(::tolower(ch));
            if (stem.empty()) continue;
            for (size_t q = 0; q < list.size(); ++q) {
                std::string want = list[q];
                for (auto& ch : want) ch = static_cast<char>(::tolower(ch));
                if (want.empty()) continue;
                if (stem.find(want) == 0 || want.find(stem) == 0) { found = true; break; }
            }
            if (found) break;
        } while (Process32NextW(snap, &pe));
    }
    CloseHandle(snap);
    return found;
}

bool hasVisibleWindow(int pid);

int memoryLoadPercent() {
    MEMORYSTATUSEX ms;
    ms.dwLength = sizeof(ms);
    if (!GlobalMemoryStatusEx(&ms)) return 0;
    return static_cast<int>(ms.dwMemoryLoad);
}

int trimIdleListed(const std::vector<std::string>& list) {
    int trimmed = 0;
    std::set<int> seen;
    for (size_t q = 0; q < list.size(); ++q) {
        std::vector<int> pids = pidsWithStem(list[q]);
        for (size_t k = 0; k < pids.size(); ++k) {
            int pid = pids[k];
            if (pid <= 4 || seen.count(pid)) continue;
            seen.insert(pid);
            if (hasVisibleWindow(pid)) continue; // 正在用的窗口不动
            HANDLE h = OpenProcess(PROCESS_QUERY_INFORMATION | PROCESS_SET_QUOTA, FALSE,
                                   static_cast<DWORD>(pid));
            if (!h) continue;
            if (EmptyWorkingSet(h)) ++trimmed;
            CloseHandle(h);
        }
    }
    return trimmed;
}

DWORD g_enumPid = 0;
bool g_enumFound = false;

BOOL CALLBACK enumVisibleProc(HWND h, LPARAM) {
    DWORD pid = 0;
    GetWindowThreadProcessId(h, &pid);
    if (pid == g_enumPid && IsWindowVisible(h)) {
        g_enumFound = true;
        return FALSE;
    }
    return TRUE;
}

// 有可见窗口的进程视为"用户正在用的"，不参与自动压核
bool hasVisibleWindow(int pid) {
    g_enumPid = static_cast<DWORD>(pid);
    g_enumFound = false;
    EnumWindows(enumVisibleProc, 0);
    return g_enumFound;
}

// 无边框全屏 / 独占全屏：窗口矩形覆盖所在显示器（含任务栏区域）
bool isFullscreenWindow(HWND h) {
    if (!h || !IsWindowVisible(h) || IsIconic(h)) return false;
    RECT r;
    if (!GetWindowRect(h, &r)) return false;
    MONITORINFO mi;
    mi.cbSize = sizeof(mi);
    HMONITOR mon = MonitorFromWindow(h, MONITOR_DEFAULTTONEAREST);
    if (!mon || !GetMonitorInfoW(mon, &mi)) return false;
    const int tol = 3;
    return r.left <= mi.rcMonitor.left + tol && r.top <= mi.rcMonitor.top + tol &&
           r.right >= mi.rcMonitor.right - tol && r.bottom >= mi.rcMonitor.bottom - tol;
}

// 单核口径：窗口内 kernel+user 时间占比
double busyCpuPercent(int pid, int ms) {    HANDLE h = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, FALSE, static_cast<DWORD>(pid));
    if (!h) return 0.0;
    FILETIME c0, e0, k0, u0, c1, e1, k1, u1;
    if (!GetProcessTimes(h, &c0, &e0, &k0, &u0)) { CloseHandle(h); return 0.0; }
    std::this_thread::sleep_for(std::chrono::milliseconds(ms));
    bool ok = GetProcessTimes(h, &c1, &e1, &k1, &u1) != 0;
    CloseHandle(h);
    if (!ok) return 0.0;
    auto toMs = [](const FILETIME& a, const FILETIME& b) {
        unsigned long long x = (static_cast<unsigned long long>(a.dwHighDateTime) << 32) | a.dwLowDateTime;
        unsigned long long y = (static_cast<unsigned long long>(b.dwHighDateTime) << 32) | b.dwLowDateTime;
        return static_cast<double>(y - x) / 10000.0;
    };
    double used = toMs(k0, k1) + toMs(u0, u1);
    return used / ms * 100.0;
}

std::vector<std::string> loadList(const std::string& path) {
    std::vector<std::string> out;
    std::ifstream f(path);
    if (!f.is_open()) return out;
    std::string line;
    while (std::getline(f, line)) {
        while (!line.empty() && (line.back() == '\r' || line.back() == ' ')) line.pop_back();
        if (line.empty() || line[0] == '#') continue;
        out.push_back(line);
    }
    return out;
}

std::vector<std::string> loadDenyStems(const std::string& path) {
    std::vector<std::string> out;
    std::ifstream f(path);
    if (!f.is_open()) return out;
    std::string line;
    while (std::getline(f, line)) {
        while (!line.empty() && (line.back() == '\r' || line.back() == ' ')) line.pop_back();
        if (line.size() < 6 || line.compare(0, 5, "deny=") != 0) continue;
        std::string p = line.substr(5);
        size_t cut = p.find_last_of("\\/");
        std::string name = (cut == std::string::npos) ? p : p.substr(cut + 1);
        size_t dot = name.find_last_of('.');
        if (dot != std::string::npos) name = name.substr(0, dot);
        for (auto& ch : name) ch = static_cast<char>(::tolower(ch));
        if (!name.empty()) out.push_back(name);
    }
    return out;
}

double percentOfBudget(double cpuPercent) {
    // 1% 上限，按整机算
    if (cpuPercent <= 0) return 0;
    return cpuPercent;
}

std::wstring toWide(const std::string& s) {
    if (s.empty()) return L"";
    std::wstring out(s.size() * 2, L'\0');
    int n = MultiByteToWideChar(CP_UTF8, 0, s.c_str(), -1, &out[0], static_cast<int>(out.size()));
    if (n <= 0) return L"";
    out.resize(static_cast<size_t>(n - 1));
    return out;
}

// 原子写状态文件，供 UI 读取；失败不影响主循环
bool writeStatusFile(const std::string& path, int rounds, double cpu, int wsKB, int memLoad,
                     int boosts, const std::string& lastBoost, const std::string& powerName) {
    if (path.empty()) return false;
    SYSTEMTIME st;
    GetLocalTime(&st);
    char stamp[64];
    std::snprintf(stamp, sizeof(stamp), "%04d-%02d-%02d %02d:%02d:%02d",
                  static_cast<int>(st.wYear), static_cast<int>(st.wMonth), static_cast<int>(st.wDay),
                  static_cast<int>(st.wHour), static_cast<int>(st.wMinute), static_cast<int>(st.wSecond));

    std::ostringstream os;
    os << "version=1.0.0\n";
    os << "rounds=" << rounds << "\n";
    os << "cpu=" << cpu << "\n";
    os << "ws_kb=" << wsKB << "\n";
    os << "mem_load=" << memLoad << "\n";
    os << "boost_count=" << boosts << "\n";
    os << "power=" << powerName << "\n";
    os << "last_boost=" << lastBoost << "\n";
    os << "updated=" << stamp << "\n";
    std::string body = os.str();

    std::string tmp = path + ".tmp";
    std::ofstream out(tmp.c_str(), std::ios::binary | std::ios::trunc);
    if (!out.is_open()) return false;
    out.write(body.data(), static_cast<std::streamsize>(body.size()));
    out.close();

    std::wstring wtmp = toWide(tmp);
    std::wstring wdst = toWide(path);
    if (wtmp.empty() || wdst.empty()) return false;
    return MoveFileExW(wtmp.c_str(), wdst.c_str(),
                       MOVEFILE_REPLACE_EXISTING | MOVEFILE_WRITE_THROUGH) != 0;
}

} // namespace

int main(int argc, char** argv) {
    HANDLE single = CreateMutexW(nullptr, TRUE, L"Local\\XGSystemEngineDaemon");
    if (single != nullptr && GetLastError() == ERROR_ALREADY_EXISTS) {
        std::cout << "[guard] 已有守护进程在运行，本次退出（避免重复采样）\n";
        return 0;
    }
    int intervalSec = 30;
    std::string allowFile;
    bool once = false;
    bool autoAffinity = false;
    bool verbose = false;
    std::string autoListFile;
    std::string autoProfileFile;
    std::string statusFile;
    bool forceLegacy = false;
    bool autoBoost = false;
    bool powerAuto = false;
    int trimMemPercent = 0;
    int sampleMs = 400;
    bool bruteCleanupDone = false;

    for (int i = 1; i < argc; ++i) {
        std::string a = argv[i];
        if (a == "--once") once = true;
        else if (a == "--interval" && i + 1 < argc) intervalSec = std::atoi(argv[++i]);
        else if (a == "--allow" && i + 1 < argc) allowFile = argv[++i];
        else if (a == "--auto") autoAffinity = true;
        else if (a == "--auto-list" && i + 1 < argc) autoListFile = argv[++i];
        else if (a == "--auto-profile" && i + 1 < argc) autoProfileFile = argv[++i];
        else if (a == "--status" && i + 1 < argc) statusFile = argv[++i];
        else if (a == "--legacy") forceLegacy = true;
        else if (a == "--boost") autoBoost = true;
        else if (a == "--power-auto") powerAuto = true;
        else if (a == "--trim-mem" && i + 1 < argc) trimMemPercent = std::atoi(argv[++i]);
        else if (a == "--sample-ms" && i + 1 < argc) sampleMs = std::atoi(argv[++i]);
        else if (a == "--verbose") verbose = true;
        else if (a == "--help" || a == "-h") {
            std::cout << "xse_daemon [--interval 秒] [--allow 名单.txt] [--auto --auto-list 名单.txt | --auto-profile profile.txt]"
                         " [--sample-ms 毫秒] [--legacy] [--boost] [--power-auto] [--trim-mem 85] [--status 状态.txt] [--verbose] [--once]\n";
            return 0;
        }
    }
    if (intervalSec < 5) intervalSec = 5;
    if (sampleMs < 100) sampleMs = 100;
    if (sampleMs > 3000) sampleMs = 3000;

    std::vector<std::string> allow = allowFile.empty() ? std::vector<std::string>() : loadList(allowFile);
    size_t cursor = 0;

    std::cout << "XSE daemon 启动 · 预算 ≤1% CPU / ≤1% 内存 · 每 " << intervalSec << " 秒一轮\n";
    std::cout.flush();

    int rounds = 0;
    int boostCount = 0;
    int savedPowerPlan = 0;
    int powerIdleRounds = 0;
    bool powerHigh = false;
    std::string lastBoostStem;
    int lastBoostPid = 0;
    while (true) {
        xse::SelfUsage self = xse::measureSelf(300);

        std::cout << "[self] CPU " << self.cpuPercent << "% · 工作集 "
                  << self.workingSetKB << " KB\n";

        if (!allow.empty()) {
            // 每轮只预热一个目标，避免瞬时 CPU 冲高
            std::string path = allow[cursor % allow.size()];
            cursor++;
            xse::PreloadResult pr = xse::preloadWithDeps(path, 1);
            if (pr.ok) {
                std::cout << "[preload] " << path << " · " << pr.files << " 文件 · "
                          << pr.bytes / 1024 / 1024 << " MB · " << pr.ms << " ms\n";
            } else {
                std::cout << "[preload] 跳过 " << path << "：" << pr.message << "\n";
            }
        }

        if (autoBoost) {
            DWORD fgPid = 0;
            HWND fg = GetForegroundWindow();
            if (fg) GetWindowThreadProcessId(fg, &fgPid);
            bool boostActive = false;
            if (fgPid > 4) {
                std::string stem = imageStem(static_cast<int>(fgPid));
                auto tag = xse::detectWorkload(stem);
                static const char* kNoBoost[] = {
                    "gamebar", "gamebarpresencewriter", "gamemanager", "explorer",
                    "chrome", "msedge", "firefox", "code", "devenv", "doubao"
                };
                bool blocked = false;
                for (size_t k = 0; k < sizeof(kNoBoost) / sizeof(kNoBoost[0]); ++k)
                    if (stem == kNoBoost[k]) { blocked = true; break; }
                bool fullscreen = isFullscreenWindow(fg);
                bool known = tag.kind != xse::WorkKind::Unknown;
                static std::map<int, int> boosted;
                auto it = boosted.find(static_cast<int>(fgPid));
                // 认识的游戏/视频/3D/大模型，或任何无边框全屏程序都算前台重负载
                if (!stem.empty() && !blocked && (known || fullscreen)) {
                    boostActive = true;
                    if (it == boosted.end()) {
                        xse::CorePlan cores = xse::planCores();
                        std::string msg, err, gpuErr;
                        int done = 0;
                        if (xse::applyRoute(static_cast<int>(fgPid), 1, &msg)) ++done;
                        if (cores.hybrid && !forceLegacy &&
                            xse::applyCpuSets(static_cast<int>(fgPid), true, err)) ++done;
                        if (xse::setEcoQos(static_cast<int>(fgPid), false, err)) ++done;
                        if (xse::setMemoryPriority(static_cast<int>(fgPid), 5, err)) ++done;
                        if (xse::setGpuPreferenceForPid(static_cast<int>(fgPid), 2, &gpuErr)) ++done;
                        std::cout << "[boost] 前台" << (known ? tag.label : "全屏应用") << " "
                                  << stem << " pid=" << fgPid << " · " << done
                                  << " 项已生效（HIGH + GPU 高性能"
                                  << (cores.hybrid && !forceLegacy ? " + CPU Sets P 组" : "")
                                  << (known ? "）\n" : " · 按全屏识别）\n");
                        boosted[static_cast<int>(fgPid)] = rounds;
                        ++boostCount;
                        lastBoostStem = stem;
                        lastBoostPid = static_cast<int>(fgPid);
                    }
                    if (powerAuto && !once && !powerHigh) {
                        std::string pe;
                        int cur = xse::queryPowerPlan(pe);
                        if (cur == 2 || cur == 3) {
                            savedPowerPlan = cur;
                            if (xse::setPowerPlan(1, pe)) {
                                powerHigh = true;
                                std::cout << "[power] 前台重负载，电源计划切到高性能"
                                          << (savedPowerPlan == 3 ? "（原为节能）" : "") << "\n";
                            } else {
                                std::cout << "[power] 切高性能失败：" << pe << "\n";
                            }
                        }
                    }
                }
            }
            if (boostActive) {
                powerIdleRounds = 0;
            } else {
                ++powerIdleRounds;
                if (powerAuto && !once && powerHigh && powerIdleRounds >= 3) {
                    std::string pe;
                    int back = savedPowerPlan == 3 ? 3 : (savedPowerPlan == 2 ? 2 : 0);
                    if (back && xse::setPowerPlan(back, pe)) {
                        powerHigh = false;
                        std::cout << "[power] 重负载已退出 " << powerIdleRounds
                                  << " 轮，恢复原电源计划\n";
                    }
                }
            }
        }

        if (autoAffinity) {
            DWORD fgPid = 0;
            HWND fg = GetForegroundWindow();
            if (fg) GetWindowThreadProcessId(fg, &fgPid);

            std::vector<std::string> autoList =
                autoListFile.empty() ? std::vector<std::string>() : loadList(autoListFile);
            if (!autoProfileFile.empty()) {
                std::vector<std::string> fromProfile = loadDenyStems(autoProfileFile);
                for (size_t q = 0; q < fromProfile.size(); ++q) autoList.push_back(fromProfile[q]);
                std::cout << "[auto] 从问卷画像读取 " << fromProfile.size() << " 个“不需要”的程序\n";
                std::cout.flush();
            }
            if (autoList.empty()) {
                std::cout << "[auto] 未提供名单，自动优化不执行（避免压错）\n";
                std::cout.flush();
            }

            xse::RouteReport rr;
            xse::CorePlan cores = xse::planCores();
            bool useHybrid = cores.hybrid && !forceLegacy;
            int pinned = 0;
            bool anyRunning = !autoList.empty() && anyListedRunning(autoList);
            if (anyRunning) {
                rr = xse::routeSample(sampleMs, 20);
                static std::map<int, int> done; // pid -> 轮次，避免每轮重复设置
                for (size_t i = 0; i < rr.entries.size(); ++i) {
                    const xse::RouteEntry& e = rr.entries[i];
                    if (e.pid <= 4 || static_cast<DWORD>(e.pid) == fgPid) continue;
                    if (e.cpuPercent < 15.0) continue;
                    static const char* kProtected[] = {
                        "system", "csrss", "wininit", "winlogon", "services", "lsass",
                        "svchost", "explorer", "dwm", "audiodg", "msmpeng", "registry",
                        "fontdrvhost", "sihost", "taskhostw",
                        "pwsh", "powershell", "cmd", "conhost", "windowsterminal", "wsl", "bash", "openconsole",
                        "doubao", "chrome", "msedge", "firefox", "code", "devenv", "explorer"
                    };
                    std::string lower = e.name;
                    for (auto& ch : lower) ch = static_cast<char>(::tolower(ch));
                    bool prot = false;
                    for (size_t k = 0; k < sizeof(kProtected) / sizeof(kProtected[0]); ++k)
                        if (lower == kProtected[k]) { prot = true; break; }
                    if (prot) continue;
                    // 大模型 / 视频 / 三维 / 游戏这类真正吃算力的负载留在全核
                    if (xse::detectWorkload(e.name).kind != xse::WorkKind::Unknown) continue;

                    // PDH 的同名实例（如多个 pwsh）可能把 pid 串错，这里按映像名重新取候选，
                    // 再用 GetProcessTimes 实测量出真正在忙的那个，避免压错进程。
                    std::vector<int> cands = pidsWithStem(e.name);
                    if (e.pid > 4) cands.push_back(e.pid);
                    std::sort(cands.begin(), cands.end());
                    cands.erase(std::unique(cands.begin(), cands.end()), cands.end());

                    int bestPid = 0;
                    double bestCpu = 0.0;
                    for (size_t k = 0; k < cands.size(); ++k) {
                        int pid = cands[k];
                        if (pid <= 4 || static_cast<DWORD>(pid) == fgPid) continue;
                        std::string stem = imageStem(pid);
                        if (stem.empty()) continue;
                        bool allowed = false;
                        for (size_t q = 0; q < autoList.size(); ++q) {
                            std::string want = autoList[q];
                            for (auto& ch : want) ch = static_cast<char>(::tolower(ch));
                            if (want.empty()) continue;
                            if (stem.find(want) == 0 || want.find(stem) == 0) { allowed = true; break; }
                        }
                        if (!allowed) continue;
                        bool stemProt = false;
                        for (size_t q = 0; q < sizeof(kProtected) / sizeof(kProtected[0]); ++q)
                            if (stem == kProtected[q]) { stemProt = true; break; }
                        if (stemProt) continue;
                        if (xse::detectWorkload(stem).kind != xse::WorkKind::Unknown) continue;
                        if (hasVisibleWindow(pid)) continue; // 用户正在用的界面进程不动
                        auto dit = done.find(pid);
                        if (dit != done.end() && rounds - dit->second < 4) continue;
                        double cpu = busyCpuPercent(pid, 120);
                        if (verbose) std::cout << "[auto] 候选 " << stem << " pid=" << pid << " 实测 " << cpu << "% 窗口=" << (hasVisibleWindow(pid) ? 1 : 0) << "\n";
                        if (cpu > bestCpu) { bestCpu = cpu; bestPid = pid; }
                    }
                    if (bestPid == 0 || bestCpu < 15.0) continue;

                    std::string err;
                    if (useHybrid) {
                        if (xse::applyAffinity(bestPid, false, err)) {
                            std::string ecoErr, memErr;
                            bool eco = xse::setEcoQos(bestPid, true, ecoErr);
                            bool mem = xse::setMemoryPriority(bestPid, 2, memErr);
                            std::cout << "[auto] 压核 " << e.name << " pid=" << bestPid
                                      << " 实测单核 " << bestCpu << "%"
                                      << (eco ? " · 已进入 EcoQoS" : " · EcoQoS 失败：" + ecoErr)
                                      << (mem ? " · 内存优先级低\n" : " · 内存优先级失败\n");
                            done[bestPid] = rounds;
                            ++pinned;
                        }
                    } else {
                        // 老架构（无 P/E 大小核）：让路 + EcoQoS + 低内存优先级，不绑核
                        std::string routeMsg, memErr;
                        bool yielded = xse::applyRoute(bestPid, 2, &routeMsg);
                        bool eco = xse::setEcoQos(bestPid, true, err);
                        bool mem = xse::setMemoryPriority(bestPid, 2, memErr);
                        std::cout << "[auto] 老架构让路 " << e.name << " pid=" << bestPid
                                  << " 实测单核 " << bestCpu << "%"
                                  << (yielded ? " · 已降优先级" : " · 降优先级失败")
                                  << (eco ? " · 已进入 EcoQoS" : " · EcoQoS 失败")
                                  << (mem ? " · 内存优先级低\n" : " · 内存优先级失败\n");
                        done[bestPid] = rounds;
                        ++pinned;
                    }
                }
            } else {
                std::cout << "[auto] 名单程序均未运行，跳过本轮采样（省 CPU）\n";
            }
            std::cout << "[auto] 扫描 " << rr.scanned << " · 自动优化 " << pinned
                      << " 个 · 显存 " << rr.vramUsedMB << "/" << rr.vramTotalMB << " MB\n";
        }

        if (trimMemPercent > 0) {
            int load = memoryLoadPercent();
            if (load >= trimMemPercent) {
                std::vector<std::string> list =
                    autoListFile.empty() ? std::vector<std::string>() : loadList(autoListFile);
                if (!autoProfileFile.empty()) {
                    std::vector<std::string> fromProfile = loadDenyStems(autoProfileFile);
                    for (size_t q = 0; q < fromProfile.size(); ++q) list.push_back(fromProfile[q]);
                }
                int n = list.empty() ? 0 : trimIdleListed(list);
                std::cout << "[mem] 内存压力 " << load << "% ≥ " << trimMemPercent
                          << "%，回收 " << n << " 个后台进程工作集\n";
            }
        }

        xse::BruteConfig bruteCfg;
        bool bruteOn = xse::bruteLoadConfig(bruteCfg) && bruteCfg.enabled;
        if (bruteOn) {
            xse::BruteReport br = xse::applyBruteRound(bruteCfg.mode, false, bruteCfg.requireGame);
            std::cout << "[brute] " << br.summary << " · 游戏 " << br.gameCount
                      << " 个 · 失败 " << br.failed << " 项\n";
        } else if (!bruteCleanupDone && (xse::bruteFreqActive() || xse::bruteHasSuspended())) {
            // 配置被手工改回关闭或上次异常退出：把遗留的锁频与挂起恢复一次，不带病常驻
            bruteCleanupDone = true;
            std::vector<xse::BruteStep> steps;
            std::string fsum;
            xse::bruteFreqRestore(steps, fsum);
            int resumed = 0;
            xse::bruteResumeAll(resumed);
            std::cout << "[brute] 配置已关闭，清理遗留状态：" << fsum
                      << " · 唤醒 " << resumed << " 个进程\n";
        }

        if (!statusFile.empty()) {
            std::string pe;
            std::string powerName = xse::activePowerPlanName(pe);
            std::string last = lastBoostStem.empty()
                                   ? std::string("-")
                                   : lastBoostStem + " pid=" + std::to_string(lastBoostPid);
            writeStatusFile(statusFile, rounds + 1, self.cpuPercent, self.workingSetKB,
                            memoryLoadPercent(), boostCount, last, powerName);
        }

        std::cout.flush();
        ++rounds;
        if (once || rounds >= 1000000) break;

        // 预算保护：若自身 CPU 超过 1%，本轮加长休眠
        int sleepSec = intervalSec;
        if (percentOfBudget(self.cpuPercent) > 1.0) sleepSec = intervalSec * 2;
        if (bruteOn) sleepSec = bruteCfg.interval > 0 ? bruteCfg.interval : 30;   // 暴力模式固定按 30 秒节拍扫表
        for (int i = 0; i < sleepSec; ++i) {
            std::this_thread::sleep_for(std::chrono::seconds(1));
        }
    }
    return 0;
}
