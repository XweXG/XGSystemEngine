#ifndef _WIN32_WINNT
#define _WIN32_WINNT 0x0601
#endif

#include "xse/brute.h"
#include "xse/affinity.h"
#include "xse/workload.h"

#include <windows.h>
#include <powrprof.h>
#include <psapi.h>
#include <tlhelp32.h>

#include <algorithm>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <map>
#include <set>
#include <sstream>
#include <string>
#include <thread>
#include <vector>

namespace xse {

namespace {

// ------------------------------------------------------------ 基础工具

std::string toUtf8(const std::wstring& w) {
    if (w.empty()) return "";
    int n = WideCharToMultiByte(CP_UTF8, 0, w.c_str(), static_cast<int>(w.size()), nullptr, 0, nullptr, nullptr);
    if (n <= 0) return "";
    std::string s(static_cast<size_t>(n), '\0');
    WideCharToMultiByte(CP_UTF8, 0, w.c_str(), static_cast<int>(w.size()), &s[0], n, nullptr, nullptr);
    return s;
}

std::wstring toWide(const std::string& s) {
    if (s.empty()) return L"";
    int n = MultiByteToWideChar(CP_UTF8, 0, s.c_str(), static_cast<int>(s.size()), nullptr, 0);
    if (n <= 0) return L"";
    std::wstring w(static_cast<size_t>(n), L'\0');
    MultiByteToWideChar(CP_UTF8, 0, s.c_str(), static_cast<int>(s.size()), &w[0], n);
    return w;
}

std::string lowerAscii(std::string s) {
    for (auto& c : s) c = static_cast<char>(::tolower(c));
    return s;
}

std::string dataDir() {
    wchar_t buf[512];
    DWORD n = GetEnvironmentVariableW(L"LOCALAPPDATA", buf, 512);
    std::string base = (n > 0 && n < 512) ? toUtf8(std::wstring(buf)) : std::string(".");
    std::string dir = base + "\\XGSystemEngine";
    CreateDirectoryA(dir.c_str(), nullptr);
    return dir;
}

bool writeFileAtomic(const std::string& path, const std::string& body) {
    std::string tmp = path + ".tmp";
    std::ofstream out(tmp.c_str(), std::ios::binary | std::ios::trunc);
    if (!out.is_open()) return false;
    out.write(body.data(), static_cast<std::streamsize>(body.size()));
    out.close();
    std::wstring wtmp = toWide(tmp), wdst = toWide(path);
    if (wtmp.empty() || wdst.empty()) return false;
    return MoveFileExW(wtmp.c_str(), wdst.c_str(),
                       MOVEFILE_REPLACE_EXISTING | MOVEFILE_WRITE_THROUGH) != 0;
}

bool isElevatedNow() {
    HANDLE tok = nullptr;
    if (!OpenProcessToken(GetCurrentProcess(), TOKEN_QUERY, &tok)) return false;
    TOKEN_ELEVATION el = {};
    DWORD len = 0;
    bool ok = GetTokenInformation(tok, TokenElevation, &el, sizeof(el), &len) && el.TokenIsElevated;
    CloseHandle(tok);
    return ok;
}

// ------------------------------------------------------------ 进程表

struct ProcRow {
    DWORD pid = 0;
    DWORD ppid = 0;
    std::string stem;
};

std::vector<ProcRow> enumProcs() {
    std::vector<ProcRow> out;
    PROCESSENTRY32W pe;
    pe.dwSize = sizeof(pe);
    HANDLE snap = CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0);
    if (snap == INVALID_HANDLE_VALUE) return out;
    if (Process32FirstW(snap, &pe)) {
        do {
            ProcRow r;
            r.pid = pe.th32ProcessID;
            r.ppid = pe.th32ParentProcessID;
            std::string stem = toUtf8(std::wstring(pe.szExeFile));
            size_t dot = stem.find_last_of('.');
            if (dot != std::string::npos) stem = stem.substr(0, dot);
            r.stem = lowerAscii(stem);
            out.push_back(r);
        } while (Process32NextW(snap, &pe));
    }
    CloseHandle(snap);
    return out;
}

std::string stemOf(DWORD pid) {
    if (pid == 0) return "";
    HANDLE h = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, FALSE, pid);
    if (!h) return "";
    wchar_t buf[512];
    DWORD n = 512;
    bool ok = QueryFullProcessImageNameW(h, 0, buf, &n) != 0;
    CloseHandle(h);
    if (!ok) return "";
    std::string full = toUtf8(std::wstring(buf));
    size_t slash = full.find_last_of("\\/");
    std::string base = slash == std::string::npos ? full : full.substr(slash + 1);
    size_t dot = base.find_last_of('.');
    if (dot != std::string::npos) base = base.substr(0, dot);
    return lowerAscii(base);
}

// 系统关键进程：任何模式下都不碰，碰了桌面会黑/输入会断
bool isCriticalStem(const std::string& s) {
    static const char* kList[] = {
        "system", "idle", "registry", "smss", "csrss", "wininit", "winlogon", "services",
        "lsass", "svchost", "fontdrvhost", "dwm", "sihost", "taskhostw", "ctfmon",
        "explorer", "audiodg", "spoolsv", "searchindexer", "searchapp", "searchhost",
        "startmenuexperiencehost", "shellexperiencehost", "textinputhost",
        "securityhealthservice", "securityhealthsystray", "msmpeng", "mpdefendercoreservice",
        "nissrv", "wscsvc", "sgrmbroker", "wudfhost", "runtimebroker",
        "applicationframehost", "wwahost", "dllhost", "shellexperiencehost",
        "nvcontainer", "nvsphelper64", "nvdisplaycontainer", "nvidia share",
        "amdow", "amdfendr", "amdryzenmaster", "igfxem", "igfxhk",
        "xse_daemon", "xse_cli", "xse_core", "xgsystemengine", "xseshell",
        "doubao", "audiodg"
    };
    for (size_t i = 0; i < sizeof(kList) / sizeof(kList[0]); ++i) {
        if (s == kList[i]) return true;
    }
    if (s.find("anticheat") != std::string::npos) return true;
    if (s.find("battleye") != std::string::npos) return true;
    return false;
}

