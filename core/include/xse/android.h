#pragma once

#include <string>

namespace xse {

struct AdbResult {
    bool ok = false;
    int code = -1;
    std::string output;
};

// adb 是否在 PATH 上（同时返回完整路径）
bool adbAvailable(std::string& path);

AdbResult adbDevices();
AdbResult adbConnect(const std::string& hostPort);
AdbResult adbPair(const std::string& hostPort, const std::string& code);
AdbResult adbDiscover();

// 优化项位掩码：1 动画 2 待机冻结 4 自适应电池 8 清理后台 16 root governor
AdbResult adbOptimize(unsigned mask);

} // namespace xse
