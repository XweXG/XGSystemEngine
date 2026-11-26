#ifndef _WIN32_WINNT
#define _WIN32_WINNT 0x0601
#endif

#include "xse/preload.h"

#include <windows.h>
#include <chrono>
#include <set>
#include <string>
#include <vector>

namespace xse {

namespace {

const unsigned long long kFileCap = 128ull * 1024ull * 1024ull; // 主模块上限 128MB
const unsigned long long kDepCap = 32ull * 1024ull * 1024ull;   // 单个依赖上限 32MB
const int kMaxDepFiles = 200;
const DWORD kChunk = 4u * 1024u * 1024u;

std::wstring widen(const std::string& s) {
    if (s.empty()) return std::wstring();
    int len = MultiByteToWideChar(CP_UTF8, 0, s.c_str(), static_cast<int>(s.size()), nullptr, 0);
    if (len <= 0) return std::wstring();
    std::wstring w(static_cast<size_t>(len), L'\0');
    MultiByteToWideChar(CP_UTF8, 0, s.c_str(), static_cast<int>(s.size()), &w[0], len);
    return w;
}

std::string narrow(const std::wstring& w) {
    if (w.empty()) return std::string();
    int len = WideCharToMultiByte(CP_UTF8, 0, w.c_str(), static_cast<int>(w.size()), nullptr, 0, nullptr, nullptr);
    if (len <= 0) return std::string();
    std::string s(static_cast<size_t>(len), '\0');
    WideCharToMultiByte(CP_UTF8, 0, w.c_str(), static_cast<int>(w.size()), &s[0], len, nullptr, nullptr);
    return s;
}

struct MemoryRange {
    void* VirtualAddress;
    SIZE_T NumberOfBytes;
};

typedef BOOL(WINAPI* PrefetchVirtualMemoryFn)(HANDLE, ULONG_PTR, MemoryRange*, ULONG);

PrefetchVirtualMemoryFn resolvePrefetch() {
    static PrefetchVirtualMemoryFn fn = []() -> PrefetchVirtualMemoryFn {
        HMODULE k32 = GetModuleHandleW(L"kernel32.dll");
        if (!k32) return nullptr;
        return reinterpret_cast<PrefetchVirtualMemoryFn>(
            reinterpret_cast<void*>(GetProcAddress(k32, "PrefetchVirtualMemory")));
    }();
    return fn;
}

PreloadResult preloadOne(const std::wstring& path, unsigned long long cap) {
    PreloadResult r;
    auto t0 = std::chrono::steady_clock::now();

    HANDLE file = CreateFileW(path.c_str(), GENERIC_READ,
                              FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE,
                              nullptr, OPEN_EXISTING, FILE_FLAG_SEQUENTIAL_SCAN, nullptr);
    if (file == INVALID_HANDLE_VALUE) {
        r.message = "无法打开文件（可能不存在或无权限）";
        return r;
    }

    LARGE_INTEGER size = {};
    GetFileSizeEx(file, &size);
    unsigned long long total = static_cast<unsigned long long>(size.QuadPart);
    unsigned long long target = total < cap ? total : cap;
    if (target == 0) {
        CloseHandle(file);
        r.message = "文件为空";
        return r;
    }

    bool done = false;

    if (auto pvm = resolvePrefetch()) {
        HANDLE mapping = CreateFileMappingW(file, nullptr, PAGE_READONLY, 0, 0, nullptr);
        if (mapping) {
            void* view = MapViewOfFile(mapping, FILE_MAP_READ, 0, 0, static_cast<SIZE_T>(target));
            if (view) {
                MemoryRange range{view, static_cast<SIZE_T>(target)};
                if (pvm(GetCurrentProcess(), 1, &range, 0)) {
                    r.ok = true;
                    r.method = "PrefetchVirtualMemory";
                    r.bytes = target;
                    done = true;
                }
                UnmapViewOfFile(view);
            }
            CloseHandle(mapping);
        }
    }

    if (!done) {
        std::vector<BYTE> buf(kChunk);
        unsigned long long read = 0;
        while (read < target) {
            DWORD want = static_cast<DWORD>((target - read) < kChunk ? (target - read) : kChunk);
            DWORD got = 0;
            if (!ReadFile(file, buf.data(), want, &got, nullptr) || got == 0) break;
            read += got;
        }
        if (read > 0) {
            r.ok = true;
            r.method = "SequentialRead";
            r.bytes = read;
        } else {
            r.message = "读取失败";
        }
    }

    CloseHandle(file);

    auto t1 = std::chrono::steady_clock::now();
    r.ms = static_cast<unsigned>(std::chrono::duration_cast<std::chrono::milliseconds>(t1 - t0).count());
    return r;
}

// ---------- 极简 PE 解析：只取导入表里的 DLL 名 ----------

struct Section {
    DWORD va;
    DWORD rawSize;
    DWORD rawPtr;
};

DWORD rvaToOffset(const std::vector<Section>& secs, DWORD rva) {
    for (const auto& s : secs) {
        DWORD span = s.rawSize ? s.rawSize : 0;
        if (rva >= s.va && rva < s.va + span) return s.rawPtr + (rva - s.va);
    }
    return 0;
}

bool readAt(HANDLE f, DWORD offset, void* buf, DWORD bytes) {
    LARGE_INTEGER li;
    li.QuadPart = offset;
    if (!SetFilePointerEx(f, li, nullptr, FILE_BEGIN)) return false;
    DWORD got = 0;
    return ReadFile(f, buf, bytes, &got, nullptr) && got >= bytes;
}

bool collectImports(const std::wstring& path, std::vector<std::string>& names, bool* targetIs32) {
    HANDLE f = CreateFileW(path.c_str(), GENERIC_READ, FILE_SHARE_READ, nullptr,
                           OPEN_EXISTING, 0, nullptr);
    if (f == INVALID_HANDLE_VALUE) return false;

    bool ok = false;
    std::vector<BYTE> head(0x1000);
    do {
        if (!readAt(f, 0, head.data(), 0x40)) break;
        if (head[0] != 'M' || head[1] != 'Z') break;

        DWORD peOff = *reinterpret_cast<DWORD*>(head.data() + 0x3C);
        if (peOff == 0 || peOff > 0x1000) break;

        if (!readAt(f, peOff, head.data(), 0x200)) break;
        if (head[0] != 'P' || head[1] != 'E' || head[2] != 0 || head[3] != 0) break;

        WORD magic = *reinterpret_cast<WORD*>(head.data() + 4 + 20);
        bool is32 = (magic == 0x10b);
        if (targetIs32) *targetIs32 = is32;

        WORD numSections = *reinterpret_cast<WORD*>(head.data() + 4 + 2);
        WORD optSize = *reinterpret_cast<WORD*>(head.data() + 4 + 16);
        DWORD ddOff = 4 + 20 + (is32 ? 96 : 112);
        DWORD importRva = *reinterpret_cast<DWORD*>(head.data() + ddOff + 8);
        DWORD importSize = *reinterpret_cast<DWORD*>(head.data() + ddOff + 12);
        if (importRva == 0) break;

        DWORD secOff = peOff + 4 + 20 + optSize;
        std::vector<Section> secs;
        std::vector<BYTE> secBuf(40 * numSections);
        if (!readAt(f, secOff, secBuf.data(), 40 * numSections)) break;
        for (WORD i = 0; i < numSections; ++i) {
            BYTE* p = secBuf.data() + 40 * i;
            Section s;
            s.rawSize = *reinterpret_cast<DWORD*>(p + 16);
            s.rawPtr = *reinterpret_cast<DWORD*>(p + 20);
            s.va = *reinterpret_cast<DWORD*>(p + 12);
            secs.push_back(s);
        }

        DWORD descOff = rvaToOffset(secs, importRva);
        if (descOff == 0) break;

        int guard = 0;
        while (guard++ < 256) {
            BYTE desc[20];
            if (!readAt(f, descOff, desc, 20)) break;
            DWORD nameRva = *reinterpret_cast<DWORD*>(desc + 12);
            if (nameRva == 0) break;

            DWORD nameOff = rvaToOffset(secs, nameRva);
            if (nameOff) {
                char nm[260] = {};
                if (readAt(f, nameOff, nm, 256)) {
                    std::string s(nm);
                    if (!s.empty() && s.compare(0, 8, "api-ms-w") != 0 &&
                        s.compare(0, 7, "ext-ms-") != 0) {
                        names.push_back(s);
                    }
                }
            }
            descOff += 20;
        }
        ok = true;
        (void)importSize;
    } while (false);

    CloseHandle(f);
    return ok;
}

std::vector<std::wstring> searchDirsFor(const std::wstring& exePath, bool targetIs32) {
    std::vector<std::wstring> dirs;
    size_t slash = exePath.find_last_of(L"\\/");
    if (slash != std::wstring::npos) dirs.push_back(exePath.substr(0, slash + 1));

    WCHAR sys[MAX_PATH] = {};
    GetSystemDirectoryW(sys, MAX_PATH);
    dirs.push_back(std::wstring(sys) + L"\\");

    if (targetIs32) {
        // 32 位目标：优先 SysWOW64（x64 系统上 32 位依赖在此）
        WCHAR wow[MAX_PATH] = {};
        GetWindowsDirectoryW(wow, MAX_PATH);
        std::wstring wowPath = std::wstring(wow) + L"\\SysWOW64\\";
        dirs.insert(dirs.begin() + 1, wowPath);
    }

    DWORD len = GetEnvironmentVariableW(L"PATH", nullptr, 0);
    if (len > 0) {
        std::wstring pathVal(len, L'\0');
        GetEnvironmentVariableW(L"PATH", &pathVal[0], len);
        size_t start = 0;
        while (start < pathVal.size()) {
            size_t semi = pathVal.find(L';', start);
            std::wstring item = pathVal.substr(start, semi == std::wstring::npos ? std::wstring::npos : semi - start);
            if (!item.empty()) {
                if (item.back() != L'\\') item += L'\\';
                dirs.push_back(item);
            }
            if (semi == std::wstring::npos) break;
            start = semi + 1;
        }
    }
    return dirs;
}

std::wstring resolveDep(const std::string& name, const std::vector<std::wstring>& dirs) {
    std::wstring dep = widen(name);
    if (dep.find_first_of(L"\\/") != std::wstring::npos) {
        return GetFileAttributesW(dep.c_str()) != INVALID_FILE_ATTRIBUTES ? dep : std::wstring();
    }
    for (const auto& d : dirs) {
        std::wstring full = d + dep;
        if (GetFileAttributesW(full.c_str()) != INVALID_FILE_ATTRIBUTES) return full;
    }
    return std::wstring();
}

// ---------- 启动计时 ----------

bool enablePrivilege(const wchar_t* name) {
    HANDLE token = nullptr;
    if (!OpenProcessToken(GetCurrentProcess(), TOKEN_ADJUST_PRIVILEGES | TOKEN_QUERY, &token)) return false;
    LUID luid = {};
    bool ok = false;
    if (LookupPrivilegeValueW(nullptr, name, &luid)) {
        TOKEN_PRIVILEGES tp = {};
        tp.PrivilegeCount = 1;
        tp.Privileges[0].Luid = luid;
        tp.Privileges[0].Attributes = SE_PRIVILEGE_ENABLED;
        ok = AdjustTokenPrivileges(token, FALSE, &tp, sizeof(tp), nullptr, nullptr) &&
             GetLastError() == ERROR_SUCCESS;
    }
    CloseHandle(token);
    return ok;
}

bool purgeStandbyList() {
    typedef LONG(WINAPI * NtSetSystemInformationFn)(UINT, PVOID, ULONG);
    static NtSetSystemInformationFn fn = []() -> NtSetSystemInformationFn {
        HMODULE ntdll = GetModuleHandleW(L"ntdll.dll");
        if (!ntdll) return nullptr;
        return reinterpret_cast<NtSetSystemInformationFn>(
            reinterpret_cast<void*>(GetProcAddress(ntdll, "NtSetSystemInformation")));
    }();
    if (!fn) return false;

    // SeProfileSingleProcessPrivilege 是清空 standby 的必要权限
    enablePrivilege(L"SeProfileSingleProcessPrivilege");

    const UINT SystemMemoryListInformation = 0x50;
    ULONG purgeCmd = 4;
    LONG rc = fn(SystemMemoryListInformation, &purgeCmd, sizeof(purgeCmd));
    return rc == 0;
}

} // namespace

PreloadResult preloadFile(const std::string& utf8Path) {
    std::wstring path = widen(utf8Path);
    if (path.empty()) {
        PreloadResult r;
        r.message = "路径无效";
        return r;
    }
    return preloadOne(path, kFileCap);
}

PreloadResult preloadDataFile(const std::string& utf8Path, unsigned capMB) {
    std::wstring path = widen(utf8Path);
    PreloadResult r;
    if (path.empty()) { r.message = "路径无效"; return r; }
    if (capMB == 0) capMB = 512;
    return preloadOne(path, static_cast<unsigned long long>(capMB) * 1024ull * 1024ull);
}

PreloadResult preloadWithDeps(const std::string& utf8Path, int depth) {
    std::wstring mainPath = widen(utf8Path);
    PreloadResult total;
    if (mainPath.empty()) {
        total.message = "路径无效";
        return total;
    }

    auto t0 = std::chrono::steady_clock::now();

    PreloadResult main = preloadOne(mainPath, kFileCap);
    if (!main.ok) {
        total.message = main.message;
        return total;
    }
    total.ok = true;
    total.method = main.method;
    total.bytes = main.bytes;
    total.files = 1;

    bool is32 = false;
    std::vector<std::string> imports;
    if (!collectImports(mainPath, imports, &is32)) {
        total.message = "主模块已预热，但导入表解析失败（可能被加壳）";
        total.ms = static_cast<unsigned>(
            std::chrono::duration_cast<std::chrono::milliseconds>(
                std::chrono::steady_clock::now() - t0).count());
        return total;
    }

    total.depsFound = static_cast<int>(imports.size());
    std::vector<std::wstring> dirs = searchDirsFor(mainPath, is32);

    std::vector<std::pair<std::wstring, int>> frontier; // 路径 + 剩余深度
    for (const auto& name : imports) {
        std::wstring dep = resolveDep(name, dirs);
        if (!dep.empty()) frontier.push_back(std::make_pair(dep, depth - 1));
    }

    std::set<std::wstring> visited;
    int guard = 0;

    while (!frontier.empty() && guard++ < kMaxDepFiles) {
        std::pair<std::wstring, int> cur = frontier.back();
        frontier.pop_back();

        if (!visited.insert(cur.first).second) continue;

        PreloadResult dep = preloadOne(cur.first, kDepCap);
        if (dep.ok) {
            total.bytes += dep.bytes;
            total.files++;
        }

        if (cur.second > 0) {
            std::vector<std::string> sub;
            bool sub32 = false;
            if (collectImports(cur.first, sub, &sub32)) {
                std::vector<std::wstring> subDirs = searchDirsFor(cur.first, sub32);
                for (const auto& s : sub) {
                    std::wstring p = resolveDep(s, subDirs);
                    if (!p.empty()) frontier.push_back(std::make_pair(p, cur.second - 1));
                }
            }
        }
    }

    auto t1 = std::chrono::steady_clock::now();
    total.ms = static_cast<unsigned>(std::chrono::duration_cast<std::chrono::milliseconds>(t1 - t0).count());
    return total;
}

struct WindowSnapshot {
    std::vector<HWND> before;
    bool foundNew;
};

BOOL CALLBACK enumSnapProc(HWND hwnd, LPARAM lparam) {
    WindowSnapshot* s = reinterpret_cast<WindowSnapshot*>(lparam);
    if (IsWindowVisible(hwnd) && GetWindow(hwnd, GW_OWNER) == nullptr) {
        s->before.push_back(hwnd);
    }
    return TRUE;
}

BOOL CALLBACK enumNewProc(HWND hwnd, LPARAM lparam) {
    WindowSnapshot* s = reinterpret_cast<WindowSnapshot*>(lparam);
    if (!IsWindowVisible(hwnd) || GetWindow(hwnd, GW_OWNER) != nullptr) return TRUE;

    WCHAR title[256] = {};
    GetWindowTextW(hwnd, title, 255);
    if (title[0] == 0) return TRUE; // 无标题的辅助窗口不算启动完成

    for (size_t i = 0; i < s->before.size(); ++i) {
        if (s->before[i] == hwnd) return TRUE;
    }
    s->foundNew = true;
    return FALSE;
}

void snapshotWindows(WindowSnapshot* s) {
    s->before.clear();
    s->foundNew = false;
    EnumWindows(enumSnapProc, reinterpret_cast<LPARAM>(s));
}

bool hasNewWindow(WindowSnapshot* s) {
    s->foundNew = false;
    EnumWindows(enumNewProc, reinterpret_cast<LPARAM>(s));
    return s->foundNew;
}

LaunchResult measureLaunch(const std::string& utf8Path, bool preloadFirst,
                           bool purgeStandby, unsigned timeoutMs) {
    LaunchResult r;
    std::wstring path = widen(utf8Path);
    if (path.empty()) {
        r.message = "路径无效";
        return r;
    }

    if (GetFileAttributesW(path.c_str()) == INVALID_FILE_ATTRIBUTES) {
        r.message = "文件不存在";
        return r;
    }

    if (purgeStandby) r.purged = purgeStandbyList();

    if (preloadFirst) {
        PreloadResult pre = preloadWithDeps(utf8Path, 1);
        if (!pre.ok) {
            r.message = "预热失败：" + pre.message;
            return r;
        }
    }

    if (timeoutMs == 0) timeoutMs = 15000;

    WindowSnapshot snap;
    snapshotWindows(&snap);

    STARTUPINFOW si = {};
    si.cb = sizeof(si);
    PROCESS_INFORMATION pi = {};

    auto t0 = std::chrono::steady_clock::now();
    if (!CreateProcessW(path.c_str(), nullptr, nullptr, nullptr, FALSE,
                        CREATE_NEW_PROCESS_GROUP, nullptr, nullptr, &si, &pi)) {
        r.message = "无法启动进程（错误码 " + std::to_string(GetLastError()) + "）";
        return r;
    }

    bool ready = false;
    DWORD startTick = GetTickCount();
    while (GetTickCount() - startTick < timeoutMs) {
        if (hasNewWindow(&snap)) { ready = true; break; }
        Sleep(10);
    }

    auto t1 = std::chrono::steady_clock::now();
    r.ms = static_cast<unsigned>(std::chrono::duration_cast<std::chrono::milliseconds>(t1 - t0).count());
    r.ok = ready;
    if (!ready) {
        r.message = "等待窗口出现超时，该程序可能不是 GUI 应用或启动期间弹出了其他进程";
    }

    TerminateProcess(pi.hProcess, 0);
    CloseHandle(pi.hThread);
    CloseHandle(pi.hProcess);
    return r;
}

} // namespace xse