// 反作弊 / 启动器 / 平台组件：降优先级可以，挂起会把游戏一起弄崩
bool isSuspendGuard(const std::string& s) {
    static const char* kList[] = {
        "vgc", "vgk", "easyanticheat", "easyanticheat_eos", "beservice", "start_protected_game",
        "nprotect", "gameguard", "mhyprot", "mhyprot2", "mhyprot3", "tenprotect", "ace-game",
        "anticheatexpert", "xigncode", "steam", "steamwebhelper", "steamservice",
        "epicgameslauncher", "epicwebhelper", "battle.net", "agent", "riotclient",
        "riotclientservices", "wegame", "tgp", "origin", "ea desktop", "eadesktop",
        "ubisoftconnect", "uplay", "goggalaxy", "galaxyclient"
    };
    for (size_t i = 0; i < sizeof(kList) / sizeof(kList[0]); ++i) {
        if (s == kList[i]) return true;
    }
    return false;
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
bool hasVisibleWindow(DWORD pid) {
    g_enumPid = pid;
    g_enumFound = false;
    EnumWindows(enumVisibleProc, 0);
    return g_enumFound;
}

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

DWORD foregroundPid() {
    HWND fg = GetForegroundWindow();
    if (!fg) return 0;
    DWORD pid = 0;
    GetWindowThreadProcessId(fg, &pid);
    return pid;
}

// 挂起/唤醒原语（ntdll 动态取，兼容 Win7）
using NtProcFn = long(__stdcall*)(HANDLE);
NtProcFn ntSuspend() {
    static NtProcFn fn = reinterpret_cast<NtProcFn>(
        GetProcAddress(GetModuleHandleW(L"ntdll.dll"), "NtSuspendProcess"));
    return fn;
}
NtProcFn ntResume() {
    static NtProcFn fn = reinterpret_cast<NtProcFn>(
        GetProcAddress(GetModuleHandleW(L"ntdll.dll"), "NtResumeProcess"));
    return fn;
}

// ------------------------------------------------------------ 配置 / 名单

std::vector<std::string> loadStemList(const std::string& path) {
    std::vector<std::string> out;
    std::ifstream f(path.c_str());
    if (!f.is_open()) return out;
    std::string line;
    while (std::getline(f, line)) {
        while (!line.empty() && (line.back() == '\r' || line.back() == ' ' || line.back() == '\t')) line.pop_back();
        if (line.empty() || line[0] == '#') continue;
        size_t slash = line.find_last_of("\\/");
        std::string base = slash == std::string::npos ? line : line.substr(slash + 1);
        size_t dot = base.find_last_of('.');
        if (dot != std::string::npos) base = base.substr(0, dot);
        if (!base.empty()) out.push_back(lowerAscii(base));
    }
    return out;
}

// ------------------------------------------------------------ 频率：电源设置

const GUID kSubProcessor = {0x54533251, 0x82be, 0x4824, {0x96, 0xc1, 0x47, 0xb6, 0x0b, 0x74, 0x0d, 0x00}};
const GUID kPerfBoostMode = {0xbe337238, 0x0d82, 0x4146, {0xa9, 0x60, 0x4f, 0x37, 0x49, 0xd4, 0x70, 0xc7}};
const GUID kProcThrottleMin = {0x893dee76, 0xe2af, 0x4c7f, {0x83, 0xe5, 0x8f, 0xdc, 0xb2, 0xba, 0xb9, 0xa1}};
const GUID kProcThrottleMax = {0xbc5038f7, 0x23e0, 0x4960, {0x96, 0xda, 0x33, 0xab, 0xaf, 0x59, 0x35, 0xec}};
const GUID kCpMinCores = {0x0cc5b647, 0xc1df, 0x4637, {0x89, 0x1a, 0xde, 0xc3, 0x5c, 0x31, 0x85, 0x83}};
const GUID kCpMaxCores = {0xea062031, 0x0e34, 0x4ff1, {0x9b, 0x6d, 0xeb, 0x10, 0x59, 0x33, 0x40, 0x28}};

struct PowerItem {
    const char* id;
    const char* label;
    GUID setting;
    DWORD acMax;
    DWORD dcMax;
};

const PowerItem kPowerItems[] = {
    {"cpu_min", "处理器最低状态", kProcThrottleMin, 100, 100},
    {"cpu_max", "处理器最高状态", kProcThrottleMax, 100, 100},
    {"perf_boost", "性能提升模式（激进）", kPerfBoostMode, 2, 2},
    {"park_min", "核心停放下限", kCpMinCores, 100, 100},
    {"park_max", "核心停放上限", kCpMaxCores, 100, 100},
};

bool activeScheme(GUID& g, std::string& err) {
    GUID* p = nullptr;
    DWORD rc = PowerGetActiveScheme(nullptr, &p);
    if (rc != ERROR_SUCCESS || !p) {
        err = "读取当前电源方案失败：" + std::to_string(rc);
        return false;
    }
    g = *p;
    LocalFree(p);
    return true;
}

bool readPowerValue(const PowerItem& it, bool dc, DWORD& out) {
    GUID scheme{};
    std::string err;
    if (!activeScheme(scheme, err)) return false;
    DWORD v = 0;
    DWORD rc = dc ? PowerReadDCValueIndex(nullptr, &scheme, &kSubProcessor, &it.setting, &v)
                  : PowerReadACValueIndex(nullptr, &scheme, &kSubProcessor, &it.setting, &v);
    if (rc != ERROR_SUCCESS) return false;
    out = v;
    return true;
}

bool writePowerValue(const PowerItem& it, bool dc, DWORD v, std::string& err) {
    GUID scheme{};
    if (!activeScheme(scheme, err)) return false;
    DWORD rc = dc ? PowerWriteDCValueIndex(nullptr, &scheme, &kSubProcessor, &it.setting, v)
                  : PowerWriteACValueIndex(nullptr, &scheme, &kSubProcessor, &it.setting, v);
    if (rc != ERROR_SUCCESS) {
        err = (rc == ERROR_ACCESS_DENIED) ? "写入被拒绝（需要管理员）"
                                          : ("写入失败：" + std::to_string(rc));
        return false;
    }
    PowerSetActiveScheme(nullptr, &scheme);
    return true;
}

std::string freqSnapshotPath() { return dataDir() + "\\brute-freq.tsv"; }
std::string suspendedStatePath() { return dataDir() + "\\brute-suspended.tsv"; }

std::set<DWORD> loadSuspendedPids() {
    std::set<DWORD> out;
    std::ifstream in(suspendedStatePath().c_str(), std::ios::binary);
    if (!in) return out;
    std::string line;
    while (std::getline(in, line)) {
        while (!line.empty() && (line.back() == '\r' || line.back() == ' ')) line.pop_back();
        if (line.empty() || line[0] == '#') continue;
        DWORD pid = static_cast<DWORD>(std::strtoul(line.c_str(), nullptr, 10));
        if (pid > 8) out.insert(pid);
    }
    return out;
}

bool saveSuspendedPids(const std::set<DWORD>& pids) {
    if (pids.empty()) {
        DeleteFileW(toWide(suspendedStatePath()).c_str());
        return true;
    }
    std::ostringstream os;
    os << "# XSE brute suspended pids\n";
    for (std::set<DWORD>::const_iterator it = pids.begin(); it != pids.end(); ++it) os << *it << "\n";
    return writeFileAtomic(suspendedStatePath(), os.str());
}

std::map<std::string, std::string> loadFreqSnapshot();
bool saveFreqSnapshot(const std::vector<std::string>& lines);

bool markSnapshotFlags(const std::vector<BruteStep>& steps) {
    std::map<std::string, std::string> snap = loadFreqSnapshot();
    bool changed = false;
    for (size_t i = 0; i < steps.size(); ++i) {
        const BruteStep& st = steps[i];
        if (!st.ok) continue;
        if (st.id == "gpu_lock_core") { snap["nv.lgc"] = "1"; changed = true; }
        else if (st.id == "gpu_lock_mem") { snap["nv.lmc"] = "1"; changed = true; }
        else if (st.id == "gpu_pm") { snap["nv.pmode_applied"] = "1"; changed = true; }
        else if (st.id == "gpu_pl") { snap["nv.pl_applied"] = "1"; changed = true; }
    }
    if (snap.count("snapshot.version") == 0) { snap["snapshot.version"] = "2"; changed = true; }
    if (!changed) return false;
    std::vector<std::string> lines;
    for (std::map<std::string, std::string>::const_iterator it = snap.begin(); it != snap.end(); ++it)
        lines.push_back(it->first + "=" + it->second);
    return saveFreqSnapshot(lines);
}

std::map<std::string, std::string> loadFreqSnapshot() {
    std::map<std::string, std::string> m;
    std::ifstream in(freqSnapshotPath().c_str(), std::ios::binary);
    if (!in) return m;
    std::string line;
    while (std::getline(in, line)) {
        size_t p = line.find('=');
        if (p == std::string::npos) continue;
        m[line.substr(0, p)] = line.substr(p + 1);
    }
    return m;
}

// ------------------------------------------------------------ 外部命令（nvidia-smi）

bool runCapture(const std::wstring& cmdline, std::string& out, int timeoutMs) {
    SECURITY_ATTRIBUTES sa;
    sa.nLength = sizeof(sa);
    sa.lpSecurityDescriptor = nullptr;
    sa.bInheritHandle = TRUE;
    HANDLE rd = nullptr, wr = nullptr;
    if (!CreatePipe(&rd, &wr, &sa, 0)) return false;
    SetHandleInformation(rd, HANDLE_FLAG_INHERIT, 0);

    STARTUPINFOW si;
    ZeroMemory(&si, sizeof(si));
    si.cb = sizeof(si);
    si.dwFlags = STARTF_USESTDHANDLES | STARTF_USESHOWWINDOW;
    si.wShowWindow = SW_HIDE;
    si.hStdOutput = wr;
    si.hStdError = wr;
    PROCESS_INFORMATION pi;
    ZeroMemory(&pi, sizeof(pi));

    std::wstring cmd = cmdline;   // CreateProcessW 需要可写缓冲
    BOOL ok = CreateProcessW(nullptr, const_cast<wchar_t*>(cmd.c_str()), nullptr, nullptr, TRUE,
                             CREATE_NO_WINDOW, nullptr, nullptr, &si, &pi);
    CloseHandle(wr);
    if (!ok) {
        CloseHandle(rd);
        return false;
    }
    DWORD wait = WaitForSingleObject(pi.hProcess, static_cast<DWORD>(timeoutMs));
    if (wait != WAIT_OBJECT_0) TerminateProcess(pi.hProcess, 0);

    std::string buf;
    char chunk[4096];
    DWORD avail = 0;
    while (PeekNamedPipe(rd, nullptr, 0, nullptr, &avail, nullptr) && avail > 0) {
        DWORD got = 0;
        if (!ReadFile(rd, chunk, sizeof(chunk), &got, nullptr) || got == 0) break;
        buf.append(chunk, got);
        if (buf.size() > 8192) break;
    }
    DWORD code = 0;
    GetExitCodeProcess(pi.hProcess, &code);
    CloseHandle(pi.hThread);
    CloseHandle(pi.hProcess);
    CloseHandle(rd);
    out = buf;
    return code == 0;
}

bool findNvidiaSmi(std::wstring& path) {
    const wchar_t* cands[] = {
        L"C:\\Windows\\System32\\nvidia-smi.exe",
        L"C:\\Program Files\\NVIDIA Corporation\\NVSMI\\nvidia-smi.exe",
        L"C:\\Program Files\\NVIDIA Corporation\\NVIDIA App\\nvidia-smi.exe"
    };
    for (size_t i = 0; i < sizeof(cands) / sizeof(cands[0]); ++i) {
        if (GetFileAttributesW(cands[i]) != INVALID_FILE_ATTRIBUTES) {
            path = cands[i];
            return true;
        }
    }
    return false;
}

std::vector<std::string> splitCsv(const std::string& s) {
    std::vector<std::string> out;
    size_t start = 0;
    while (start <= s.size()) {
        size_t comma = s.find(',', start);
        std::string part = s.substr(start, comma == std::string::npos ? std::string::npos : comma - start);
        while (!part.empty() && (part.front() == ' ')) part.erase(part.begin());
        while (!part.empty() && (part.back() == ' ' || part.back() == '\r' || part.back() == '\n')) part.pop_back();
        out.push_back(part);
        if (comma == std::string::npos) break;
        start = comma + 1;
    }
    return out;
}

// ------------------------------------------------------------ 频率：主流程

bool applyCpuFreqMax(std::vector<BruteStep>& steps, std::string& summary) {
    bool any = false;
    for (size_t i = 0; i < sizeof(kPowerItems) / sizeof(kPowerItems[0]); ++i) {
        const PowerItem& it = kPowerItems[i];
        BruteStep st;
        st.id = it.id;
        st.target = it.label;
        DWORD cur = 0;
        bool has = readPowerValue(it, false, cur);
        st.before = has ? std::to_string(cur) : "未暴露";
        if (!has) {
            st.skipped = true;
            st.after = "未写入";
            st.detail = "当前电源方案没暴露这项设置（Windows 默认隐藏）";
            steps.push_back(st);
            continue;
        }
        std::string err;
        bool ok = writePowerValue(it, false, it.acMax, err);
        if (ok) writePowerValue(it, true, it.dcMax, err);   // 电池态也拉满
        st.ok = ok;
        st.after = std::to_string(it.acMax);
        st.detail = ok ? "AC/DC 已写入并重新激活方案" : err;
        if (ok) any = true;
        steps.push_back(st);
    }
    summary = any ? "CPU 频率上限已拉到 100%" : "CPU 频率写入一项都没成功（多半缺管理员权限）";
    return any;
}

bool applyNvidiaMax(std::vector<BruteStep>& steps, std::string& summary) {
    std::wstring smi;
    if (!findNvidiaSmi(smi)) {
        BruteStep st;
        st.id = "gpu_lock";
        st.target = "GPU / 显存频率";
        st.skipped = true;
        st.after = "无 nvidia-smi";
        st.detail = "未找到 nvidia-smi；A 卡/核显暂无可通用锁频接口";
        steps.push_back(st);
        return false;
    }
    std::string text;
    bool q = runCapture(L"\"" + smi + L"\" --query-gpu=clocks.max.graphics,clocks.max.memory,power.limit,power.max_limit,persistence_mode,name --format=csv,noheader,nounits", text, 5000);
    if (!q) {
        BruteStep st;
        st.id = "gpu_query";
        st.target = "NVIDIA 设备查询";
        st.skipped = true;
        st.detail = "nvidia-smi 查询失败：" + text;
        steps.push_back(st);
        return false;
    }
    std::string first = text;
    size_t nl = first.find('\n');
    if (nl != std::string::npos) first = first.substr(0, nl);
    std::vector<std::string> f = splitCsv(first);
    if (f.size() < 6) {
        BruteStep st;
        st.id = "gpu_query";
        st.target = "NVIDIA 设备查询";
        st.skipped = true;
        st.detail = "输出格式不认识：" + first;
        steps.push_back(st);
        return false;
    }
    const std::string gmax = f[0], mmax = f[1], plim = f[2], pmax = f[3], pmode = f[4], gname = f[5];

    bool any = false;

    // 持久模式
    {
        BruteStep st;
        st.id = "gpu_pm";
        st.target = "GPU 持久模式";
        st.before = pmode;
        std::string out;
        bool ok = runCapture(L"\"" + smi + L"\" -i 0 -pm 1", out, 5000);
        st.ok = ok;
        st.after = "Enabled";
        st.detail = ok ? "已开启（减少驱动卸载/重载抖动）" : ("nvidia-smi -pm 1 失败：" + out);
        if (ok) any = true;
        steps.push_back(st);
    }

    // 功耗墙拉到显卡允许的最大值
    {
        BruteStep st;
        st.id = "gpu_pl";
        st.target = "GPU 功耗墙";
        st.before = plim + " W";
        double cur = std::atof(plim.c_str());
        double mx = std::atof(pmax.c_str());
        if (mx <= cur + 0.01) {
            st.skipped = true;
            st.after = "已是上限";
            st.detail = "当前功耗墙已是硬件允许的最大值";
        } else {
            std::string out;
            char cmd[256];
            std::snprintf(cmd, sizeof(cmd), " -i 0 -pl %.2f", mx);
            bool ok = runCapture(L"\"" + smi + L"\" " + toWide(std::string(cmd)), out, 5000);
            st.ok = ok;
            st.after = pmax + " W";
            st.detail = ok ? "已抬到最大功耗墙" : ("驱动拒绝（笔记本/公版常见）：" + out);
            if (ok) any = true;
        }
        steps.push_back(st);
    }

    // 图形频率锁定到硬件最大值
    {
        BruteStep st;
        st.id = "gpu_lock_core";
        st.target = "GPU 核心频率";
        st.before = "自适应";
        std::string out;
        bool ok = runCapture(L"\"" + smi + L"\" -i 0 -lgc " + toWide(gmax), out, 5000);
        st.ok = ok;
        st.after = gmax + " MHz";
        st.detail = ok ? ("已锁定 " + gname + " 的最高图形频率") : ("驱动不支持锁频：" + out);
        if (ok) any = true;
        steps.push_back(st);
    }

    // 显存频率：GeForce 多数驱动不支持 -lmc，如实上报
    {
        BruteStep st;
        st.id = "gpu_lock_mem";
        st.target = "显存频率";
        st.before = "自适应";
        std::string out;
        bool ok = runCapture(L"\"" + smi + L"\" -i 0 -lmc " + toWide(mmax), out, 5000);
        st.ok = ok;
        st.after = ok ? (mmax + " MHz") : "未锁定";
        st.detail = ok ? "显存频率已锁到硬件上限"
                       : ("该驱动/显卡不支持独立锁显存频率（GeForce 常见），已随 P0 状态尽力拉满：" + out);
        if (ok) { st.skipped = false; any = true; } else { st.skipped = true; }
        steps.push_back(st);
    }

    summary = any ? "GPU 频率/显存频率/功耗墙已按硬件上限拉满" : "GPU 锁频接口全部被驱动拒绝";
    return any;
}

bool saveFreqSnapshot(const std::vector<std::string>& lines) {
    std::ostream* dummy = nullptr;
    (void)dummy;
    std::ostringstream os;
    os << "# XSE brute freq snapshot\n";
    for (size_t i = 0; i < lines.size(); ++i) os << lines[i] << "\n";
    return writeFileAtomic(freqSnapshotPath(), os.str());
}

} // namespace

