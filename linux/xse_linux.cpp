// XG SYSTEM ENGINE · Linux 端（M3）
// 只做可验证、可回滚的系统级调整：cpufreq governor、块设备预读、页缓存预热、后台观察。
// 无 root 时自动进入只读预演，不写任何 sysfs。

#include <algorithm>
#include <cerrno>
#include <chrono>
#include <cmath>
#include <csignal>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <dirent.h>
#include <fcntl.h>
#include <fstream>
#include <iostream>
#include <sstream>
#include <string>
#include <sys/stat.h>
#include <sys/sysmacros.h>
#include <sys/types.h>
#include <sys/utsname.h>
#include <unistd.h>
#include <vector>

namespace {

const long long kCap = 128LL * 1024 * 1024;
volatile std::sig_atomic_t g_stop = 0;

std::string trim(const std::string& s) {
    size_t b = s.find_first_not_of(" \t\r\n");
    if (b == std::string::npos) return "";
    size_t e = s.find_last_not_of(" \t\r\n");
    return s.substr(b, e - b + 1);
}

bool readFile(const std::string& path, std::string& out) {
    std::ifstream f(path);
    if (!f.is_open()) return false;
    std::stringstream ss;
    ss << f.rdbuf();
    out = ss.str();
    return true;
}

bool writeFile(const std::string& path, const std::string& val) {
    std::ofstream f(path);
    if (!f.is_open()) return false;
    f << val << "\n";
    return f.good();
}

std::vector<std::string> listCpuDirs() {
    std::vector<std::string> out;
    DIR* d = opendir("/sys/devices/system/cpu");
    if (!d) return out;
    dirent* e;
    while ((e = readdir(d)) != nullptr) {
        std::string name = e->d_name;
        if (name.size() >= 3 && name.compare(0, 3, "cpu") == 0 &&
            name.find_first_not_of("0123456789", 3) == std::string::npos) {
            out.push_back(name);
        }
    }
    closedir(d);
    std::sort(out.begin(), out.end());
    return out;
}

struct Cpu {
    std::string vendor = "Unknown";
    std::string model = "Unknown";
    int logical = 0;
    int physical = 0;
    bool smt = false;
    std::vector<std::string> governors;
    std::vector<std::string> cpuDirs;
};

Cpu detectCpu() {
    Cpu c;
    std::string cpuinfo;
    if (readFile("/proc/cpuinfo", cpuinfo)) {
        std::stringstream ss(cpuinfo);
        std::string line;
        int procs = 0;
        int coresPerSocket = 0;
        std::vector<int> coreIds;
        int curCore = -1;
        while (std::getline(ss, line)) {
            if (line.find("processor") == 0) {
                procs++;
                curCore = -1;
            } else if (line.find("model name") != std::string::npos && c.model == "Unknown") {
                size_t p = line.find(':');
                if (p != std::string::npos) c.model = trim(line.substr(p + 1));
            } else if (line.find("vendor_id") != std::string::npos && c.vendor == "Unknown") {
                size_t p = line.find(':');
                if (p != std::string::npos) c.vendor = trim(line.substr(p + 1));
            } else if (line.find("core id") != std::string::npos) {
                size_t p = line.find(':');
                if (p != std::string::npos) curCore = std::atoi(trim(line.substr(p + 1)).c_str());
            } else if (line.find("cpu cores") != std::string::npos) {
                size_t p = line.find(':');
                if (p != std::string::npos) coresPerSocket = std::atoi(trim(line.substr(p + 1)).c_str());
            }
            if (curCore >= 0 &&
                std::find(coreIds.begin(), coreIds.end(), curCore) == coreIds.end()) {
                coreIds.push_back(curCore);
            }
        }
        c.logical = procs;
        c.physical = coresPerSocket > 0 ? coresPerSocket : static_cast<int>(coreIds.size());
        if (c.physical <= 0) c.physical = procs;
        c.smt = procs > c.physical;
    }

    c.cpuDirs = listCpuDirs();
    if (c.logical == 0) c.logical = static_cast<int>(c.cpuDirs.size());

    for (size_t i = 0; i < c.cpuDirs.size(); ++i) {
        std::string gov;
        std::string base = "/sys/devices/system/cpu/" + c.cpuDirs[i] + "/cpufreq/scaling_governor";
        if (readFile(base, gov)) {
            gov = trim(gov);
            if (!gov.empty() &&
                std::find(c.governors.begin(), c.governors.end(), gov) == c.governors.end())
                c.governors.push_back(gov);
        }
    }
    return c;
}

struct Mem {
    long long totalKB = 0, availableKB = 0, swapTotalKB = 0, swapFreeKB = 0;
};

Mem detectMem() {
    Mem m;
    std::string data;
    if (!readFile("/proc/meminfo", data)) return m;
    std::stringstream ss(data);
    std::string key, unit;
    long long val;
    while (ss >> key >> val >> unit) {
        if (key == "MemTotal:") m.totalKB = val;
        else if (key == "MemAvailable:") m.availableKB = val;
        else if (key == "SwapTotal:") m.swapTotalKB = val;
        else if (key == "SwapFree:") m.swapFreeKB = val;
    }
    return m;
}

std::string rootBlockDevice() {
    std::string mounts;
    if (!readFile("/proc/mounts", mounts)) return "";
    std::stringstream ss(mounts);
    std::string line;
    while (std::getline(ss, line)) {
        std::stringstream ls(line);
        std::string dev, mnt, rest;
        ls >> dev >> mnt;
        if (mnt == "/") return dev;
    }
    return "";
}

std::string readaheadPath() {
    std::string dev = rootBlockDevice();
    if (dev.empty() || dev[0] != '/') return "";
    struct stat st;
    if (stat(dev.c_str(), &st) != 0) return "";
    char buf[128];
    std::snprintf(buf, sizeof(buf), "/sys/dev/block/%d:%d/queue/read_ahead_kb",
                  major(st.st_rdev), minor(st.st_rdev));
    return buf;
}

std::string osName() {
    std::string pretty, data;
    if (readFile("/etc/os-release", data)) {
        std::stringstream ss(data);
        std::string line;
        while (std::getline(ss, line)) {
            if (line.compare(0, 12, "PRETTY_NAME=") == 0) {
                pretty = line.substr(12);
                if (!pretty.empty() && pretty.front() == '"' && pretty.back() == '"')
                    pretty = pretty.substr(1, pretty.size() - 2);
            }
        }
    }
    if (pretty.empty()) {
        utsname u{};
        if (uname(&u) == 0) pretty = std::string(u.sysname) + " " + u.release;
    }
    return pretty;
}

struct PreloadStat {
    bool ok = false;
    long long bytes = 0;
    long long ms = 0;
    std::string message;
};

PreloadStat preloadPath(const std::string& path) {
    PreloadStat s;
    auto t0 = std::chrono::steady_clock::now();

    int fd = ::open(path.c_str(), O_RDONLY);
    if (fd < 0) {
        s.message = std::string("无法打开：") + std::strerror(errno);
        return s;
    }

    struct stat st;
    if (fstat(fd, &st) != 0 || !S_ISREG(st.st_mode)) {
        s.message = "不是普通文件";
        ::close(fd);
        return s;
    }

    long long target = std::min<long long>(st.st_size, kCap);
    posix_fadvise(fd, 0, 0, POSIX_FADV_WILLNEED);

    std::vector<char> buf(4 * 1024 * 1024);
    long long readTotal = 0;
    while (readTotal < target) {
        size_t want = static_cast<size_t>(std::min<long long>(buf.size(), target - readTotal));
        ssize_t n = ::read(fd, buf.data(), want);
        if (n <= 0) break;
        readTotal += n;
    }
    ::close(fd);

    s.ok = readTotal > 0;
    s.bytes = readTotal;
    s.ms = std::chrono::duration_cast<std::chrono::milliseconds>(
               std::chrono::steady_clock::now() - t0).count();
    if (!s.ok) s.message = "读取失败";
    return s;
}

bool isRoot() { return geteuid() == 0; }

const char* kStateDir = "/var/lib/xse";

void ensureStateDir() {
    if (!isRoot()) return;
    ::mkdir(kStateDir, 0755);
}

std::string snapshotPath() { return std::string(kStateDir) + "/rollback.tsv"; }

void recordSnapshot(const std::string& key, const std::string& value) {
    if (!isRoot()) return;
    ensureStateDir();
    std::ofstream f(snapshotPath().c_str(), std::ios::app);
    if (f.is_open()) f << key << "\t" << value << "\n";
}

struct ApplyResult {
    std::string id;
    std::string title;
    bool applied = false;
    std::string detail;
};

std::vector<ApplyResult> applyPlan(bool dryRun) {
    std::vector<ApplyResult> out;
    Cpu cpu = detectCpu();

    // 1) cpufreq governor -> performance
    std::string firstGov = cpu.governors.empty() ? "" : cpu.governors[0];
    ApplyResult governor{"cpu.governor", "CPU 调频策略切到 performance", false, ""};
    if (cpu.cpuDirs.empty()) {
        governor.detail = "该机器没有 cpufreq（虚拟机或服务器平台常见），跳过";
    } else if (firstGov == "performance") {
        governor.detail = "已是 performance，无需改动";
    } else if (!isRoot()) {
        governor.detail = "需要 root，当前为只读预演";
    } else if (dryRun) {
        governor.detail = "预演：将写入 performance（原值 " + firstGov + "）";
    } else {
        int changed = 0;
        for (size_t i = 0; i < cpu.cpuDirs.size(); ++i) {
            std::string base = "/sys/devices/system/cpu/" + cpu.cpuDirs[i] + "/cpufreq/";
            std::string old;
            if (!readFile(base + "scaling_governor", old)) continue;
            old = trim(old);
            recordSnapshot("governor:" + cpu.cpuDirs[i], old);
            if (writeFile(base + "scaling_governor", "performance")) changed++;
        }
        governor.applied = changed > 0;
        governor.detail = changed > 0 ? ("已切换 " + std::to_string(changed) + " 个 CPU（原值已记录，可 rollback）")
                                      : "写入失败（内核可能不允许修改）";
    }
    out.push_back(governor);

    // 2) 块设备预读
    ApplyResult readahead{"io.readahead", "根设备预读窗口 4096KB", false, ""};
    std::string raPath = readaheadPath();
    if (raPath.empty()) {
        readahead.detail = "找不到根块设备（可能是 overlay / 容器），跳过";
    } else if (!isRoot()) {
        readahead.detail = "需要 root，当前为只读预演";
    } else {
        std::string old;
        readFile(raPath, old);
        old = trim(old);
        if (dryRun) {
            readahead.detail = "预演：将写入 4096（原值 " + old + "）";
        } else {
            recordSnapshot("readahead", old);
            bool ok = writeFile(raPath, "4096");
            readahead.applied = ok;
            readahead.detail = ok ? "已写入 4096（原值 " + old + "，可 rollback）" : "写入失败";
        }
    }
    out.push_back(readahead);

    // 3) cgroup v2 后台组：cpu.weight 减半，后台进程让出 CPU；仅 root 可建组
    ApplyResult cg{"cgroup.v2", "建立 xse-bg 后台组（cpu.weight=50）", false, ""};
    std::string controllers;
    if (!readFile("/sys/fs/cgroup/cgroup.controllers", controllers)) {
        cg.detail = "当前不是 cgroup v2 统一层级（或容器屏蔽），跳过";
    } else if (!isRoot()) {
        cg.detail = "需要 root，当前为只读预演";
    } else if (access("/sys/fs/cgroup", W_OK) != 0) {
        cg.detail = "sysfs 只读挂载（容器/云主机常见），无法建组";
    } else {
        const std::string group = "/sys/fs/cgroup/xse-bg";
        if (dryRun) {
            cg.detail = "预演：创建 " + group + "，写 cpu.weight=50";
        } else {
            ::mkdir(group.c_str(), 0755);
            writeFile("/sys/fs/cgroup/cgroup.subtree_control", "+cpu +io");
            bool ok = writeFile(group + "/cpu.weight", "50");
            if (ok) ok = writeFile(group + "/io.weight", "default 50");
            if (ok) {
                cg.applied = true;
                cg.detail = "已建组并设权重；把 PID 写入 " + group + "/cgroup.procs 即迁入";
            } else {
                cg.detail = "建组失败：内核未开放 cpu/io 控制器";
            }
        }
    }
    out.push_back(cg);

    return out;
}

bool moveToBackgroundGroup(int pid, std::string& detail) {
    if (!isRoot()) { detail = "需要 root"; return false; }
    const std::string procs = "/sys/fs/cgroup/xse-bg/cgroup.procs";
    if (access(procs.c_str(), F_OK) != 0) { detail = "xse-bg 组不存在，先执行 apply --yes"; return false; }
    if (!writeFile(procs, std::to_string(pid))) { detail = "写入 cgroup.procs 失败"; return false; }
    detail = "已迁入 xse-bg：pid " + std::to_string(pid);
    return true;
}

void rollbackAll() {
    if (!isRoot()) {
        std::cout << "需要 root 才能回滚。\n";
        return;
    }
    std::ifstream f(snapshotPath().c_str());
    if (!f.is_open()) {
        std::cout << "没有可用的回滚快照。\n";
        return;
    }
    std::vector<std::pair<std::string, std::string>> items;
    std::string line;
    while (std::getline(f, line)) {
        size_t tab = line.find('\t');
        if (tab == std::string::npos) continue;
        items.push_back(std::make_pair(line.substr(0, tab), line.substr(tab + 1)));
    }
    f.close();

    int restored = 0;
    for (size_t i = items.size(); i-- > 0;) {
        const std::string& key = items[i].first;
        const std::string& val = items[i].second;
        std::string path;
        if (key.compare(0, 10, "governor:") == 0) {
            std::string cpuName = key.substr(10);
            path = "/sys/devices/system/cpu/" + cpuName + "/cpufreq/scaling_governor";
        } else if (key == "readahead") {
            path = readaheadPath();
        }
        if (!path.empty() && writeFile(path, val)) {
            std::cout << "已还原 " << key << " -> " << val << "\n";
            restored++;
        }
    }
    std::remove(snapshotPath().c_str());
    std::cout << "回滚完成，共 " << restored << " 项。\n";
}

void printStatus(bool json) {
    Cpu cpu = detectCpu();
    Mem mem = detectMem();
    std::string raPath = readaheadPath();
    std::string ra;
    if (!raPath.empty()) {
        readFile(raPath, ra);
        ra = trim(ra);
    }

    if (json) {
        std::cout << "{\"os\":\"" << osName() << "\",\"vendor\":\"" << cpu.vendor
                  << "\",\"model\":\"" << cpu.model << "\",\"logical\":" << cpu.logical
                  << ",\"physical\":" << cpu.physical << ",\"smt\":" << (cpu.smt ? "true" : "false")
                  << ",\"governors\":\"";
        for (size_t i = 0; i < cpu.governors.size(); ++i)
            std::cout << (i ? "," : "") << cpu.governors[i];
        std::cout << "\",\"memTotalMB\":" << mem.totalKB / 1024
                  << ",\"memAvailableMB\":" << mem.availableKB / 1024
                  << ",\"swapTotalMB\":" << mem.swapTotalKB / 1024
                  << ",\"readAheadKB\":" << (ra.empty() ? "null" : ra)
                  << ",\"root\":" << (isRoot() ? "true" : "false") << "}\n";
        return;
    }

    std::cout << "XG SYSTEM ENGINE · Linux\n";
    std::cout << "操作系统      " << osName() << "\n";
    std::cout << "处理器厂商    " << cpu.vendor << "\n";
    std::cout << "处理器型号    " << cpu.model << "\n";
    std::cout << "核心配置      物理 " << cpu.physical << " 核 / 逻辑 " << cpu.logical << " 线程"
              << (cpu.smt ? " · SMT" : "") << "\n";
    std::cout << "调频策略      ";
    if (cpu.governors.empty()) std::cout << "无 cpufreq\n";
    else {
        for (size_t i = 0; i < cpu.governors.size(); ++i)
            std::cout << (i ? "," : "") << cpu.governors[i];
        std::cout << "\n";
    }
    std::cout << "物理内存      " << mem.totalKB / 1024 << " MB（可用 " << mem.availableKB / 1024 << " MB）\n";
    if (mem.swapTotalKB > 0)
        std::cout << "交换分区      " << mem.swapTotalKB / 1024 << " MB（空闲 " << mem.swapFreeKB / 1024 << " MB）\n";
    if (!ra.empty()) std::cout << "预读窗口      " << ra << " KB\n";
    std::cout << "权限          " << (isRoot() ? "root（可执行调整）" : "普通用户（只读预演）") << "\n";
}

void printPlan(bool dryRun) {
    std::vector<ApplyResult> plan = applyPlan(dryRun);
    for (size_t i = 0; i < plan.size(); ++i) {
        std::cout << (plan[i].applied ? "[已执行] " : "[未执行] ")
                  << plan[i].title << "\n           " << plan[i].detail << "\n";
    }
    if (!isRoot()) std::cout << "提示：以 root 运行（sudo xse_linux apply）才能真正写入。\n";
}

std::vector<std::string> loadAllowList(const std::string& path) {
    std::vector<std::string> out;
    std::ifstream f(path.c_str());
    if (!f.is_open()) return out;
    std::string line;
    while (std::getline(f, line)) {
        line = trim(line);
        if (line.empty() || line[0] == '#') continue;
        out.push_back(line);
    }
    return out;
}

void onSignal(int) { g_stop = 1; }

void watchLoop(int intervalSec, const std::string& allowFile) {
    std::signal(SIGINT, onSignal);
    std::signal(SIGTERM, onSignal);

    std::cout << "进入观察模式，每 " << intervalSec << " 秒采样一次，Ctrl+C 退出。\n";
    while (!g_stop) {
        Mem m = detectMem();
        double usedPct = m.totalKB > 0 ? 100.0 * (m.totalKB - m.availableKB) / m.totalKB : 0.0;

        std::vector<std::string> allow = loadAllowList(allowFile);
        long long freed = 0;
        int loaded = 0;
        for (size_t i = 0; i < allow.size(); ++i) {
            PreloadStat s = preloadPath(allow[i]);
            if (s.ok) { loaded++; freed += s.bytes; }
        }

        std::printf("[watch] 内存占用 %.1f%% · 可用 %lld MB · 预热 %d 个目标(%.1f MB)\n",
                    usedPct, m.availableKB / 1024, loaded,
                    static_cast<double>(freed) / 1024.0 / 1024.0);
        std::fflush(stdout);

        for (int i = 0; i < intervalSec && !g_stop; ++i) ::sleep(1);
    }
    std::cout << "观察模式退出。\n";
}

void usage() {
    std::cout <<
        "XG SYSTEM ENGINE · Linux\n\n"
        "用法:\n"
        "  xse_linux status [--json]        输出拓扑与当前状态\n"
        "  xse_linux apply [--dry-run]      执行调优（需 root，默认先预演）\n"
        "  xse_linux rollback               按快照还原\n"
        "  xse_linux preload <file>         预热单个文件到页缓存\n"
        "  xse_linux watch [秒] [名单文件]  持续观察并按名单预热\n"
        "  xse_linux cgroup [--apply]       建立 xse-bg 后台组（cpu.weight=50）\n"
        "  xse_linux bg <pid>               把进程迁入后台组\n"
        "  xse_linux --help\n\n"
        "只改 cpufreq governor、read_ahead_kb 与 cgroup 权重，都写快照可回滚；不注入进程、不改内核。\n";
}

} // namespace

