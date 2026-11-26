#ifndef _WIN32_WINNT
#define _WIN32_WINNT 0x0601
#endif

#include "xse/android.h"

#include <windows.h>
#include <cstdio>
#include <string>

namespace xse {

namespace {

// 用 popen 跑 adb 并收集输出。adb 的输出是 UTF-8，这里原样带回。
AdbResult run(const std::string& args) {
    AdbResult r;
    std::string cmd = "adb " + args + " 2>&1";
    FILE* p = _popen(cmd.c_str(), "r");
    if (!p) {
        r.output = "无法启动 adb（未安装或 PATH 不可用）";
        return r;
    }
    char buf[4096];
    while (fgets(buf, sizeof(buf), p)) r.output += buf;
    r.code = _pclose(p);
    r.ok = (r.code == 0);
    return r;
}

std::string trim(std::string s) {
    while (!s.empty() && (s.back() == '\n' || s.back() == '\r' || s.back() == ' ')) s.pop_back();
    return s;
}

} // namespace

bool adbAvailable(std::string& path) {
    wchar_t buf[MAX_PATH] = {0};
    wchar_t* part = nullptr;
    if (SearchPathW(nullptr, L"adb.exe", nullptr, MAX_PATH, buf, &part) == 0) return false;
    char found[MAX_PATH] = {0};
    WideCharToMultiByte(CP_UTF8, 0, buf, -1, found, MAX_PATH, nullptr, nullptr);
    path = found;
    return true;
}

AdbResult adbDevices() {
    AdbResult r = run("devices");
    r.output = trim(r.output);
    return r;
}

AdbResult adbConnect(const std::string& hostPort) {
    AdbResult r = run("connect " + hostPort);
    r.output = trim(r.output);
    return r;
}

AdbResult adbDiscover() {
    AdbResult r = run("mdns services");
    r.output = trim(r.output);
    return r;
}

AdbResult adbPair(const std::string& hostPort, const std::string& code) {
    AdbResult r = run("pair " + hostPort + " " + code);
    r.output = trim(r.output);
    return r;
}

AdbResult adbOptimize(unsigned mask) {
    AdbResult r;
    std::string report;

    AdbResult list = run("devices");
    if (list.output.find("\tdevice") == std::string::npos) {
        report = "未检测到已授权设备。先在手机开无线调试，执行：\n"
                 "  xse_cli --adb-connect 手机IP:端口\n"
                 "（首次配对还需 adb pair 手机IP:配对端口，输入六位配对码）";
        r.ok = false;
        r.code = 1;
        r.output = report;
        return r;
    }

    AdbResult model = run("shell getprop ro.product.model");
    AdbResult sdk = run("shell getprop ro.build.version.sdk");
    AdbResult abi = run("shell getprop ro.product.cpu.abi");
    AdbResult root = run("shell \"command -v su || echo no-root\"");

    report += "设备 " + trim(model.output) + " · SDK " + trim(sdk.output) + " · " +
              trim(abi.output) + "\n";
    bool hasRoot = trim(root.output).find("no-root") == std::string::npos;
    report += std::string("root ") + (hasRoot ? "可用" : "不可用（只做免 root 项）") + "\n";

    AdbResult gov = run("shell \"cat /sys/devices/system/cpu/cpu0/cpufreq/scaling_governor 2>/dev/null\"");
    if (!trim(gov.output).empty()) report += "当前 governor " + trim(gov.output) + "\n";

    if (mask == 0) {
        report += "\n只读探查完成。加 --apply 执行：动画 0.5x、待机冻结、后台清理";
        r.ok = true;
        r.code = 0;
        r.output = report;
        return r;
    }

    report += "\n";
    int okCount = 0;

    if (mask & 1u) {
        const char* anim[] = {
            "shell settings put global window_animation_scale 0.5",
            "shell settings put global transition_animation_scale 0.5",
            "shell settings put global animator_duration_scale 0.5"
        };
        for (size_t i = 0; i < sizeof(anim) / sizeof(anim[0]); ++i) {
            AdbResult c = run(anim[i]);
            report += std::string(c.ok ? "[OK] " : "[FAIL] ") + anim[i] + "\n";
            if (c.ok) ++okCount;
        }
    }

    if (mask & 2u) {
        AdbResult c = run("shell settings put global app_standby_enabled 1");
        report += std::string(c.ok ? "[OK] " : "[FAIL] ") + "待机冻结 app_standby_enabled=1\n";
        if (c.ok) ++okCount;
    }

    if (mask & 4u) {
        AdbResult c = run("shell settings put global adaptive_battery_management_enabled 1");
        report += std::string(c.ok ? "[OK] " : "[FAIL] ") + "自适应电池=1\n";
        if (c.ok) ++okCount;
    }

    if (mask & 8u) {
        AdbResult kill = run("shell am kill-all");
        report += std::string(kill.ok ? "[OK] " : "[FAIL] ") + "shell am kill-all（清理可杀后台）\n";
        if (kill.ok) ++okCount;
    }

    if ((mask & 16u) && hasRoot) {
        AdbResult perf = run(
            "shell \"su -c 'echo performance > /sys/devices/system/cpu/cpu0/cpufreq/scaling_governor'\"");
        report += std::string(perf.ok ? "[OK] " : "[FAIL] ") +
                  "root：cpu0 governor → performance\n";
        if (perf.ok) ++okCount;
    } else if (mask & 16u) {
        report += "[--] root 不可用，跳过 governor\n";
    }

    r.ok = okCount > 0;
    r.code = r.ok ? 0 : 1;
    r.output = report;
    return r;
}

} // namespace xse
