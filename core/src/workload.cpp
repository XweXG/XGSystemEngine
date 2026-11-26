#ifndef _WIN32_WINNT
#define _WIN32_WINNT 0x0601
#endif

#include "xse/workload.h"

#include <windows.h>
#include <pdh.h>
#include <pdhmsg.h>
#include <algorithm>
#include <string>
#include <vector>

namespace xse {

namespace {

std::string lowerCopy(const std::string& s) {
    std::string out = s;
    std::transform(out.begin(), out.end(), out.begin(), ::tolower);
    return out;
}

bool containsAny(const std::string& hay, const char* const* keys, size_t n) {
    for (size_t i = 0; i < n; ++i) {
        if (hay.find(keys[i]) != std::string::npos) return true;
    }
    return false;
}

// 取显存总量：注册表 HardwareInformation.qwMemorySize（支持 >4GB，DXGI 的 32 位字段会截断）
unsigned readVramTotalMB() {
    const wchar_t* kClass = L"SYSTEM\\CurrentControlSet\\Control\\Class\\"
                            L"{4d36e968-e325-11ce-bfc1-08002be10318}";
    HKEY root = nullptr;
    if (RegOpenKeyExW(HKEY_LOCAL_MACHINE, kClass, 0, KEY_READ, &root) != ERROR_SUCCESS) return 0;

    unsigned long long best = 0;
    for (DWORD i = 0; i < 32; ++i) {
        wchar_t sub[16];
        wsprintfW(sub, L"%04u", i);
        HKEY adapter = nullptr;
        if (RegOpenKeyExW(root, sub, 0, KEY_READ, &adapter) != ERROR_SUCCESS) continue;

        unsigned long long qw = 0;
        DWORD type = 0;
        DWORD size = sizeof(qw);
        if (RegQueryValueExW(adapter, L"HardwareInformation.qwMemorySize", nullptr, &type,
                             reinterpret_cast<BYTE*>(&qw), &size) == ERROR_SUCCESS &&
            type == REG_QWORD && qw > best) {
            best = qw;
        }
        RegCloseKey(adapter);
    }
    RegCloseKey(root);
    return static_cast<unsigned>(best / 1024 / 1024);
}

unsigned queryVramUsedMB() {
    PDH_HQUERY query = nullptr;
    PDH_HCOUNTER counter = nullptr;
    if (PdhOpenQueryW(nullptr, 0, &query) != ERROR_SUCCESS) return 0;

    if (PdhAddEnglishCounterW(query, L"\\GPU Adapter Memory(*)\\Dedicated Usage", 0, &counter) !=
        ERROR_SUCCESS) {
        PdhCloseQuery(query);
        return 0;
    }

    PdhCollectQueryData(query);

    DWORD bufSize = 0, count = 0;
    PDH_STATUS st = PdhGetFormattedCounterArrayW(counter, PDH_FMT_DOUBLE, &bufSize, &count, nullptr);
    if (st != PDH_MORE_DATA || bufSize == 0) {
        PdhCloseQuery(query);
        return 0;
    }

    std::vector<BYTE> buffer(bufSize);
    PDH_FMT_COUNTERVALUE_ITEM_W* items =
        reinterpret_cast<PDH_FMT_COUNTERVALUE_ITEM_W*>(buffer.data());
    st = PdhGetFormattedCounterArrayW(counter, PDH_FMT_DOUBLE, &bufSize, &count, items);
    PdhCloseQuery(query);
    if (st != ERROR_SUCCESS) return 0;

    double totalBytes = 0;
    for (DWORD i = 0; i < count; ++i) {
        if (items[i].FmtValue.CStatus != PDH_CSTATUS_VALID_DATA &&
            items[i].FmtValue.CStatus != PDH_CSTATUS_NEW_DATA) continue;
        double v = items[i].FmtValue.doubleValue;
        if (v > 0) totalBytes += v;
    }
    return static_cast<unsigned>(totalBytes / 1024 / 1024);
}

} // namespace

WorkloadTag detectWorkload(const std::string& name) {
    std::string n = lowerCopy(name);
    WorkloadTag tag;

    static const char* kLlm[] = {
        "ollama", "lmstudio", "lm-studio", "llama-cli", "llama-server", "llama.cpp",
        "koboldcpp", "text-generation", "vllm", "sglang", "tabby", "llama_cpp",
        "whisper", "faster-whisper", "comfyui", "stable-diffusion", "sd-webui",
        "invokeai", "diffusers", "xorbits", "chatglm", "qwen", "deepseek"
    };
    static const char* kVideo[] = {
        "premiere", "resolve", "vegas", "fusion", "after effects", "media encoder",
        "capcut", "jianying", "剪映", "ffmpeg", "handbrake", "obs", "shotcut",
        "kdenlive", "topaz"
    };
    static const char* kRender[] = {
        "blender", "cinema 4d", "c4d", "maya", "3ds max", "3dsmax", "houdini",
        "keyshot", "unreal", "ue4", "ue5", "unity", "d5 render", "twinmotion"
    };
    static const char* kGame[] = {
        "game", "steam", "valorant", "cs2", "csgo", "league", "genshin", "starrail",
        "wuthering", "deltaforce", "delta force", "black myth", "wukong", "cyberpunk",
        "elden", "minecraft", "roblox", "apex", "overwatch", "pubg"
    };

    if (containsAny(n, kLlm, sizeof(kLlm) / sizeof(kLlm[0]))) {
        tag.kind = WorkKind::Llm;
        tag.label = "本地大模型";
    } else if (containsAny(n, kVideo, sizeof(kVideo) / sizeof(kVideo[0]))) {
        tag.kind = WorkKind::Video;
        tag.label = "视频剪辑";
    } else if (containsAny(n, kRender, sizeof(kRender) / sizeof(kRender[0]))) {
        tag.kind = WorkKind::Render3D;
        tag.label = "三维渲染";
    } else if (containsAny(n, kGame, sizeof(kGame) / sizeof(kGame[0]))) {
        tag.kind = WorkKind::Game;
        tag.label = "游戏";
    }
    return tag;
}

std::string adviseWorkload(const WorkloadTag& tag, double corePct, double gpuPct,
                           const VramInfo& vram) {
    bool gpuIdle = gpuPct < 10.0;
    bool cpuBusy = corePct >= 40.0;
    double vramRatio = (vram.ok && vram.totalMB > 0)
        ? static_cast<double>(vram.usedMB) / vram.totalMB : 0.0;

    switch (tag.kind) {
    case WorkKind::Llm:
        if (vram.ok && vramRatio >= 0.85) {
            return "显存已接近打满（" + std::to_string(vram.usedMB) + " / " +
                   std::to_string(vram.totalMB) + " MB）：模型层被迫留在 CPU，"
                   "CPU 单干是结果不是原因。优先降量化（Q4→Q3）、减 offload 层数或换更小模型";
        }
        if (cpuBusy && gpuIdle) {
            return "大模型推理却在 CPU 上跑：把 GPU offload 层数调高（Ollama 的 num_gpu / "
                   "llama.cpp 的 -ngl），让矩阵乘落 GPU；CPU 只该负责采样与调度";
        }
        if (gpuPct >= 30.0) {
            return "推理已落在 GPU；若吞吐仍低，瓶颈多半在显存带宽或 batch 太小，"
                   "而不是 CPU 占用";
        }
        return "负载偏低，暂不需要调度；模型文件可先预热，减少首次加载的磁盘等待";
    case WorkKind::Video:
        if (cpuBusy && gpuIdle) {
            return "剪辑在 CPU 单干：软件内把导出编码器改成硬件（NVENC / QSV / AMF），"
                   "预览开启 GPU 加速；系统层把该程序首选 GPU 设为高性能。"
                   "CPU+GPU 拆分必须由软件内部完成，外部引擎无法替换其算管线";
        }
        if (gpuPct >= 30.0) {
            return "已由 GPU 承担解码/特效；若导出仍慢，检查是否仍在用软件编码（x264）";
        }
        return "当前负载不高；建议把素材与缓存目录放在同一块 SSD，减少解码等待";
    case WorkKind::Render3D:
        if (cpuBusy && gpuIdle) {
            return "渲染器仍在 CPU：Blender 切 Cycles 的 GPU（OptiX / CUDA / HIP），"
                   "Maya / Max 检查是否装了 GPU 渲染后端；CPU 只该做场景装配";
        }
        return "渲染负载已合理分配；显存不足时降采样或分块渲染，比加 CPU 更有效";
    case WorkKind::Game:
        if (gpuPct >= 30.0) return "GPU 主导，符合预期；帧率不稳时优先限制后台 I/O";
        if (cpuBusy) return "游戏在 CPU 单干：检查是否误用核显输出、是否开了软件渲染";
        return "占用低，不参与调度";
    default:
        return "";
    }
}

VramInfo queryVram() {
    VramInfo info;
    info.totalMB = readVramTotalMB();
    info.usedMB = queryVramUsedMB();
    if (info.totalMB > 0) {
        info.ok = true;
    } else {
        info.message = "读不到显存总量（虚拟机或无独显）";
    }
    return info;
}

} // namespace xse