// ------------------------------------------------------------ 配置

std::string bruteConfigPath() { return dataDir() + "\\brute.conf"; }
std::string bruteStatusPath() { return dataDir() + "\\brute-status.txt"; }
std::string bruteGameListPath() { return dataDir() + "\\brute-games.txt"; }

bool bruteLoadConfig(BruteConfig& out) {
    out = BruteConfig();
    std::ifstream f(bruteConfigPath().c_str());
    if (!f.is_open()) return false;
    std::string line;
    while (std::getline(f, line)) {
        while (!line.empty() && (line.back() == '\r' || line.back() == ' ')) line.pop_back();
        if (line.empty() || line[0] == '#') continue;
        size_t p = line.find('=');
        if (p == std::string::npos) continue;
        std::string k = line.substr(0, p), v = line.substr(p + 1);
        if (k == "enabled") out.enabled = (v == "1" || v == "true" || v == "on");
        else if (k == "mode") out.mode = v;
        else if (k == "interval") out.interval = std::atoi(v.c_str());
        else if (k == "require_game") out.requireGame = (v != "0");
    }
    if (out.interval < 30) out.interval = 30;
    if (out.mode != "suspend") out.mode = "throttle";
    return true;
}

bool bruteSaveConfig(const BruteConfig& cfg) {
    std::ostringstream os;
    os << "# XSE 暴力模式配置\n";
    os << "enabled=" << (cfg.enabled ? 1 : 0) << "\n";
    os << "mode=" << (cfg.mode == "suspend" ? "suspend" : "throttle") << "\n";
    os << "interval=" << (cfg.interval < 30 ? 30 : cfg.interval) << "\n";
    os << "require_game=" << (cfg.requireGame ? 1 : 0) << "\n";
    return writeFileAtomic(bruteConfigPath(), os.str());
}