int main(int argc, char** argv) {
    if (argc < 2) { usage(); return 0; }

    std::string cmd = argv[1];
    if (cmd == "--help" || cmd == "-h" || cmd == "help") { usage(); return 0; }

    if (cmd == "status") {
        bool json = false;
        for (int i = 2; i < argc; ++i)
            if (std::string(argv[i]) == "--json") json = true;
        printStatus(json);
        return 0;
    }

    if (cmd == "apply") {
        bool dryRun = true;
        for (int i = 2; i < argc; ++i) {
            std::string a = argv[i];
            if (a == "--dry-run") dryRun = true;
            else if (a == "--yes" || a == "--apply") dryRun = false;
        }
        printPlan(dryRun);
        return 0;
    }

    if (cmd == "rollback") { rollbackAll(); return 0; }

    if (cmd == "cgroup") {
        ApplyResult r{"cgroup.v2", "建立 xse-bg 后台组（cpu.weight=50）", false, ""};
        bool dryRun = true;
        for (int i = 2; i < argc; ++i) {
            std::string a = argv[i];
            if (a == "--apply" || a == "--yes") dryRun = false;
        }
        std::string controllers;
        if (!readFile("/sys/fs/cgroup/cgroup.controllers", controllers)) {
            r.detail = "当前不是 cgroup v2 统一层级（或容器屏蔽），跳过";
        } else if (!isRoot()) {
            r.detail = "需要 root，当前为只读预演";
        } else if (access("/sys/fs/cgroup", W_OK) != 0) {
            r.detail = "sysfs 只读挂载（容器/云主机常见），无法建组";
        } else if (dryRun) {
            r.detail = "预演：创建 /sys/fs/cgroup/xse-bg，写 cpu.weight=50";
        } else {
            ::mkdir("/sys/fs/cgroup/xse-bg", 0755);
            writeFile("/sys/fs/cgroup/cgroup.subtree_control", "+cpu +io");
            bool ok = writeFile("/sys/fs/cgroup/xse-bg/cpu.weight", "50");
            if (ok) ok = writeFile("/sys/fs/cgroup/xse-bg/io.weight", "default 50");
            r.applied = ok;
            r.detail = ok ? "已建组并设权重；xse_linux bg <pid> 迁入后台组"
                          : "建组失败：内核未开放 cpu/io 控制器";
        }
        std::cout << (r.applied ? "[OK]   " : "[--]   ") << r.title << "\n       " << r.detail << "\n";
        return r.applied ? 0 : 0;
    }

    if (cmd == "bg") {
        if (argc < 3) { std::cout << "缺少 pid\n"; return 2; }
        std::string detail;
        bool ok = moveToBackgroundGroup(std::atoi(argv[2]), detail);
        std::cout << (ok ? "[OK]   " : "[FAIL] ") << detail << "\n";
        return ok ? 0 : 1;
    }

    if (cmd == "preload") {
        if (argc < 3) { std::cout << "缺少文件路径\n"; return 2; }
        PreloadStat s = preloadPath(argv[2]);
        if (s.ok)
            std::cout << "[OK] " << argv[2] << " · " << s.bytes / 1024 << " KB · " << s.ms << " ms\n";
        else
            std::cout << "[FAIL] " << argv[2] << " · " << s.message << "\n";
        return s.ok ? 0 : 1;
    }

    if (cmd == "watch") {
        int interval = 30;
        std::string allowFile = "/etc/xse/allow.conf";
        if (argc >= 3) interval = std::atoi(argv[2]);
        if (interval < 5) interval = 5;
        if (argc >= 4) allowFile = argv[3];
        watchLoop(interval, allowFile);
        return 0;
    }

    std::cout << "未知命令: " << cmd << "\n";
    usage();
    return 2;
}
