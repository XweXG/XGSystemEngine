#ifndef _WIN32_WINNT
#define _WIN32_WINNT 0x0601
#endif

#include "xse/turbo3.h"

#include <windows.h>

#include <algorithm>
#include <cstdio>
#include <cstring>
#include <cwchar>
#include <string>
#include <vector>

namespace xse {

namespace {

const wchar_t* kDisplayClass = L"{4d36e968-e325-11ce-bfc1-08002be10318}";
const wchar_t* kComputeClass = L"{f01a9d53-3ff6-48d2-9f97-c8a7004be10c}";

std::string narrow(const std::wstring& w) {
    if (w.empty()) return std::string();
    // 设备描述基本是 ASCII + 少量符号，直接按 UTF-8 近似会乱码，这里保留原样由 UI 决定
    std::string s;
    s.reserve(w.size());
    for (wchar_t c : w) {
        if (c < 128) s.push_back(static_cast<char>(c));
        else s += "?";  // 非 ASCII 交给上层用宽字符接口读取
    }
    return s;
}

// 把 "@oem12.inf,%xxx%;Intel(R) AI Boost" 拆成 "Intel(R) AI Boost"
std::string deviceName(const std::wstring& desc) {
    std::wstring d = desc;
    size_t semi = d.find_last_of(L';');
    if (semi != std::wstring::npos) d = d.substr(semi + 1);
    // 去掉首尾空格
    size_t b = d.find_first_not_of(L" \t");
    size_t e = d.find_last_not_of(L" \t");
    if (b == std::wstring::npos) return std::string();
    return narrow(d.substr(b, e - b + 1));
}

std::wstring readSzW(HKEY h, const wchar_t* name) {
    wchar_t buf[512];
    DWORD type = 0, len = sizeof(buf);
    if (RegQueryValueExW(h, name, nullptr, &type, reinterpret_cast<LPBYTE>(buf), &len) != ERROR_SUCCESS)
        return std::wstring();
    if (type != REG_SZ && type != REG_EXPAND_SZ) return std::wstring();
    return std::wstring(buf);
}

unsigned readQword(HKEY h, const wchar_t* name) {
    DWORD type = 0, len = 0;
    BYTE buf[16] = {0};
    len = sizeof(buf);
    if (RegQueryValueExW(h, name, nullptr, &type, buf, &len) != ERROR_SUCCESS) return 0;
    if (type == REG_QWORD && len >= 8) {
        unsigned long long v = 0;
        std::memcpy(&v, buf, 8);
        return static_cast<unsigned>(v / (1024ull * 1024ull));
    }
    if (type == REG_DWORD && len >= 4) {
        unsigned v = 0;
        std::memcpy(&v, buf, 4);
        return v;  // 已是 MB
    }
    return 0;
}

std::string vendorOf(const std::wstring& hwid) {
    if (hwid.find(L"VEN_8086") != std::wstring::npos) return "Intel";
    if (hwid.find(L"VEN_1022") != std::wstring::npos) return "AMD";
    if (hwid.find(L"VEN_1002") != std::wstring::npos) return "AMD";
    if (hwid.find(L"VEN_10DE") != std::wstring::npos) return "NVIDIA";
    if (hwid.find(L"VEN_1414") != std::wstring::npos) return "Microsoft";
    if (hwid.find(L"VEN_5143") != std::wstring::npos) return "Qualcomm";
    return std::string();
}

} // namespace

AccelReport detectAccelerators() {
    AccelReport rep;

    HKEY root = nullptr;
    if (RegOpenKeyExW(HKEY_LOCAL_MACHINE, L"SYSTEM\\CurrentControlSet\\Enum\\PCI", 0,
                      KEY_READ | KEY_WOW64_64KEY, &root) != ERROR_SUCCESS) {
        rep.message = "无法读取 PCI 设备枚举（系统受限）";
        return rep;
    }

    DWORD subCount = 0;
    RegQueryInfoKeyW(root, nullptr, nullptr, nullptr, &subCount, nullptr, nullptr, nullptr,
                     nullptr, nullptr, nullptr, nullptr);

    for (DWORD i = 0; i < subCount; ++i) {
        wchar_t venName[256];
        DWORD venLen = sizeof(venName);
        if (RegEnumKeyExW(root, i, venName, &venLen, nullptr, nullptr, nullptr, nullptr) !=
            ERROR_SUCCESS) {
            continue;
        }
        std::wstring ven(venName);

        HKEY venKey = nullptr;
        if (RegOpenKeyExW(root, venName, 0, KEY_READ | KEY_WOW64_64KEY, &venKey) != ERROR_SUCCESS)
            continue;

        // 每个 VEN 下有若干实例（0000、0001...）
        DWORD instCount = 0;
        RegQueryInfoKeyW(venKey, nullptr, nullptr, nullptr, &instCount, nullptr, nullptr, nullptr,
                         nullptr, nullptr, nullptr, nullptr);
        for (DWORD j = 0; j < instCount; ++j) {
            wchar_t instName[256];
            DWORD instLen = sizeof(instName);
            if (RegEnumKeyExW(venKey, j, instName, &instLen, nullptr, nullptr, nullptr, nullptr) !=
                ERROR_SUCCESS) {
                continue;
            }
            HKEY inst = nullptr;
            if (RegOpenKeyExW(venKey, instName, 0, KEY_READ | KEY_WOW64_64KEY, &inst) !=
                ERROR_SUCCESS) {
                continue;
            }

            std::wstring cls = readSzW(inst, L"ClassGUID");
            bool isNpu = !cls.empty() && _wcsicmp(cls.c_str(), kComputeClass) == 0;
            bool isGpu = !cls.empty() && _wcsicmp(cls.c_str(), kDisplayClass) == 0;

            if (isNpu || isGpu) {
                AccelDevice dev;
                std::wstring descW = readSzW(inst, L"DeviceDesc");
                dev.name = deviceName(descW);
                if (dev.name.empty()) dev.name = narrow(ven);
                dev.kind = isNpu ? "NPU" : "GPU";
                dev.npu = isNpu;
                dev.vendor = vendorOf(ven);
                dev.memoryMB = isGpu ? readQword(inst, L"HardwareInformation.qwMemorySize") : 0;

                // 驱动版本：ClassGUID 下的 Driver 值指向 Control\Class\{guid}\NNNN
                std::wstring drv = readSzW(inst, L"Driver");
                if (!drv.empty() && !cls.empty()) {
                    std::wstring path = L"SYSTEM\\CurrentControlSet\\Control\\Class\\";
                    path += cls;
                    path += L"\\";
                    path += drv;
                    HKEY dk = nullptr;
                    if (RegOpenKeyExW(HKEY_LOCAL_MACHINE, path.c_str(), 0,
                                      KEY_READ | KEY_WOW64_64KEY, &dk) == ERROR_SUCCESS) {
                        std::wstring ver = readSzW(dk, L"DriverVersion");
                        if (!ver.empty()) {
                            dev.driver.assign(reinterpret_cast<const char*>(ver.c_str()),
                                              ver.size());
                        }
                        RegCloseKey(dk);
                    }
                }

                if (isNpu) rep.npuPresent = true;
                else rep.gpuPresent = true;
                rep.devices.push_back(dev);
            }
            RegCloseKey(inst);
        }
        RegCloseKey(venKey);
    }
    RegCloseKey(root);

    rep.ok = true;
    rep.count = static_cast<unsigned>(rep.devices.size());
    if (rep.npuPresent) {
        rep.message = "检测到 NPU：可承接本地 AI 推理（语音转写、图像增强、模型推理可走低功耗路径）";
        rep.aiHint = "NPU 已就绪：后台 AI 任务可交给它，独显/核显留给游戏与渲染";
    } else if (rep.gpuPresent) {
        rep.message = "有 GPU 无 NPU：AI 任务走 GPU 或 CPU";
        rep.aiHint = "本机无 NPU，AI 负载交给 GPU 更划算";
    } else {
        rep.message = "未检测到独立加速器（可能是虚拟机或纯核显环境）";
        rep.aiHint = "按 CPU 通用路径运行";
    }
    return rep;
}

} // namespace xse
