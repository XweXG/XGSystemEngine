#include "xse/model.h"

#include <cstdio>
#include <sstream>
#include <iomanip>

namespace xse {

namespace {

std::string escapeJson(const std::string& s) {
    std::string out;
    out.reserve(s.size() + 8);
    for (char c : s) {
        switch (c) {
            case '"': out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\n': out += "\\n"; break;
            case '\r': out += "\\r"; break;
            case '\t': out += "\\t"; break;
            default:
                if (static_cast<unsigned char>(c) < 0x20) {
                    out += "\\u";
                    char buf[8];
                    std::snprintf(buf, sizeof(buf), "%04x", static_cast<unsigned>(c));
                    out += buf;
                } else {
                    out += c;
                }
        }
    }
    return out;
}

std::string boolStr(bool v) { return v ? "true" : "false"; }

} // namespace

std::string toText(const Topology& t, const Capabilities& c, const Plan& p) {
    std::ostringstream os;
    os << "========================================\n";
    os << " XG SYSTEM ENGINE  ·  拓扑与策略预演\n";
    os << "========================================\n\n";

    os << "[硬件拓扑]\n";
    os << "  厂商        : " << toString(t.vendor) << "\n";
    os << "  型号        : " << t.brand << "\n";
    os << "  物理核/逻辑 : " << t.physicalCores << " / " << t.logicalCores << "\n";
    os << "  核心构成    : P-core " << t.pCores << " / E-core " << t.eCores
       << (t.hybrid ? "（混合架构）" : "（非混合）") << "\n";
    os << "  L3          : " << t.l3Instances << " 个实例，单实例 "
       << t.l3SizeKB << " KB" << (t.x3d ? "（3D V-Cache）" : "") << "\n";
    os << "  指令集      : " << (t.avx2 ? "AVX2 可用" : "无 AVX2（走 SSE 基线）") << "\n";
    os << "  内存        : " << t.ramMB << " MB\n\n";

    os << "[系统能力]\n";
    os << "  系统        : " << c.osName << " " << c.osVersion << " (build " << c.osBuild << ")\n";
    os << "  预读 API    : " << (c.prefetchVirtualMemory ? "PrefetchVirtualMemory 可用" : "仅顺序预读降级") << "\n";
    os << "  Game Mode   : " << (c.gameMode ? "可用" : "不可用") << "\n\n";

    os << "[策略档位] " << toString(p.tier) << "\n\n";
    os << "[执行计划] 共 " << p.actions.size() << " 项\n";

    for (size_t i = 0; i < p.actions.size(); ++i) {
        const Action& a = p.actions[i];
        os << std::setw(2) << (i + 1) << ". [" << (a.enabledByDefault ? "默认开" : "需手动")
           << "][" << toString(a.risk) << "] " << a.title << "  (" << a.id << ")\n";
        os << "     机制: " << a.mechanism << "\n";
        if (!a.note.empty()) os << "     备注: " << a.note << "\n";
    }

    os << "\n[状态] 预演模式：未对系统做任何修改。\n";
    return os.str();
}

std::string toJson(const Topology& t, const Capabilities& c, const Plan& p) {
    std::ostringstream os;
    os << "{\n";
    os << "  \"product\": \"XG SYSTEM ENGINE\",\n";
    os << "  \"topology\": {\n";
    os << "    \"vendor\": \"" << vendorKey(t.vendor) << "\",\n";
    os << "    \"brand\": \"" << escapeJson(t.brand) << "\",\n";
    os << "    \"physicalCores\": " << t.physicalCores << ",\n";
    os << "    \"logicalCores\": " << t.logicalCores << ",\n";
    os << "    \"pCores\": " << t.pCores << ",\n";
    os << "    \"eCores\": " << t.eCores << ",\n";
    os << "    \"hybrid\": " << boolStr(t.hybrid) << ",\n";
    os << "    \"x3d\": " << boolStr(t.x3d) << ",\n";
    os << "    \"l3Instances\": " << t.l3Instances << ",\n";
    os << "    \"l3SizeKB\": " << t.l3SizeKB << ",\n";
    os << "    \"avx2\": " << boolStr(t.avx2) << ",\n";
    os << "    \"ramMB\": " << t.ramMB << "\n";
    os << "  },\n";

    os << "  \"capabilities\": {\n";
    os << "    \"os\": \"" << escapeJson(c.osName) << "\",\n";
    os << "    \"osVersion\": \"" << escapeJson(c.osVersion) << "\",\n";
    os << "    \"osBuild\": " << c.osBuild << ",\n";
    os << "    \"prefetchVirtualMemory\": " << boolStr(c.prefetchVirtualMemory) << ",\n";
    os << "    \"gameMode\": " << boolStr(c.gameMode) << "\n";
    os << "  },\n";

    os << "  \"plan\": {\n";
    os << "    \"tier\": \"" << toString(p.tier) << "\",\n";
    os << "    \"actions\": [\n";
    for (size_t i = 0; i < p.actions.size(); ++i) {
        const Action& a = p.actions[i];
        os << "      {\n";
        os << "        \"id\": \"" << escapeJson(a.id) << "\",\n";
        os << "        \"title\": \"" << escapeJson(a.title) << "\",\n";
        os << "        \"mechanism\": \"" << escapeJson(a.mechanism) << "\",\n";
        os << "        \"risk\": \"" << toString(a.risk) << "\",\n";
        os << "        \"enabledByDefault\": " << boolStr(a.enabledByDefault) << ",\n";
        os << "        \"note\": \"" << escapeJson(a.note) << "\"\n";
        os << "      }" << (i + 1 < p.actions.size() ? "," : "") << "\n";
    }
    os << "    ]\n";
    os << "  }\n";
    os << "}\n";
    return os.str();
}

} // namespace xse