bool bruteEnabled() {
    BruteConfig c;
    return bruteLoadConfig(c) && c.enabled;
}

// ------------------------------------------------------------ 频率对外

bool bruteFreqActive() {
    return GetFileAttributesW(toWide(freqSnapshotPath()).c_str()) != INVALID_FILE_ATTRIBUTES;
}

bool bruteFreqMax(bool dryRun, std::vector<BruteStep>& steps, std::string& summary) {
    steps.clear();
    if (!isElevatedNow()) {
        BruteStep st;
        st.id = "elevated";
        st.target = "管理员权限";
        st.ok = false;
        st.detail = "未以管理员运行，频率写入会被系统拒绝";
        steps.push_back(st);
        summary = "需要管理员权限才能锁频";
        return false;
    }

    // 快照只在第一次开启时写，避免覆盖真正的“原始值”
    if (!bruteFreqActive()) {
        std::vector<std::string> snap;
        snap.push_back("snapshot.version=2");
        for (size_t i = 0; i < sizeof(kPowerItems) / sizeof(kPowerItems[0]); ++i) {
            DWORD ac = 0, dc = 0;
            if (readPowerValue(kPowerItems[i], false, ac))
                snap.push_back(std::string("power.") + kPowerItems[i].id + ".ac=" + std::to_string(ac));
            if (readPowerValue(kPowerItems[i], true, dc))
                snap.push_back(std::string("power.") + kPowerItems[i].id + ".dc=" + std::to_string(dc));
        }
        std::wstring smi;
        if (findNvidiaSmi(smi)) {
            std::string t;
            if (runCapture(L"\"" + smi + L"\" --query-gpu=power.limit,persistence_mode --format=csv,noheader,nounits", t, 5000)) {
                size_t nl = t.find('\n');
                std::string first = nl == std::string::npos ? t : t.substr(0, nl);
                std::vector<std::string> f = splitCsv(first);
                if (f.size() >= 2) {
                    snap.push_back("nv.plimit=" + f[0]);
                    snap.push_back("nv.pmode=" + f[1]);
                }
            }
        }
        saveFreqSnapshot(snap);
    }

    if (dryRun) {
        summary = "预演：将把 CPU 100% / GPU 核心与显存锁到硬件上限（不写入）";
        return true;
    }

    bool cpuOk = applyCpuFreqMax(steps, summary);
    std::string gpuSummary;
    bool gpuOk = applyNvidiaMax(steps, gpuSummary);
    markSnapshotFlags(steps);   // 只记录真正锁成功的 GPU 项，关闭时只还原这些
    summary = (cpuOk ? "CPU 已拉满" : "CPU 未拉满") + std::string(" · ") + gpuSummary;
    return cpuOk || gpuOk;
}

