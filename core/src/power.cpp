#ifndef _WIN32_WINNT
#define _WIN32_WINNT 0x0601
#endif

#include "xse/power.h"

#include <windows.h>
#include <powrprof.h>
#include <guiddef.h>
#include <vector>

namespace xse {

namespace {

const GUID kHighPerformance = {0x8c5e7fda, 0xe8bf, 0x4a96, {0x9a, 0x85, 0xa6, 0xe2, 0x3a, 0x8c, 0x63, 0x5c}};
const GUID kBalanced = {0x381b4222, 0xf694, 0x41f0, {0x96, 0x85, 0xff, 0x5b, 0xb2, 0x60, 0xdf, 0x2e}};
const GUID kPowerSaver = {0xa1841308, 0x3541, 0x4fab, {0xbc, 0x81, 0xf7, 0x15, 0x56, 0xf2, 0x0b, 0x4a}};

bool sameGuid(const GUID& a, const GUID& b) {
    return a.Data1 == b.Data1 && a.Data2 == b.Data2 && a.Data3 == b.Data3 &&
           a.Data4[0] == b.Data4[0] && a.Data4[1] == b.Data4[1] &&
           a.Data4[2] == b.Data4[2] && a.Data4[3] == b.Data4[3] &&
           a.Data4[4] == b.Data4[4] && a.Data4[5] == b.Data4[5] &&
           a.Data4[6] == b.Data4[6] && a.Data4[7] == b.Data4[7];
}

} // namespace

bool setPowerPlan(int kind, std::string& err) {
    GUID target = kBalanced;
    if (kind == 1) target = kHighPerformance;
    else if (kind == 3) target = kPowerSaver;

    DWORD rc = PowerSetActiveScheme(nullptr, &target);
    if (rc != ERROR_SUCCESS) {
        err = "切换电源计划失败：错误码 " + std::to_string(rc) +
              "（系统可能没有该计划，或需要管理员权限）";
        return false;
    }
    err.clear();
    return true;
}

int queryPowerPlan(std::string& err) {
    GUID* active = nullptr;
    DWORD rc = PowerGetActiveScheme(nullptr, &active);
    if (rc != ERROR_SUCCESS || active == nullptr) {
        err = "读取当前电源计划失败：错误码 " + std::to_string(rc);
        return 0;
    }
    int kind = 0;
    if (sameGuid(*active, kHighPerformance)) kind = 1;
    else if (sameGuid(*active, kBalanced)) kind = 2;
    else if (sameGuid(*active, kPowerSaver)) kind = 3;
    LocalFree(active);
    err.clear();
    return kind;
}

std::string activePowerPlanName(std::string& err) {
    GUID* active = nullptr;
    DWORD rc = PowerGetActiveScheme(nullptr, &active);
    if (rc != ERROR_SUCCESS || active == nullptr) {
        err = "读取当前电源计划失败：错误码 " + std::to_string(rc);
        return std::string();
    }

    DWORD size = 0;
    rc = PowerReadFriendlyName(nullptr, active, nullptr, nullptr, nullptr, &size);
    if (rc != ERROR_SUCCESS && rc != ERROR_MORE_DATA) {
        err = "读取电源计划名称失败：错误码 " + std::to_string(rc);
        LocalFree(active);
        return std::string();
    }
    std::vector<wchar_t> buf(size / sizeof(wchar_t) + 2, L'\0');
    rc = PowerReadFriendlyName(nullptr, active, nullptr, nullptr,
                               reinterpret_cast<PUCHAR>(buf.data()), &size);
    LocalFree(active);
    if (rc != ERROR_SUCCESS) {
        err = "读取电源计划名称失败：错误码 " + std::to_string(rc);
        return std::string();
    }
    int len = WideCharToMultiByte(CP_UTF8, 0, buf.data(), -1, nullptr, 0, nullptr, nullptr);
    if (len <= 1) return std::string();
    std::string out(static_cast<size_t>(len - 1), '\0');
    WideCharToMultiByte(CP_UTF8, 0, buf.data(), -1, &out[0], len, nullptr, nullptr);
    err.clear();
    return out;
}

} // namespace xse
