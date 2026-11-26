#include "xse/model.h"
#include "xse/preload.h"
#include "xse/workload.h"
#include "xse/router.h"
#include "xse/affinity.h"
#include "xse/android.h"
#include "xse/power.h"

#include <cstdio>
#include <cstdlib>
#include <iostream>
#include <string>
#include <vector>
#include <windows.h>
#include <psapi.h>

namespace {
bool trimWorkingSet(int pid) {
    HANDLE h = OpenProcess(PROCESS_QUERY_INFORMATION | PROCESS_SET_QUOTA, FALSE, static_cast<DWORD>(pid));
    if (!h) return false;
    bool ok = EmptyWorkingSet(h) != 0;
    CloseHandle(h);
    return ok;
}
}

static void printUsage() {
    std::cout
        << "XG SYSTEM ENGINE · xse-cli\n\n"
        << "用法:\n"
        << "  xse_cli                       输出拓扑与策略预演（文本）\n"
        << "  xse_cli --json                输出 JSON（供 UI / 自动化读取）\n"
        << "  xse_cli --preload <exe>       预热单个可执行文件\n"
        << "  xse_cli --preload-list <txt>  按文件列表批量预热（每行一个路径，# 开头为注释）\n"
        << "  xse_cli --preload-tree <exe>  预热主模块 + PE 导入表依赖\n"
        << "  xse_cli --measure <exe>       启动计时对比（清 standby vs 先预热）\n"
        << "  xse_cli --cores               打印 P/E 核划分与亲和掩码\n"
        << "  xse_cli --affinity <pid> [p|e]  把进程绑到 P 核或 E 核（默认 e）\n"
        << "  xse_cli --affinity-restore <pid> 恢复全部核心\n"
        << "  xse_cli --profile <game|video|llm|3d|office> <pid>  一键工作负载配置\n"
        << "  xse_cli --trim <pid>          修剪进程工作集（释放物理内存）\n"
        << "  xse_cli --mem <pid> [low|normal]  设置内存优先级（默认 low）\n"
        << "  xse_cli --power <high|balanced|saver|status>  切换电源计划\n"
        << "  xse_cli --help                显示帮助\n\n"
        << "预读不修改任何文件，仅把内容读入物理内存。\n";
}

static void printPreload(const std::string& path) {
    xse::PreloadResult r = xse::preloadFile(path);
    std::cout << (r.ok ? "[OK]   " : "[FAIL] ") << path << "\n";
    if (r.ok) {
        std::cout << "       方式 " << r.method
                  << " · " << (r.bytes / 1024.0 / 1024.0) << " MB"
                  << " · " << r.ms << " ms\n";
    } else {
        std::cout << "       " << r.message << "\n";
    }
}