bool bruteFreqRestore(std::vector<BruteStep>& steps, std::string& summary) {
    steps.clear();
    std::map<std::string, std::string> snap = loadFreqSnapshot();
    if (snap.empty()) {
        BruteStep st;
        st.id = "restore";
        st.target = "频率快照";
        st.skipped = true;
        st.detail = "没有找到开启前的快照，不做盲目写入";
        steps.push_back(st);
        summary = "没有开启记录，无需还原";
        DeleteFileW(toWide(freqSnapshotPath()).c_str());
        return true;
    }

    bool v2 = snap.count("snapshot.version") != 0;
    bool legacyGpu = !v2 && (snap.count("nv.plimit") != 0 || snap.count("nv.pmode") != 0);

    int restored = 0, failed = 0;
    for (size_t i = 0; i < sizeof(kPowerItems) / sizeof(kPowerItems[0]); ++i) {
        const PowerItem& it = kPowerItems[i];
        std::string acKey = std::string("power.") + it.id + ".ac";
        std::string dcKey = std::string("power.") + it.id + ".dc";
        std::string legacyKey = std::string("power.") + it.id;
        auto fac = snap.find(acKey);
        auto fdc = snap.find(dcKey);
        auto flegacy = snap.find(legacyKey);
        if (fac == snap.end() && fdc == snap.end() && flegacy == snap.end()) continue;

        BruteStep st;
        st.id = std::string("restore_") + it.id;
        st.target = it.label;
        st.before = "已拉满";
        bool ok = true;
        bool any = false;
        std::string err;
        if (fac != snap.end()) {
            any = true;
            DWORD v = static_cast<DWORD>(std::atoi(fac->second.c_str()));
            if (!writePowerValue(it, false, v, err)) ok = false;
            st.after = std::to_string(v);
        }
        if (fdc != snap.end()) {
            any = true;
            DWORD v = static_cast<DWORD>(std::atoi(fdc->second.c_str()));
            if (!writePowerValue(it, true, v, err)) ok = false;
            st.after = std::to_string(v);
        }
        if (fac == snap.end() && fdc == snap.end() && flegacy != snap.end()) {
            any = true;
            DWORD v = static_cast<DWORD>(std::atoi(flegacy->second.c_str()));
            bool acOk = writePowerValue(it, false, v, err);
            bool dcOk = writePowerValue(it, true, v, err);
            ok = acOk && dcOk;
            st.after = std::to_string(v);
        }
        st.ok = ok && any;
        st.detail = st.ok ? "已恢复开启前的 AC/DC 值" : err;
        if (st.ok) ++restored; else ++failed;
        steps.push_back(st);
    }

    std::wstring smi;
    if (findNvidiaSmi(smi)) {
        bool doCore = snap.count("nv.lgc") != 0 || legacyGpu;
        bool doMem = snap.count("nv.lmc") != 0 || legacyGpu;
        auto pl = snap.find("nv.plimit");
        auto pm = snap.find("nv.pmode");
        bool doPl = (snap.count("nv.pl_applied") != 0 || legacyGpu) && pl != snap.end();
        bool doPm = (snap.count("nv.pmode_applied") != 0 || legacyGpu) && pm != snap.end();
        if (doCore || doMem || doPl || doPm) {
            std::string out;
            bool okAll = true;
            bool coreOk = true, memOk = true, plOk = true, pmOk = true;
            if (doCore) {
                coreOk = runCapture(L"\"" + smi + L"\" -i 0 -rgc", out, 5000);
                okAll = okAll && coreOk;
            }
            if (doMem) {
                memOk = runCapture(L"\"" + smi + L"\" -i 0 -rmc", out, 5000);
                okAll = okAll && memOk;
            }
            if (doPl) {
                char cmd[256];
                std::snprintf(cmd, sizeof(cmd), " -i 0 -pl %.2f", std::atof(pl->second.c_str()));
                plOk = runCapture(L"\"" + smi + L"\" " + toWide(std::string(cmd)), out, 5000);
                okAll = okAll && plOk;
            }
            if (doPm) {
                std::wstring arg = (lowerAscii(pm->second) == "enabled") ? L" -pm 1" : L" -pm 0";
                pmOk = runCapture(L"\"" + smi + L"\"" + arg, out, 5000);
                okAll = okAll && pmOk;
            }
            BruteStep st;
            st.id = "restore_gpu";
            st.target = "GPU / 显存频率";
            st.ok = okAll;
            st.after = "已解除本会话的锁定";
            std::ostringstream d;
            d << "核心锁 " << (doCore ? (coreOk ? "已解锁" : "解锁失败") : "未动过")
              << " · 显存锁 " << (doMem ? (memOk ? "已解锁" : "解锁失败") : "未动过")
              << " · 功耗墙 " << (doPl ? (plOk ? "已恢复" : "恢复失败") : "未动过")
              << " · 持久模式 " << (doPm ? (pmOk ? "已恢复" : "恢复失败") : "未动过");
            st.detail = d.str() + (okAll ? "" : ("（" + out + "）"));
            if (okAll) ++restored; else ++failed;
            steps.push_back(st);
        }
    }

    summary = "频率还原：" + std::to_string(restored) + " 项成功 / " + std::to_string(failed) + " 项失败";
    if (steps.size() == 1 && steps[0].id == "restore") summary = "没有开启记录，无需还原";
    // 还原不完整时保留快照，下一次关闭还能重试；全部成功才删
    if (failed == 0) DeleteFileW(toWide(freqSnapshotPath()).c_str());
    return failed == 0;
}

