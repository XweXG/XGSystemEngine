#pragma once

#include <string>

namespace xse {

struct PreloadResult {
    bool ok = false;
    std::string method;
    unsigned long long bytes = 0;
    unsigned ms = 0;
    int files = 0;          // 实际预热的文件数（含依赖）
    int depsFound = 0;      // 解析到的直接依赖数
    std::string message;
};

struct LaunchResult {
    bool ok = false;
    unsigned ms = 0;
    bool purged = false;    // 是否成功清空 standby list
    std::string message;
};

// 单文件预热
PreloadResult preloadFile(const std::string& utf8Path);

// 预热任意数据文件（模型权重 / 素材），capMB 为上限
PreloadResult preloadDataFile(const std::string& utf8Path, unsigned capMB);

// 预热主模块 + PE 导入表中的直接依赖（递归 depth 层，depth>=1）
PreloadResult preloadWithDeps(const std::string& utf8Path, int depth);

// 启动计时：可选择先清 standby、先预热，再启动并等待进程进入空闲（GUI 就绪）
// 结束后会终止被测进程，仅用于自测。
LaunchResult measureLaunch(const std::string& utf8Path, bool preloadFirst,
                           bool purgeStandby, unsigned timeoutMs);

} // namespace xse