int main(int argc, char** argv) {
    bool json = false;
    bool routeMode = false;
    std::string preloadTree;
    std::string measurePath;
    std::string preloadPath;
    std::string preloadList;
    std::string preloadModel;
    std::string whatName;
    bool coresMode = false;
    std::string affinityPid;
    std::string affinityWhich;
    std::string restorePid;
    std::string adbMode;
    std::string adbHost;
    unsigned adbMask = 0;
    std::string adbPairCode;
    std::string ecoPid;
    std::string ecoWhich;
    bool cpuSetsInfo = false;
    std::string cpuSetsPid;
    std::string cpuSetsWhich;
    std::string cpuSetsClear;
    std::string profilePid;
    std::string profileName;
    std::string trimPid;
    std::string memPid;
    std::string memWhich;
    std::string powerWhich;

    for (int i = 1; i < argc; ++i) {
        std::string a = argv[i];
        if (a == "--json") json = true;
        else if (a == "--route") routeMode = true;
        else if (a == "--help" || a == "-h") { printUsage(); return 0; }
        else if (a == "--preload" && i + 1 < argc) preloadPath = argv[++i];
        else if (a == "--preload-tree" && i + 1 < argc) preloadTree = argv[++i];
        else if (a == "--measure" && i + 1 < argc) measurePath = argv[++i];
        else if (a == "--preload-list" && i + 1 < argc) preloadList = argv[++i];
        else if (a == "--preload-model" && i + 1 < argc) preloadModel = argv[++i];
        else if (a == "--what" && i + 1 < argc) whatName = argv[++i];
        else if (a == "--cores") coresMode = true;
        else if (a == "--adb-devices") adbMode = "devices";
        else if (a == "--adb-connect" && i + 1 < argc) { adbMode = "connect"; adbHost = argv[++i]; }
        else if (a == "--adb-optimize") adbMode = "optimize";
        else if (a == "--adb-discover") adbMode = "discover";
        else if (a == "--adb-pair" && i + 2 < argc) { adbMode = "pair"; adbHost = argv[++i]; adbPairCode = argv[++i]; }
        else if (a == "--apply") adbMask = 31;
        else if (a == "--mask" && i + 1 < argc) adbMask = static_cast<unsigned>(std::atoi(argv[++i]));
        else if (a == "--cpusets-info") cpuSetsInfo = true;
        else if (a == "--cpusets" && i + 1 < argc) {
            cpuSetsPid = argv[++i];
            if (i + 1 < argc && (std::string(argv[i + 1]) == "p" || std::string(argv[i + 1]) == "e"))
                cpuSetsWhich = argv[++i];
        }
        else if (a == "--cpusets-clear" && i + 1 < argc) cpuSetsClear = argv[++i];
        else if (a == "--trim" && i + 1 < argc) trimPid = argv[++i];
        else if (a == "--power" && i + 1 < argc) powerWhich = argv[++i];
        else if (a == "--mem" && i + 1 < argc) {
            memPid = argv[++i];
            if (i + 1 < argc && (std::string(argv[i + 1]) == "low" || std::string(argv[i + 1]) == "normal"))
                memWhich = argv[++i];
        }
        else if (a == "--profile" && i + 2 < argc) {
            profileName = argv[++i];
            profilePid = argv[++i];
        }
        else if (a == "--eco" && i + 1 < argc) {
            ecoPid = argv[++i];
            if (i + 1 < argc && (std::string(argv[i + 1]) == "on" || std::string(argv[i + 1]) == "off" ||
                                 std::string(argv[i + 1]) == "q"))
                ecoWhich = argv[++i];
        }
        else if (a == "--affinity" && i + 1 < argc) {
            affinityPid = argv[++i];
            if (i + 1 < argc && (std::string(argv[i + 1]) == "p" || std::string(argv[i + 1]) == "e"))
                affinityWhich = argv[++i];
        }
        else if (a == "--affinity-restore" && i + 1 < argc) restorePid = argv[++i];
        else {
            std::cerr << "未知参数: " << a << "\n";
            printUsage();
            return 2;
        }
    }

    if (cpuSetsInfo) {
        xse::CpuSetPlan p = xse::planCpuSets();
        std::cout << (p.ok ? "[OK] " : "[--] ") << p.message << "\n";
        return 0;
    }
    if (!cpuSetsPid.empty() || !cpuSetsClear.empty()) {
        int pid = std::atoi(cpuSetsClear.empty() ? cpuSetsPid.c_str() : cpuSetsClear.c_str());
        std::string err;
        bool ok;
        if (!cpuSetsClear.empty()) {
            ok = xse::clearCpuSets(pid, err);
            std::cout << (ok ? "[OK] 已清空默认 CPU Sets" : "[FAIL] " + err) << "\n";
        } else {
            ok = xse::applyCpuSets(pid, cpuSetsWhich == "p", err);
            if (ok) {
                unsigned n = xse::queryCpuSetCount(pid, err);
                std::cout << "[OK] pid " << pid << " -> " << (cpuSetsWhich == "p" ? "P 组" : "E 组")
                          << " · 回读 " << n << " 个 CPU Set\n";
            } else {
                std::cout << "[FAIL] " << err << "\n";
            }
        }
        return ok ? 0 : 1;
    }

    if (!profilePid.empty()) {
        int kind = 1;
        if (profileName == "game") kind = 0;
        else if (profileName == "video") kind = 1;
        else if (profileName == "llm") kind = 2;
        else if (profileName == "3d") kind = 3;
        else if (profileName == "office") kind = 4;
        else {
            std::cerr << "未知负载类型: " << profileName << "（可用 game/video/llm/3d/office）\n";
            return 2;
        }
        int pid = std::atoi(profilePid.c_str());
        std::string msg, err;
        int done = 0;
        bool eco = (kind == 4);
        bool pCore = (kind == 0 || kind == 2);
        if (xse::applyRoute(pid, eco ? 2 : 1, &msg)) done++;
        if (eco) {
            if (xse::applyAffinity(pid, false, err)) done++;
            if (xse::applyCpuSets(pid, false, err)) done++;
            if (xse::setEcoQos(pid, true, err)) done++;
        } else if (pCore) {
            if (xse::applyAffinity(pid, true, err)) done++;
            if (xse::applyCpuSets(pid, true, err)) done++;
            if (xse::setEcoQos(pid, false, err)) done++;
        } else {
            if (xse::restoreAffinity(pid, err)) done++;
            if (xse::clearCpuSets(pid, err)) done++;
            if (xse::setEcoQos(pid, false, err)) done++;
        }
        std::string memErr;
        if (xse::setMemoryPriority(pid, eco ? 2u : 5u, memErr)) done++;
        std::string gpuErr;
        if (xse::setGpuPreferenceForPid(pid, eco ? 0 : 2, &gpuErr)) done++;
        std::cout << "[OK] " << profileName << " pid " << pid << " · " << done << "/6 项已生效\n";
        return done > 0 ? 0 : 1;
    }

    if (!powerWhich.empty()) {
        std::string err;
        if (powerWhich == "status") {
            int kind = xse::queryPowerPlan(err);
            std::string name = xse::activePowerPlanName(err);
            const char* label = kind == 1 ? "高性能" : (kind == 2 ? "平衡" : (kind == 3 ? "节能" : "自定义"));
            std::cout << "[OK] 当前电源计划：" << label
                      << (name.empty() ? "" : (" · " + name))
                      << (err.empty() ? "" : (" · " + err)) << "\n";
            return 0;
        }
        int kind = 2;
        if (powerWhich == "high") kind = 1;
        else if (powerWhich == "saver") kind = 3;
        else if (powerWhich != "balanced") {
            std::cerr << "未知电源计划: " << powerWhich << "（可用 high/balanced/saver/status）\n";
            return 2;
        }
        bool ok = xse::setPowerPlan(kind, err);
        std::cout << (ok ? "[OK] 电源计划已切换" : "[FAIL] " + err) << "\n";
        return ok ? 0 : 1;
    }

    if (!memPid.empty()) {
        int pid = std::atoi(memPid.c_str());
        std::string err;
        bool ok = xse::setMemoryPriority(pid, memWhich == "normal" ? 5u : 2u, err);
        std::cout << (ok ? "[OK] 内存优先级已设为 " + std::string(memWhich == "normal" ? "NORMAL" : "LOW")
                         : "[FAIL] " + err) << "\n";
        return ok ? 0 : 1;
    }

    if (!trimPid.empty()) {
        int pid = std::atoi(trimPid.c_str());
        int ok = trimWorkingSet(pid) ? 1 : 0;
        std::cout << (ok ? "[OK] 已修剪工作集，物理内存已归还" : "[FAIL] 无法修剪（权限不足或进程不存在）") << "\n";
        return ok ? 0 : 1;
    }

    if (!ecoPid.empty()) {
        int pid = std::atoi(ecoPid.c_str());
        std::string err;
        if (ecoWhich == "q") {
            bool on = false;
            bool ok = xse::queryEcoQos(pid, on, err);
            if (!ok) { std::cout << "[FAIL] " << err << "\n"; return 1; }
            std::cout << "pid " << pid << " EcoQoS=" << (on ? "on" : "off") << "\n";
            return 0;
        }
        bool ok = xse::setEcoQos(pid, ecoWhich != "off", err);
        std::cout << (ok ? "[OK] " : "[FAIL] ") << (ok ? (ecoWhich == "off" ? "已退出 EcoQoS" : "已进入 EcoQoS") : err) << "\n";
        return ok ? 0 : 1;
    }

    if (!adbMode.empty()) {
        if (adbMode == "devices") {
            xse::AdbResult r = xse::adbDevices();
            std::cout << r.output << "\n";
            return r.ok ? 0 : 1;
        }
        if (adbMode == "discover") {
            xse::AdbResult r = xse::adbDiscover();
            std::cout << (r.output.empty() ? "mDNS 没有发现无线调试服务（需 Android 11+ 且已开启无线调试）" : r.output) << "\n";
            return 0;
        }
        if (adbMode == "pair") {
            xse::AdbResult r = xse::adbPair(adbHost, adbPairCode);
            std::cout << r.output << "\n";
            return r.ok ? 0 : 1;
        }
        if (adbMode == "connect") {
            xse::AdbResult r = xse::adbConnect(adbHost);
            std::cout << r.output << "\n";
            return r.ok ? 0 : 1;
        }
        xse::AdbResult r = xse::adbOptimize(adbMask);
        std::cout << r.output << "\n";
        return r.ok ? 0 : 1;
    }

    if (coresMode) {
        xse::CorePlan p = xse::planCores();
        std::printf("hybrid=%d  P 逻辑核=%u  E 逻辑核=%u\nP mask=0x%llX  E mask=0x%llX\n%s\n",
                    p.hybrid ? 1 : 0, p.pLogical, p.eLogical, p.pMask, p.eMask,
                    p.message.c_str());
        return 0;
    }

    if (!affinityPid.empty() || !restorePid.empty()) {
        int pid = std::atoi(restorePid.empty() ? affinityPid.c_str() : restorePid.c_str());
        std::string err;
        bool ok = restorePid.empty()
            ? xse::applyAffinity(pid, affinityWhich == "p", err)
            : xse::restoreAffinity(pid, err);
        if (ok) std::cout << "[OK] pid " << pid << (restorePid.empty()
                    ? (affinityWhich == "p" ? " -> P 核" : " -> E 核") : " -> 全部核心") << "\n";
        else std::cout << "[FAIL] " << err << "\n";
        return ok ? 0 : 1;
    }

    if (!whatName.empty()) {
        xse::WorkloadTag t = xse::detectWorkload(whatName);
        xse::VramInfo v = xse::queryVram();
        std::cout << whatName << " -> " << (t.label.empty() ? "通用" : t.label) << "\n"
                  << "显存 " << v.usedMB << " / " << v.totalMB << " MB\n"
                  << "建议 " << xse::adviseWorkload(t, 100.0, 0.0, v) << "\n";
        return 0;
    }

    if (!preloadModel.empty()) {
        unsigned capMB = 1024;
        xse::PreloadResult r = xse::preloadDataFile(preloadModel, capMB);
        std::cout << (r.ok ? "[OK]   " : "[FAIL] ") << preloadModel << "\n";
        std::cout << "       " << r.method << " · " << r.bytes / 1024 / 1024 << " MB · "
                  << r.ms << " ms\n";
        if (!r.message.empty()) std::cout << "       " << r.message << "\n";
        return r.ok ? 0 : 1;
    }

    if (routeMode) {
        xse::RouteReport r = xse::routeSample(1200, 25);
        std::cout << "扫描 " << r.scanned << " 个进程 · GPU 计数器 "
                  << (r.gpuAvailable ? "可用" : "不可用") ;
        if (!r.message.empty()) std::cout << "（" << r.message << "）";
        std::cout << "\n显存 " << (r.vramOk ? std::to_string(r.vramUsedMB) + " / " + std::to_string(r.vramTotalMB) + " MB" : std::string("不可读")) << "\n\n";
        for (size_t i = 0; i < r.entries.size(); ++i) {
            const xse::RouteEntry& e = r.entries[i];
            std::printf("%-22s pid=%-6d cpu=%5.1f%% gpu=%5.1f%%  [%s] %s\n", e.name.c_str(), e.pid, e.cpuPercent, e.gpuPercent, e.workload.c_str(), e.kind.c_str());
            std::cout << "    " << e.advice << "\n";
        }
        return 0;
    }

    if (!preloadTree.empty()) {
        xse::PreloadResult r = xse::preloadWithDeps(preloadTree, 2);
        std::cout << (r.ok ? "[OK]   " : "[FAIL] ") << preloadTree << "\n";
        std::cout << "       文件 " << r.files << " 个 / 直接依赖 " << r.depsFound
                  << " 个 · " << r.bytes / 1024 / 1024 << " MB · " << r.ms << " ms\n";
        if (!r.message.empty()) std::cout << "       " << r.message << "\n";
        return r.ok ? 0 : 1;
    }

    if (!measurePath.empty()) {
        xse::LaunchResult cold = xse::measureLaunch(measurePath, false, true, 30000);
        std::cout << "冷启动（已清 standby）: "
                  << (cold.ok ? std::to_string(cold.ms) + " ms" : "不可测 · " + cold.message)
                  << (cold.purged ? "" : " · 清缓存未成功（需管理员）") << "\n";
        xse::LaunchResult warm = xse::measureLaunch(measurePath, true, true, 30000);
        std::cout << "预热后启动: "
                  << (warm.ok ? std::to_string(warm.ms) + " ms" : "不可测 · " + warm.message) << "\n";
        if (cold.ok && warm.ok) {
            long delta = static_cast<long>(warm.ms) - static_cast<long>(cold.ms);
            std::cout << "差值: " << (delta <= 0 ? "" : "+") << delta << " ms"
                      << (delta < 0 ? "（预热更快）" : "（预热未见收益）") << "\n";
        }
        return 0;
    }

    if (!preloadPath.empty()) {
        printPreload(preloadPath);
        return 0;
    }

    if (!preloadList.empty()) {
        std::FILE* f = std::fopen(preloadList.c_str(), "r");
        if (!f) {
            std::cerr << "无法打开列表文件: " << preloadList << "\n";
            return 3;
        }
        std::string line;
        char buf[1024];
        int okCount = 0, failCount = 0;
        while (std::fgets(buf, sizeof(buf), f)) {
            line = buf;
            while (!line.empty() && (line.back() == '\n' || line.back() == '\r' || line.back() == ' '))
                line.pop_back();
            if (line.empty() || line[0] == '#') continue;
            xse::PreloadResult r = xse::preloadFile(line);
            std::cout << (r.ok ? "[OK]   " : "[FAIL] ") << line
                      << "  " << r.bytes / 1024 << " KB · " << r.ms << " ms\n";
            if (r.ok) ++okCount; else ++failCount;
        }
        std::fclose(f);
        std::cout << "合计成功 " << okCount << " 个，失败 " << failCount << " 个\n";
        return failCount == 0 ? 0 : 4;
    }

    const xse::Topology topo = xse::detectTopology();
    const xse::Capabilities caps = xse::detectCapabilities();
    const xse::Plan plan = xse::buildPlan(topo, caps);

    if (json) std::cout << xse::toJson(topo, caps, plan);
    else std::cout << xse::toText(topo, caps, plan);

    return 0;
}