// ------------------------------------------------------------ 一轮压制

bool bruteHasSuspended() {
    return !loadSuspendedPids().empty();
}

bool bruteResumeAll(int& resumed) {
    resumed = 0;
    std::set<DWORD> pids = loadSuspendedPids();
    if (pids.empty()) return true;
    NtProcFn fn = ntResume();
    if (!fn) return false;

    std::set<DWORD> keep;
    int failed = 0;
    for (std::set<DWORD>::iterator it = pids.begin(); it != pids.end(); ++it) {
        DWORD pid = *it;
        if (pid <= 8) continue;
        HANDLE h = OpenProcess(PROCESS_SUSPEND_RESUME, FALSE, pid);
        if (!h) {
            // 进程已经退出就丢掉记录；权限不足则保留，下次还能重试
            if (GetLastError() != ERROR_INVALID_PARAMETER) {
                keep.insert(pid);
                ++failed;
            }
            continue;
        }
        if (fn(h) == 0) ++resumed;
        else { keep.insert(pid); ++failed; }
        CloseHandle(h);
    }
    if (keep.empty()) DeleteFileW(toWide(suspendedStatePath()).c_str());
    else saveSuspendedPids(keep);
    return failed == 0;
}

BruteReport applyBruteRound(const std::string& modeIn, bool dryRun, bool requireGame) {
    BruteReport r;
    r.mode = (modeIn == "suspend") ? "suspend" : "throttle";
    r.dryRun = dryRun;
    r.elevated = isElevatedNow();
    r.steps.clear();

    std::vector<ProcRow> procs = enumProcs();
    r.scanned = static_cast<int>(procs.size());

    // 父链索引
    std::map<DWORD, DWORD> parent;
    std::map<DWORD, std::string> stems;
    for (size_t i = 0; i < procs.size(); ++i) {
        parent[procs[i].pid] = procs[i].ppid;
        stems[procs[i].pid] = procs[i].stem;
    }

    // 名单里的自定义游戏
    std::vector<std::string> extra = loadStemList(bruteGameListPath());
    auto inExtra = [&](const std::string& s) {
        for (size_t i = 0; i < extra.size(); ++i)
            if (s == extra[i] || s.find(extra[i]) == 0 || extra[i].find(s) == 0) return true;
        return false;
    };

    DWORD fg = foregroundPid();
    std::set<DWORD> games;
    // 1) 前台全屏 2) 引擎/名字识别 3) 自定义名单
    for (size_t i = 0; i < procs.size(); ++i) {
        DWORD pid = procs[i].pid;
        if (pid <= 8) continue;
        const std::string& s = procs[i].stem;
        bool isGame = false;
        if (detectWorkload(s).kind == WorkKind::Game) isGame = true;
        if (inExtra(s)) isGame = true;
        if (isGame) games.insert(pid);
    }
    if (fg > 8) {
        HWND h = GetForegroundWindow();
        if (h && isFullscreenWindow(h)) games.insert(fg);
        if (detectWorkload(stems[fg]).kind == WorkKind::Game) games.insert(fg);
    }
    // 游戏子进程（launcher → 本体、本体 → 反作弊/渲染子进程）
    for (size_t i = 0; i < procs.size(); ++i) {
        DWORD pid = procs[i].pid;
        DWORD p = parent[pid];
        int depth = 0;
        while (p > 8 && depth < 8) {
            if (games.count(p)) { games.insert(pid); break; }
            std::map<DWORD, DWORD>::iterator it = parent.find(p);
            if (it == parent.end()) break;
            p = it->second;
            ++depth;
        }
    }
    // 之前挂起的进程：切回标准压制，或某个挂起进程现在成了游戏本体，先精确唤醒
    std::set<DWORD> suspended = loadSuspendedPids();
    bool needResume = r.mode != "suspend";
    for (std::set<DWORD>::iterator it = suspended.begin(); it != suspended.end(); ++it)
        if (games.count(*it)) { needResume = true; break; }
    if (!dryRun && needResume && !suspended.empty()) {
        int resumed = 0;
        bruteResumeAll(resumed);
        suspended = loadSuspendedPids();
        if (resumed > 0) {
            BruteStep st;
            st.id = "resume";
            st.target = "上次挂起的进程";
            st.ok = true;
            st.after = std::to_string(resumed) + " 个";
            st.detail = "切换强度或游戏重新启动，先唤醒上次挂起的进程";
            r.steps.push_back(st);
        }
    }

    // 游戏进程本身保持最高优先级 + P 核 + 正常内存优先级
    if (!dryRun) {
    for (std::set<DWORD>::iterator it = games.begin(); it != games.end(); ++it) {
        DWORD pid = *it;
        HANDLE h = OpenProcess(PROCESS_SET_INFORMATION, FALSE, pid);
        if (h) {
            SetPriorityClass(h, HIGH_PRIORITY_CLASS);
            CloseHandle(h);
        }
        std::string err;
        applyAffinity(static_cast<int>(pid), true, err);
        setEcoQos(static_cast<int>(pid), false, err);
        setMemoryPriority(static_cast<int>(pid), 5, err);
    }
    }
    r.gameCount = static_cast<int>(games.size());
    std::ostringstream gl;
    int shown = 0;
    for (std::set<DWORD>::iterator it = games.begin(); it != games.end(); ++it) {
        if (shown++ >= 8) { gl << " 等"; break; }
        gl << stems[*it] << " pid=" << *it << (shown < static_cast<int>(games.size()) ? "、" : "");
    }
    r.gameList = gl.str();
    if (r.gameList.empty()) r.gameList = "未识别到游戏";

    if (requireGame && !dryRun && games.empty()) {
        int resumed = 0;
        if (bruteHasSuspended()) bruteResumeAll(resumed);
        BruteStep st;
        st.id = "idle";
        st.target = "游戏检测";
        st.skipped = true;
        st.detail = "没有检测到游戏，本轮不压制也不锁频（可在配置里关掉 require_game）";
        r.steps.push_back(st);
        r.summary = "未检测到游戏，待机";
        if (resumed > 0) r.summary += " · 已唤醒 " + std::to_string(resumed) + " 个上次挂起的进程";
        bruteWriteStatus(r, bruteStatusPath());
        return r;
    }

    // 频率先拉满（游戏在跑才值得锁）
    if (!dryRun) {
        std::vector<BruteStep> fsteps;
        std::string fsum;
        bruteFreqMax(false, fsteps, fsum);
        for (size_t i = 0; i < fsteps.size(); ++i) r.steps.push_back(fsteps[i]);
        for (size_t i = 0; i < fsteps.size(); ++i) {
            if (fsteps[i].ok) continue;
            if (fsteps[i].skipped) ++r.skipped; else ++r.failed;
        }
    }

    // 逐个压制
    int okCount = 0, failCount = 0, skipCount = 0, suspCount = 0;
    std::ostringstream sample;
    int sampleShown = 0;
    NtProcFn suspendFn = ntSuspend();

    for (size_t i = 0; i < procs.size(); ++i) {
        DWORD pid = procs[i].pid;
        const std::string& stem = procs[i].stem;
        if (pid <= 8) continue;
        if (pid == GetCurrentProcessId()) continue;
        if (pid == fg) continue;                     // 前台不是游戏也先留着，避免把用户正在看的界面冻住
        if (games.count(pid)) continue;
        if (isCriticalStem(stem)) { ++skipCount; continue; }
        if (r.mode == "suspend" && isSuspendGuard(stem)) { ++skipCount; continue; }

        HANDLE h = OpenProcess(PROCESS_SET_INFORMATION | PROCESS_QUERY_INFORMATION |
                               PROCESS_SET_QUOTA | PROCESS_SUSPEND_RESUME, FALSE, pid);
        if (!h) {
            HANDLE q = OpenProcess(PROCESS_SET_INFORMATION, FALSE, pid);
            if (!q) { ++failCount; continue; }
            CloseHandle(q);
            h = q;
        }
        bool ok = true;
        if (!dryRun) {
            if (!SetPriorityClass(h, IDLE_PRIORITY_CLASS)) ok = false;
            std::string err;
            if (!applyAffinity(static_cast<int>(pid), false, err)) { /* 老架构/已受限，不算失败 */ }
            setEcoQos(static_cast<int>(pid), true, err);
            setMemoryPriority(static_cast<int>(pid), 2, err);
            if (!hasVisibleWindow(pid)) EmptyWorkingSet(h);
            if (r.mode == "suspend" && suspendFn) {
                if (suspendFn(h) == 0) { ++suspCount; suspended.insert(pid); }
                else ok = false;
            }
        }
        CloseHandle(h);
        if (ok) {
            ++okCount;
            if (sampleShown < 10) {
                if (sampleShown) sample << "、";
                sample << stem;
                ++sampleShown;
            }
        } else {
            ++failCount;
        }
    }

    r.suppressed = okCount;
    r.suspended = suspCount;
    r.failed += failCount;
    r.skipped += skipCount;

    BruteStep st;
    st.id = "suppress";
    st.target = r.mode == "suspend" ? "非游戏进程（挂起）" : "非游戏进程（压制）";
    st.ok = okCount > 0;
    st.skipped = false;
    st.after = std::to_string(okCount) + " 个";
    st.detail = "游戏 " + std::to_string(r.gameCount) + " 个 · 跳过关键进程 " +
                std::to_string(skipCount) + " 个 · 失败 " + std::to_string(failCount) +
                " 个" + (sampleShown ? (" · 含 " + sample.str()) : "");
    r.steps.push_back(st);

    std::ostringstream sum;
    sum << (r.mode == "suspend" ? "深度压制" : "压制") << " " << okCount << " 个非游戏进程";
    if (r.mode == "suspend") sum << "（挂起 " << suspCount << " 个）";
    sum << " · 游戏 " << r.gameCount << " 个 · 失败 " << failCount << " 个";
    if (!r.elevated) sum << " · 非管理员，部分进程无权限";
    r.summary = sum.str();

    if (!dryRun) {
        saveSuspendedPids(suspended);
        bruteWriteStatus(r, bruteStatusPath());
    }
    return r;
}

