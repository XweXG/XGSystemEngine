#pragma once

#include <string>

namespace xse {

enum class WorkKind {
    Unknown = 0,
    Llm = 1,       // 本地大模型推理 / 训练
    Video = 2,     // 视频剪辑 / 转码
    Render3D = 3,  // 三维渲染 / 建模
    Game = 4
};

struct WorkloadTag {
    WorkKind kind = WorkKind::Unknown;
    std::string label;   // 中文标签
};

struct VramInfo {
    bool ok = false;
    unsigned totalMB = 0;
    unsigned usedMB = 0;
    std::string message;
};

WorkloadTag detectWorkload(const std::string& lowerName);

// 按工作负载给建议：显存是否成为瓶颈、该让 GPU 还是 CPU 干活
std::string adviseWorkload(const WorkloadTag& tag, double corePct, double gpuPct,
                           const VramInfo& vram);

VramInfo queryVram();

} // namespace xse
