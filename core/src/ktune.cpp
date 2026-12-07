#ifndef _WIN32_WINNT
#define _WIN32_WINNT 0x0601
#endif

#include "xse/turbo3.h"

#include <windows.h>
#include <powrprof.h>

#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <map>
#include <sstream>
#include <string>
#include <vector>

namespace xse {

namespace {

// ------------------------------------------------------------ 定义表

enum class Kind { RegDword, RegSz, Power };

struct StepDef {
    std::string id;
    std::string label;        // 人话名字
    Kind kind = Kind::RegDword;
    HKEY root = HKEY_LOCAL_MACHINE;
    const wchar_t* path = nullptr;
    const wchar_t* name = nullptr;
    const wchar_t* szValue = nullptr;
    DWORD dwordValue = 0;
    // 同一设置项在不同档位取不同值（避免一个 setting 拆成两条互相覆盖）
    DWORD lv2Value = 0;
    DWORD lv3Value = 0;
    bool hasLv2 = false;
    bool hasLv3 = false;
    GUID subgroup = {};
    GUID setting = {};
    bool reboot = false;
    int minLevel = 1;         // 从哪一档起启用

    DWORD valueFor(int level) const {
        if (level >= 3 && hasLv3) return lv3Value;
        if (level >= 2 && hasLv2) return lv2Value;
        return dwordValue;
    }
};

// GUID 常量
const GUID kSubProcessor = {0x54533251, 0x82be, 0x4824, {0x96, 0xc1, 0x47, 0xb6, 0x0b, 0x74, 0x0d, 0x00}};
const GUID kPerfBoostMode = {0xbe337238, 0x0d82, 0x4146, {0xa9, 0x60, 0x4f, 0x37, 0x49, 0xd4, 0x70, 0xc7}};
const GUID kProcThrottleMin = {0x893dee76, 0xe2af, 0x4c7f, {0x83, 0xe5, 0x8f, 0xdc, 0xb2, 0xba, 0xb9, 0xa1}};
const GUID kProcThrottleMax = {0xbc5038f7, 0x23e0, 0x4960, {0x96, 0xda, 0x33, 0xab, 0xaf, 0x59, 0x35, 0xec}};
const GUID kCpMinCores = {0x0cc5b647, 0xc1df, 0x4637, {0x89, 0x1a, 0xde, 0xc3, 0x5c, 0x31, 0x85, 0x83}};
const GUID kCpMaxCores = {0xea062031, 0x0e34, 0x4ff1, {0x9b, 0x6d, 0xeb, 0x10, 0x59, 0x33, 0x40, 0x28}};
const GUID kSysCoolPol = {0x94d3a615, 0xa899, 0x4ac5, {0xae, 0x2b, 0xe4, 0xd8, 0xf6, 0x34, 0x36, 0x7f}};

const wchar_t* kMmPath = L"SOFTWARE\\Microsoft\\Windows NT\\CurrentVersion\\Multimedia\\SystemProfile";
const wchar_t* kGamesPath = L"SOFTWARE\\Microsoft\\Windows NT\\CurrentVersion\\Multimedia\\SystemProfile\\Tasks\\Games";
const wchar_t* kPriorityPath = L"SYSTEM\\CurrentControlSet\\Control\\PriorityControl";

std::vector<StepDef> buildStepTable() {
    std::vector<StepDef> t;

    auto reg = [&](const char* id, const char* label, const wchar_t* path, const wchar_t* name,
                   DWORD val, int minLevel, bool reboot) {
        StepDef d;
        d.id = id;
        d.label = label;
        d.kind = Kind::RegDword;
        d.root = HKEY_LOCAL_MACHINE;
        d.path = path;
        d.name = name;
        d.dwordValue = val;
        d.minLevel = minLevel;
        d.reboot = reboot;
        t.push_back(d);
    };

    auto regSz = [&](const char* id, const char* label, const wchar_t* path, const wchar_t* name,
                     const wchar_t* val, int minLevel) {
        StepDef d;
        d.id = id;
        d.label = label;
        d.kind = Kind::RegSz;
        d.root = HKEY_LOCAL_MACHINE;
        d.path = path;
        d.name = name;
        d.szValue = val;
        d.minLevel = minLevel;
        t.push_back(d);
    };

    auto pwr = [&](const char* id, const char* label, const GUID& sub, const GUID& set,
                   DWORD val, int minLevel) {
        StepDef d;
        d.id = id;
        d.label = label;
        d.kind = Kind::Power;
        d.subgroup = sub;
        d.setting = set;
        d.dwordValue = val;
        d.minLevel = minLevel;
        t.push_back(d);
    };

    // 同一 setting 按档位取值：游戏档一个值，极限档另一个值
    auto pwrLv = [&](const char* id, const char* label, const GUID& sub, const GUID& set,
                     int minLevel, DWORD lv2, DWORD lv3) {
        StepDef d;
        d.id = id;
        d.label = label;
        d.kind = Kind::Power;
        d.subgroup = sub;
        d.setting = set;
        d.minLevel = minLevel;
        d.hasLv2 = true;
        d.lv2Value = lv2;
        d.hasLv3 = true;
        d.lv3Value = lv3;
        t.push_back(d);
    };

    // 调度：前台时间片与优先级分离（38 = Windows 客户端默认，40 = 前台更强）
    reg("prio_sep_game", "前台时间片优先", kPriorityPath, L"Win32PrioritySeparation", 38, 2, false);
    // 多媒体调度类：Games 任务拿到高优先级与高 GPU 优先级
    reg("games_gpu", "游戏任务 GPU 优先级", kGamesPath, L"GPU Priority", 8, 1, false);
    reg("games_prio", "游戏任务 CPU 优先级", kGamesPath, L"Priority", 6, 1, false);
    regSz("games_cat", "游戏任务调度类别", kGamesPath, L"Scheduling Category", L"High", 1);
    regSz("games_sfio", "游戏任务 I/O 优先级", kGamesPath, L"SFIO Priority", L"High", 1);
    // 系统响应：0 = 不给后台预留，前台拿满
    reg("sys_resp", "系统响应优先前台", kMmPath, L"SystemResponsiveness", 0, 2, false);
    // 网络节流关闭（大文件/联机时减少 TCP 限速）
    reg("net_throttle", "关闭网络节流", kMmPath, L"NetworkThrottlingIndex", 0xFFFFFFFF, 2, true);

    // 电源：处理器最小/最大状态、性能提升模式、核心停放、散热策略
    // 最小状态按档位取值（50 / 100），性能提升模式同理（1 开启 / 2 激进）
    pwrLv("pwr_min", "处理器最低状态", kSubProcessor, kProcThrottleMin, 2, 50, 100);
    pwr("pwr_max", "处理器最高状态 100%", kSubProcessor, kProcThrottleMax, 100, 3);
    pwrLv("perf_boost", "性能提升模式", kSubProcessor, kPerfBoostMode, 2, 1, 2);
    pwr("park_off_min", "核心停放：最少 100%", kSubProcessor, kCpMinCores, 100, 2);
    pwr("park_off_max", "核心停放：最多 100%", kSubProcessor, kCpMaxCores, 100, 2);
    pwr("cool_active", "散热策略：主动", kSubProcessor, kSysCoolPol, 0, 3);

    return t;
}

// ------------------------------------------------------------ 读写原语

// 宽转窄（这些值都是 ASCII：High / 数字），非 ASCII 记 '?'
std::string wtoa(const std::wstring& w) {
    std::string s;
    s.reserve(w.size());
    for (wchar_t c : w) s.push_back(c < 128 ? static_cast<char>(c) : '?');
    return s;
}

std::wstring atow(const std::string& a) {
    std::wstring w;
    w.reserve(a.size());
    for (char c : a) w.push_back(static_cast<wchar_t>(c));
    return w;
}

std::string snapshotPath() {
    wchar_t buf[512];
    std::string base;
    DWORD n = GetEnvironmentVariableW(L"LOCALAPPDATA", buf, 512);
    if (n > 0 && n < 512) base = wtoa(std::wstring(buf));
    if (base.empty()) base = ".";
    std::string dir = base + "\\XGSystemEngine";
    CreateDirectoryA(dir.c_str(), nullptr);
    return dir + "\\ktune-snapshot.tsv";
}

bool readRegDword(const StepDef& d, DWORD& out, bool& exists) {
    exists = false;
    HKEY k = nullptr;
    if (RegOpenKeyExW(d.root, d.path, 0, KEY_READ | KEY_WOW64_64KEY, &k) != ERROR_SUCCESS)
        return false;
    DWORD type = 0, len = sizeof(DWORD), val = 0;
    LONG rc = RegQueryValueExW(k, d.name, nullptr, &type, reinterpret_cast<LPBYTE>(&val), &len);
    RegCloseKey(k);
    if (rc == ERROR_SUCCESS && type == REG_DWORD && len >= 4) {
        out = val;
        exists = true;
        return true;
    }
    if (rc == ERROR_FILE_NOT_FOUND) return true;  // 值不存在，不是读取失败
    return false;
}

bool readRegSz(const StepDef& d, std::string& out, bool& exists) {
    exists = false;
    HKEY k = nullptr;
    if (RegOpenKeyExW(d.root, d.path, 0, KEY_READ | KEY_WOW64_64KEY, &k) != ERROR_SUCCESS)
        return false;
    wchar_t buf[512];
    DWORD type = 0, len = sizeof(buf);
    LONG rc = RegQueryValueExW(k, d.name, nullptr, &type, reinterpret_cast<LPBYTE>(buf), &len);
    RegCloseKey(k);
    if (rc == ERROR_SUCCESS && (type == REG_SZ || type == REG_EXPAND_SZ)) {
        std::wstring w(buf);
        out = wtoa(w);
        exists = true;
        return true;
    }
    if (rc == ERROR_FILE_NOT_FOUND) return true;
    return false;
}

bool writeRegDword(const StepDef& d, DWORD val, std::string& err) {
    HKEY k = nullptr;
    LONG rc = RegCreateKeyExW(d.root, d.path, 0, nullptr, 0, KEY_SET_VALUE | KEY_WOW64_64KEY,
                              nullptr, &k, nullptr);
    if (rc != ERROR_SUCCESS) {
        err = "无法打开/创建注册表键：" + std::to_string(rc);
        return false;
    }
    rc = RegSetValueExW(k, d.name, 0, REG_DWORD, reinterpret_cast<const BYTE*>(&val), sizeof(val));
    RegCloseKey(k);
    if (rc != ERROR_SUCCESS) {
        err = "写入注册表失败：" + std::to_string(rc);
        return false;
    }
    return true;
}

bool writeRegSz(const StepDef& d, const std::wstring& val, std::string& err) {
    HKEY k = nullptr;
    LONG rc = RegCreateKeyExW(d.root, d.path, 0, nullptr, 0, KEY_SET_VALUE | KEY_WOW64_64KEY,
                              nullptr, &k, nullptr);
    if (rc != ERROR_SUCCESS) {
        err = "无法打开/创建注册表键：" + std::to_string(rc);
        return false;
    }
    rc = RegSetValueExW(k, d.name, 0, REG_SZ, reinterpret_cast<const BYTE*>(val.c_str()),
                        static_cast<DWORD>((val.size() + 1) * sizeof(wchar_t)));
    RegCloseKey(k);
    if (rc != ERROR_SUCCESS) {
        err = "写入注册表失败：" + std::to_string(rc);
        return false;
    }
    return true;
}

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

bool readPower(const StepDef& d, DWORD& out, bool& exists) {
    exists = false;
    GUID scheme{};
    std::string err;
    if (!activeScheme(scheme, err)) return false;
    DWORD val = 0;
    DWORD rc = PowerReadACValueIndex(nullptr, &scheme, &d.subgroup, &d.setting, &val);
    if (rc == ERROR_SUCCESS) {
        out = val;
        exists = true;
        return true;
    }
    if (rc == ERROR_FILE_NOT_FOUND) return true;
    return false;
}

bool writePower(const StepDef& d, DWORD val, std::string& err) {
    GUID scheme{};
    if (!activeScheme(scheme, err)) return false;
    DWORD rc = PowerWriteACValueIndex(nullptr, &scheme, &d.subgroup, &d.setting, val);
    if (rc != ERROR_SUCCESS) {
        if (rc == ERROR_FILE_NOT_FOUND)
            err = "该电源方案没暴露这项设置（Windows 默认隐藏），已跳过";
        else if (rc == ERROR_ACCESS_DENIED)
            err = "写入电源设置被拒绝（需要管理员权限）";
        else
            err = "写入电源设置失败：" + std::to_string(rc);
        return false;
    }
    // 重新激活同一方案，让部分设置立即生效
    PowerSetActiveScheme(nullptr, &scheme);
    return true;
}

// 该电源方案是否真的暴露了这项设置（不暴露就不写，也不计失败）
bool powerSettingExposed(const StepDef& d) {
    GUID scheme{};
    std::string err;
    if (!activeScheme(scheme, err)) return false;
    DWORD v = 0;
    DWORD rc = PowerReadACValueIndex(nullptr, &scheme, &d.subgroup, &d.setting, &v);
    return rc == ERROR_SUCCESS || rc == ERROR_ACCESS_DENIED;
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

// ------------------------------------------------------------ 快照

struct SnapEntry {
    std::string id;
    std::string kind;
    std::string before;
};

std::vector<SnapEntry> loadSnapshot() {
    std::vector<SnapEntry> out;
    std::ifstream in(snapshotPath().c_str(), std::ios::binary);
    if (!in) return out;
    std::string line;
    while (std::getline(in, line)) {
        if (line.empty() || line[0] == '#') continue;
        size_t p1 = line.find('|');
        size_t p2 = line.find('|', p1 + 1);
        if (p1 == std::string::npos || p2 == std::string::npos) continue;
        SnapEntry e;
        e.id = line.substr(0, p1);
        e.kind = line.substr(p1 + 1, p2 - p1 - 1);
        e.before = line.substr(p2 + 1);
        out.push_back(e);
    }
    return out;
}

bool saveSnapshot(const std::vector<SnapEntry>& entries) {
    std::ofstream out(snapshotPath().c_str(), std::ios::binary | std::ios::trunc);
    if (!out) return false;
    out << "# XSE ktune snapshot v1\n";
    for (auto& e : entries) out << e.id << "|" << e.kind << "|" << e.before << "\n";
    return true;
}

std::string toStr(DWORD v) { return std::to_string(v); }

DWORD fromStr(const std::string& s) {
    if (s.empty()) return 0;
    return static_cast<DWORD>(std::strtoul(s.c_str(), nullptr, 10));
}

} // namespace

std::string tuneSnapshotPath() { return snapshotPath(); }

bool hasTuneSnapshot() { return !loadSnapshot().empty(); }

TuneReport queryKernelTune() {
    TuneReport rep;
    rep.level = 1;
    rep.profile = "现状";
    rep.elevated = isElevatedNow();
    std::vector<StepDef> table = buildStepTable();
    for (auto& d : table) {
        TuneStep s;
        s.id = d.id;
        s.target = d.kind == Kind::Power ? "电源设置" : "注册表";
        bool exists = false;
        std::string err;
        if (d.kind == Kind::RegDword) {
            DWORD v = 0;
            if (readRegDword(d, v, exists)) s.before = exists ? toStr(v) : "未设置";
        } else if (d.kind == Kind::RegSz) {
            std::string v;
            readRegSz(d, v, exists);
            s.before = exists ? v : "未设置";
        } else {
            DWORD v = 0;
            readPower(d, v, exists);
            s.before = exists ? toStr(v) : "未设置";
        }
        s.skipped = true;
        rep.steps.push_back(s);
    }
    rep.total = static_cast<int>(rep.steps.size());
    rep.summary = "只读检查：不修改任何设置";
    return rep;
}

TuneReport applyKernelTune(int level, bool dryRun) {
    TuneReport rep;
    rep.level = level;
    rep.elevated = isElevatedNow();
    rep.profile = level <= 1 ? "日常" : (level == 2 ? "游戏" : "极限");

    std::vector<StepDef> table = buildStepTable();
    std::vector<SnapEntry> snap = loadSnapshot();
    std::map<std::string, std::string> snapMap;
    for (auto& e : snap) snapMap[e.id] = e.before;

    if (!rep.elevated && !dryRun) {
        rep.summary = "需要管理员权限：请右键“以管理员身份运行”后再执行";
        for (auto& d : table) {
            TuneStep s;
            s.id = d.id;
            s.target = d.kind == Kind::Power ? "电源设置" : "注册表";
            s.detail = "未提权，跳过";
            s.ok = false;
            rep.steps.push_back(s);
            ++rep.failed;
        }
        rep.total = static_cast<int>(rep.steps.size());
        return rep;
    }

    std::vector<SnapEntry> newSnap = snap;

    for (auto& d : table) {
        if (d.minLevel > level) continue;
        TuneStep s;
        s.id = d.id;
        s.target = d.kind == Kind::Power ? "电源设置" : "注册表";
        s.reboot = d.reboot;
        s.after = d.kind == Kind::RegSz
                      ? wtoa(std::wstring(d.szValue))
                      : toStr(d.valueFor(level));

        bool exists = false;
        std::string before;
        if (d.kind == Kind::RegDword) {
            DWORD v = 0;
            readRegDword(d, v, exists);
            before = exists ? toStr(v) : "未设置";
        } else if (d.kind == Kind::RegSz) {
            std::string v;
            readRegSz(d, v, exists);
            before = exists ? v : "未设置";
        } else {
            DWORD v = 0;
            readPower(d, v, exists);
            before = exists ? toStr(v) : "未设置";
        }
        s.before = before;

        // 电源方案没暴露的设置项：直接标为跳过，不写、不计失败
        if (d.kind == Kind::Power && !powerSettingExposed(d)) {
            s.ok = true;
            s.skipped = true;
            s.after = "未写入";
            s.detail = "该电源方案未暴露此项（Windows 默认隐藏），已跳过";
            ++rep.skipped;
            rep.steps.push_back(s);
            continue;
        }

        bool same = exists && before == s.after;
        if (same) {
            s.ok = true;
            s.skipped = true;
            s.detail = "已是目标值";
            ++rep.skipped;
            rep.steps.push_back(s);
            continue;
        }

        if (dryRun) {
            s.ok = true;
            s.detail = "预演（未写入）";
            ++rep.applied;
            rep.steps.push_back(s);
            continue;
        }

        // 记快照（同一项只记第一次的原值，避免回滚到中间态）
        if (snapMap.find(d.id) == snapMap.end()) {
            SnapEntry e;
            e.id = d.id;
            e.kind = d.kind == Kind::RegSz ? "sz" : (d.kind == Kind::Power ? "power" : "dword");
            e.before = before;
            newSnap.push_back(e);
            snapMap[d.id] = before;
        }

        std::string err;
        bool ok = false;
        if (d.kind == Kind::RegDword) {
            ok = writeRegDword(d, d.dwordValue, err);
        } else if (d.kind == Kind::RegSz) {
            ok = writeRegSz(d, std::wstring(d.szValue), err);
        } else {
            ok = writePower(d, d.valueFor(level), err);
        }

        // 回读校验
        if (ok) {
            bool ex2 = false;
            std::string got;
            if (d.kind == Kind::RegDword) {
                DWORD v = 0;
                readRegDword(d, v, ex2);
                got = ex2 ? toStr(v) : "未设置";
            } else if (d.kind == Kind::RegSz) {
                std::string v;
                readRegSz(d, v, ex2);
                got = ex2 ? v : "未设置";
            } else {
                DWORD v = 0;
                readPower(d, v, ex2);
                got = ex2 ? toStr(v) : "未设置";
            }
            if (got != s.after) {
                err = "写入后回读不一致（读到 " + got + "），已按原值回滚";
                if (d.kind == Kind::RegDword && exists) {
                    writeRegDword(d, fromStr(before), err);
                } else if (d.kind == Kind::Power && exists) {
                    writePower(d, fromStr(before), err);
                }
                ok = false;
            }
        }

        s.ok = ok;
        if (ok) {
            ++rep.applied;
            s.detail = "已写入并回读确认";
            if (d.reboot) ++rep.reboot;
        } else {
            ++rep.failed;
            s.detail = err;
        }
        rep.steps.push_back(s);
    }

    rep.total = static_cast<int>(rep.steps.size());
    if (!dryRun && !newSnap.empty()) saveSnapshot(newSnap);

    char buf[256];
    std::snprintf(buf, sizeof(buf), "%s档：生效 %d 项 / 已是目标 %d 项 / 失败 %d 项%s",
                  rep.profile.c_str(), rep.applied, rep.skipped, rep.failed,
                  rep.reboot > 0 ? "（部分需重启生效）" : "");
    rep.summary = buf;
    return rep;
}

TuneReport revertKernelTune() {
    TuneReport rep;
    rep.profile = "回滚";
    rep.elevated = isElevatedNow();
    std::vector<SnapEntry> snap = loadSnapshot();
    if (snap.empty()) {
        rep.summary = "没有可回滚的快照：当前系统未被 XSE 修改过";
        return rep;
    }
    if (!rep.elevated) {
        rep.summary = "需要管理员权限才能回滚";
        return rep;
    }

    std::vector<StepDef> table = buildStepTable();
    std::map<std::string, StepDef> byId;
    for (auto& d : table) byId[d.id] = d;

    for (auto& e : snap) {
        auto it = byId.find(e.id);
        if (it == byId.end()) continue;
        const StepDef& d = it->second;
        TuneStep s;
        s.id = d.id;
        s.target = d.kind == Kind::Power ? "电源设置" : "注册表";
        s.before = e.before;
        s.after = e.before;
        std::string err;
        bool ok = false;
        if (e.before == "未设置") {
            s.detail = "原值为不存在，保留当前值（不删除注册表项）";
            s.ok = true;
            s.skipped = true;
            rep.steps.push_back(s);
            ++rep.skipped;
            continue;
        }
        if (d.kind == Kind::RegDword) {
            ok = writeRegDword(d, fromStr(e.before), err);
        } else if (d.kind == Kind::RegSz) {
            ok = writeRegSz(d, atow(e.before), err);
        } else {
            ok = writePower(d, fromStr(e.before), err);
        }
        s.ok = ok;
        s.detail = ok ? "已恢复原值" : err;
        if (ok) ++rep.applied; else ++rep.failed;
        rep.steps.push_back(s);
    }

    rep.total = static_cast<int>(rep.steps.size());
    if (rep.failed == 0) {
        // 回滚成功后清空快照，避免重复回滚
        std::ofstream out(snapshotPath().c_str(), std::ios::binary | std::ios::trunc);
        out << "# XSE ktune snapshot v1\n";
    }
    rep.summary = "回滚完成：" + std::to_string(rep.applied) + " 项恢复，" +
                  std::to_string(rep.failed) + " 项失败";
    return rep;
}

} // namespace xse
