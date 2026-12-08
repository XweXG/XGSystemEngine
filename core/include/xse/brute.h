#pragma once

// 暴力模式：游戏独占机器。
// 规则：每 30 秒扫描一次进程表，除游戏本体（含其子进程/反作弊）与系统关键进程外，
// 其余进程一律压制（降优先级 + 限到 E 核 + EcoQoS + 低内存优先级 + 回收工作集），
// 可选深度压制直接把进程挂起；同时把 CPU 频率、GPU 频率、显存频率拉到本机上限。
// 关闭时恢复频率、唤醒被挂起的进程。所有写操作都有快照，失败逐项如实上报。

#include <string>
#include <vector>

namespace xse {

struct BruteStep {
    std::string id;
    std::string target;
    std::string before;
    std::string after;
    bool ok = false;
    bool skipped = false;
    std::string detail;
};

struct BruteReport {
    bool enabled = false;
    bool elevated = false;
    bool dryRun = false;
    int round = 0;
    std::string mode;        // throttle | suspend
    std::string summary;
    int scanned = 0;         // 进程总数
    int gameCount = 0;       // 识别到的游戏进程数（含子进程）
    int suppressed = 0;      // 本轮被压制数
    int suspended = 0;       // 本轮被挂起数
    int failed = 0;
    int skipped = 0;
    std::string gameList;    // "game.exe pid=123"
    std::vector<BruteStep> steps;   // 频率项 + 压制摘要
};

// 配置（%LOCALAPPDATA%\XGSystemEngine\brute.conf）
struct BruteConfig {
    bool enabled = false;
    std::string mode = "throttle";   // throttle | suspend
    int interval = 30;               // 秒，下限 30
    bool requireGame = true;         // 没检测到游戏时只报告不动手
};

bool bruteLoadConfig(BruteConfig& out);
bool bruteSaveConfig(const BruteConfig& cfg);
bool bruteEnabled();
std::string bruteConfigPath();
std::string bruteStatusPath();
std::string bruteGameListPath();

// 执行一轮。requireGame=true 且未检测到游戏时：不压制、不拉频率，只报告。
BruteReport applyBruteRound(const std::string& mode, bool dryRun, bool requireGame);

// 关闭：只唤醒本会话真正挂起的进程 + 频率逐项还原
bool bruteResumeAll(int& resumed);
bool bruteHasSuspended();
bool bruteFreqRestore(std::vector<BruteStep>& steps, std::string& summary);
bool bruteFreqActive();

// 单独把频率拉满（供 CLI/UI 手动触发）
bool bruteFreqMax(bool dryRun, std::vector<BruteStep>& steps, std::string& summary);

// 状态文件（原子写），供 UI 读取
bool bruteWriteStatus(const BruteReport& r, const std::string& path);

} // namespace xse