// ------------------------------------------------------------ 状态文件

bool bruteWriteStatus(const BruteReport& r, const std::string& path) {
    if (path.empty()) return false;
    SYSTEMTIME st;
    GetLocalTime(&st);
    char stamp[64];
    std::snprintf(stamp, sizeof(stamp), "%04d-%02d-%02d %02d:%02d:%02d",
                  static_cast<int>(st.wYear), static_cast<int>(st.wMonth), static_cast<int>(st.wDay),
                  static_cast<int>(st.wHour), static_cast<int>(st.wMinute), static_cast<int>(st.wSecond));
    std::ostringstream os;
    os << "version=1.1.0\n";
    os << "mode=" << r.mode << "\n";
    os << "enabled=" << (bruteEnabled() ? 1 : 0) << "\n";
    os << "round=" << r.round << "\n";
    os << "scanned=" << r.scanned << "\n";
    os << "games=" << r.gameCount << "\n";
    os << "suppressed=" << r.suppressed << "\n";
    os << "suspended=" << r.suspended << "\n";
    os << "failed=" << r.failed << "\n";
    os << "skipped=" << r.skipped << "\n";
    os << "elevated=" << (r.elevated ? 1 : 0) << "\n";
    os << "game_list=" << r.gameList << "\n";
    os << "summary=" << r.summary << "\n";
    os << "updated=" << stamp << "\n";
    return writeFileAtomic(path, os.str());
}

} // namespace xse
