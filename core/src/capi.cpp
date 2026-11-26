#include "xse/model.h"
#include "xse/preload.h"
#include "xse/router.h"
#include "xse/gpu.h"
#include "xse/affinity.h"
#include "xse/android.h"
#include "xse/power.h"

#include <windows.h>
#include <psapi.h>
#include <string>

namespace {

xse::PreloadResult g_lastPreload;
xse::LaunchResult g_lastLaunch;
xse::RouteReport g_route;
xse::SelfUsage g_self;
std::string g_gpuError;
std::string g_affinityError;
std::string g_adbMessage;
int g_adbOk = 0;

struct Snapshot {
    xse::Topology topo;
    xse::Capabilities caps;
    xse::Plan plan;
    std::string text;
    std::string json;
    bool ready = false;
};

Snapshot& state() {
    static Snapshot s;
    if (!s.ready) {
        s.topo = xse::detectTopology();
        s.caps = xse::detectCapabilities();
        s.plan = xse::buildPlan(s.topo, s.caps);
        s.text = xse::toText(s.topo, s.caps, s.plan);
        s.json = xse::toJson(s.topo, s.caps, s.plan);
        s.ready = true;
    }
    return s;
}

} // namespace

extern "C" {

__declspec(dllexport) const char* xse_report_text(void) { return state().text.c_str(); }
__declspec(dllexport) const char* xse_report_json(void) { return state().json.c_str(); }

__declspec(dllexport) int xse_vendor_id(void) {
    return static_cast<int>(state().topo.vendor);
}
__declspec(dllexport) const char* xse_brand(void) { return state().topo.brand.c_str(); }
__declspec(dllexport) unsigned xse_physical_cores(void) { return state().topo.physicalCores; }
__declspec(dllexport) unsigned xse_logical_cores(void) { return state().topo.logicalCores; }
__declspec(dllexport) unsigned xse_pcores(void) { return state().topo.pCores; }
__declspec(dllexport) unsigned xse_ecores(void) { return state().topo.eCores; }
__declspec(dllexport) unsigned xse_l3_instances(void) { return state().topo.l3Instances; }
__declspec(dllexport) unsigned xse_l3_kb(void) { return state().topo.l3SizeKB; }
__declspec(dllexport) int xse_hybrid(void) { return state().topo.hybrid ? 1 : 0; }
__declspec(dllexport) int xse_x3d(void) { return state().topo.x3d ? 1 : 0; }
__declspec(dllexport) int xse_avx2(void) { return state().topo.avx2 ? 1 : 0; }
__declspec(dllexport) unsigned xse_ram_mb(void) { return state().topo.ramMB; }

__declspec(dllexport) const char* xse_os_name(void) { return state().caps.osName.c_str(); }
__declspec(dllexport) const char* xse_os_version(void) { return state().caps.osVersion.c_str(); }
__declspec(dllexport) int xse_prefetch_available(void) {
    return state().caps.prefetchVirtualMemory ? 1 : 0;
}

__declspec(dllexport) int xse_tier(void) { return static_cast<int>(state().plan.tier); }
__declspec(dllexport) const char* xse_tier_name(void) {
    return xse::toString(state().plan.tier);
}

__declspec(dllexport) int xse_action_count(void) {
    return static_cast<int>(state().plan.actions.size());
}
__declspec(dllexport) const char* xse_action_id(int i) {
    if (i < 0 || i >= xse_action_count()) return "";
    return state().plan.actions[i].id.c_str();
}
__declspec(dllexport) const char* xse_action_title(int i) {
    if (i < 0 || i >= xse_action_count()) return "";
    return state().plan.actions[i].title.c_str();
}
__declspec(dllexport) const char* xse_action_mechanism(int i) {
    if (i < 0 || i >= xse_action_count()) return "";
    return state().plan.actions[i].mechanism.c_str();
}
__declspec(dllexport) const char* xse_action_risk(int i) {
    if (i < 0 || i >= xse_action_count()) return "";
    return xse::toString(state().plan.actions[i].risk);
}
__declspec(dllexport) int xse_action_default(int i) {
    if (i < 0 || i >= xse_action_count()) return 0;
    return state().plan.actions[i].enabledByDefault ? 1 : 0;
}
__declspec(dllexport) const char* xse_action_note(int i) {
    if (i < 0 || i >= xse_action_count()) return "";
    return state().plan.actions[i].note.c_str();
}

__declspec(dllexport) int xse_is_elevated(void) {
    HANDLE token = nullptr;
    if (!OpenProcessToken(GetCurrentProcess(), TOKEN_QUERY, &token)) return 0;
    TOKEN_ELEVATION elev = {};
    DWORD len = 0;
    bool ok = GetTokenInformation(token, TokenElevation, &elev, sizeof(elev), &len);
    CloseHandle(token);
    return (ok && elev.TokenIsElevated) ? 1 : 0;
}

__declspec(dllexport) int xse_preload_file(const char* utf8Path) {
    g_lastPreload = xse::preloadFile(utf8Path ? utf8Path : "");
    return g_lastPreload.ok ? 1 : 0;
}

__declspec(dllexport) int xse_preload_tree(const char* utf8Path, int depth) {
    g_lastPreload = xse::preloadWithDeps(utf8Path ? utf8Path : "", depth < 1 ? 1 : depth);
    return g_lastPreload.ok ? 1 : 0;
}

__declspec(dllexport) int xse_preload_files(void) {
    return g_lastPreload.files;
}

__declspec(dllexport) int xse_preload_deps(void) {
    return g_lastPreload.depsFound;
}

__declspec(dllexport) int xse_measure_launch(const char* utf8Path, int preloadFirst,
                                             int purgeStandby, unsigned timeoutMs) {
    g_lastLaunch = xse::measureLaunch(utf8Path ? utf8Path : "", preloadFirst != 0,
                                      purgeStandby != 0, timeoutMs);
    return g_lastLaunch.ok ? 1 : 0;
}

__declspec(dllexport) unsigned xse_launch_ms(void) {
    return g_lastLaunch.ms;
}

__declspec(dllexport) int xse_launch_ok(void) {
    return g_lastLaunch.ok ? 1 : 0;
}

__declspec(dllexport) int xse_launch_purged(void) {
    return g_lastLaunch.purged ? 1 : 0;
}

__declspec(dllexport) const char* xse_launch_message(void) {
    return g_lastLaunch.message.c_str();
}

__declspec(dllexport) const char* xse_preload_method(void) {
    return g_lastPreload.method.c_str();
}

__declspec(dllexport) unsigned long long xse_preload_bytes(void) {
    return g_lastPreload.bytes;
}

__declspec(dllexport) unsigned xse_preload_ms(void) {
    return g_lastPreload.ms;
}

__declspec(dllexport) const char* xse_preload_message(void) {
    return g_lastPreload.message.c_str();
}

__declspec(dllexport) int xse_route_sample(unsigned settleMs, int maxEntries) {
    g_route = xse::routeSample(settleMs, maxEntries);
    return static_cast<int>(g_route.entries.size());
}

__declspec(dllexport) int xse_route_scanned(void) { return g_route.scanned; }

__declspec(dllexport) int xse_route_gpu_available(void) { return g_route.gpuAvailable ? 1 : 0; }

__declspec(dllexport) const char* xse_route_message(void) { return g_route.message.c_str(); }

__declspec(dllexport) int xse_route_pid(int index) {
    if (index < 0 || index >= static_cast<int>(g_route.entries.size())) return 0;
    return g_route.entries[index].pid;
}

__declspec(dllexport) const char* xse_route_name(int index) {
    if (index < 0 || index >= static_cast<int>(g_route.entries.size())) return "";
    return g_route.entries[index].name.c_str();
}

__declspec(dllexport) const char* xse_route_path(int index) {
    if (index < 0 || index >= static_cast<int>(g_route.entries.size())) return "";
    return g_route.entries[index].path.c_str();
}
__declspec(dllexport) double xse_route_cpu(int index) {
    if (index < 0 || index >= static_cast<int>(g_route.entries.size())) return 0.0;
    return g_route.entries[index].cpuPercent;
}

__declspec(dllexport) double xse_route_gpu(int index) {
    if (index < 0 || index >= static_cast<int>(g_route.entries.size())) return 0.0;
    return g_route.entries[index].gpuPercent;
}

__declspec(dllexport) const char* xse_route_workload(int index) {
    if (index < 0 || index >= static_cast<int>(g_route.entries.size())) return "";
    return g_route.entries[index].workload.c_str();
}

__declspec(dllexport) int xse_vram_ok(void) { return g_route.vramOk ? 1 : 0; }

__declspec(dllexport) unsigned xse_vram_total_mb(void) { return g_route.vramTotalMB; }

__declspec(dllexport) unsigned xse_vram_used_mb(void) { return g_route.vramUsedMB; }

__declspec(dllexport) int xse_preload_data(const char* utf8Path, unsigned capMB) {
    g_lastPreload = xse::preloadDataFile(utf8Path ? utf8Path : "", capMB);
    return g_lastPreload.ok ? 1 : 0;
}
__declspec(dllexport) int xse_adb_available(void) {
    std::string path;
    bool ok = xse::adbAvailable(path);
    g_adbMessage = ok ? path : "PATH 上没有 adb.exe";
    return ok ? 1 : 0;
}

__declspec(dllexport) int xse_adb_devices(void) {
    xse::AdbResult r = xse::adbDevices();
    g_adbMessage = r.output;
    g_adbOk = r.ok ? 1 : 0;
    return g_adbOk;
}

__declspec(dllexport) int xse_adb_discover(void) {
    xse::AdbResult r = xse::adbDiscover();
    g_adbMessage = r.output.empty() ? "mDNS 没有发现无线调试服务（需 Android 11+ 且已开启无线调试）" : r.output;
    g_adbOk = r.ok ? 1 : 0;
    return g_adbOk;
}

__declspec(dllexport) int xse_adb_pair(const char* hostPort, const char* code) {
    xse::AdbResult r = xse::adbPair(hostPort ? hostPort : "", code ? code : "");
    g_adbMessage = r.output;
    g_adbOk = r.ok ? 1 : 0;
    return g_adbOk;
}
__declspec(dllexport) int xse_adb_connect(const char* hostPort) {
    xse::AdbResult r = xse::adbConnect(hostPort ? hostPort : "");
    g_adbMessage = r.output;
    g_adbOk = r.ok ? 1 : 0;
    return g_adbOk;
}

__declspec(dllexport) int xse_adb_optimize(int mask) {
    xse::AdbResult r = xse::adbOptimize(static_cast<unsigned>(mask));
    g_adbMessage = r.output;
    g_adbOk = r.ok ? 1 : 0;
    return g_adbOk;
}

__declspec(dllexport) const char* xse_adb_message(void) { return g_adbMessage.c_str(); }
__declspec(dllexport) int xse_cores_hybrid(void) { return xse::planCores().hybrid ? 1 : 0; }
__declspec(dllexport) unsigned xse_cores_p(void) { return xse::planCores().pLogical; }
__declspec(dllexport) unsigned xse_cores_e(void) { return xse::planCores().eLogical; }
__declspec(dllexport) const char* xse_cores_message(void) {
    static std::string msg;
    msg = xse::planCores().message;
    return msg.c_str();
}

__declspec(dllexport) int xse_cpusets_available(void) { return xse::planCpuSets().ok ? 1 : 0; }
__declspec(dllexport) unsigned xse_cpusets_p(void) { return xse::planCpuSets().pCount; }
__declspec(dllexport) unsigned xse_cpusets_e(void) { return xse::planCpuSets().eCount; }
__declspec(dllexport) const char* xse_cpusets_message(void) {
    static std::string msg;
    msg = xse::planCpuSets().message;
    return msg.c_str();
}

__declspec(dllexport) int xse_cpusets_apply(int pid, int foreground) {
    std::string err;
    bool ok = xse::applyCpuSets(pid, foreground != 0, err);
    g_affinityError = err;
    return ok ? 1 : 0;
}

__declspec(dllexport) int xse_cpusets_clear(int pid) {
    std::string err;
    bool ok = xse::clearCpuSets(pid, err);
    g_affinityError = err;
    return ok ? 1 : 0;
}

__declspec(dllexport) unsigned xse_cpusets_query(int pid) {
    std::string err;
    unsigned n = xse::queryCpuSetCount(pid, err);
    g_affinityError = err;
    return n;
}
__declspec(dllexport) int xse_mem_set(int pid, int priority) {
    std::string err;
    bool ok = xse::setMemoryPriority(pid, static_cast<unsigned>(priority), err);
    g_affinityError = err;
    return ok ? 1 : 0;
}

__declspec(dllexport) int xse_eco_set(int pid, int on) {
    std::string err;
    bool ok = xse::setEcoQos(pid, on != 0, err);
    g_affinityError = err;
    return ok ? 1 : 0;
}

__declspec(dllexport) int xse_eco_query(int pid) {
    std::string err;
    bool on = false;
    bool ok = xse::queryEcoQos(pid, on, err);
    g_affinityError = err;
    if (!ok) return -1;
    return on ? 1 : 0;
}
__declspec(dllexport) int xse_affinity_apply(int pid, int foreground) {
    std::string err;
    bool ok = xse::applyAffinity(pid, foreground != 0, err);
    g_affinityError = err;
    return ok ? 1 : 0;
}

__declspec(dllexport) int xse_affinity_restore(int pid) {
    std::string err;
    bool ok = xse::restoreAffinity(pid, err);
    g_affinityError = err;
    return ok ? 1 : 0;
}

__declspec(dllexport) const char* xse_affinity_error(void) { return g_affinityError.c_str(); }
__declspec(dllexport) const char* xse_route_kind(int index) {
    if (index < 0 || index >= static_cast<int>(g_route.entries.size())) return "";
    return g_route.entries[index].kind.c_str();
}

__declspec(dllexport) const char* xse_route_advice(int index) {
    if (index < 0 || index >= static_cast<int>(g_route.entries.size())) return "";
    return g_route.entries[index].advice.c_str();
}

__declspec(dllexport) int xse_set_gpu_preference(const char* utf8Path, int pref) {
    std::string err;
    bool ok = xse::setGpuPreference(utf8Path ? utf8Path : "", pref, &err);
    g_gpuError = ok ? "" : err;
    return ok ? 1 : 0;
}

__declspec(dllexport) int xse_gpu_pref_pid(int pid, int pref) {
    std::string err;
    bool ok = xse::setGpuPreferenceForPid(pid, pref, &err);
    g_gpuError = ok ? "" : err;
    return ok ? 1 : 0;
}

__declspec(dllexport) const char* xse_gpu_preference_error(void) {
    return g_gpuError.c_str();
}

__declspec(dllexport) int xse_route_apply(int pid, int mode) {
    std::string msg;
    bool ok = xse::applyRoute(pid, mode, &msg);
    g_gpuError = msg;
    return ok ? 1 : 0;
}

__declspec(dllexport) int xse_self_sample_placeholder(void) { return 0; }
__declspec(dllexport) void xse_self_sample(unsigned ms) {
    g_self = xse::measureSelf(ms);
}

__declspec(dllexport) double xse_self_cpu(void) { return g_self.cpuPercent; }

__declspec(dllexport) unsigned long long xse_self_mem_kb(void) { return g_self.workingSetKB; }

static std::string g_powerMessage;

__declspec(dllexport) int xse_power_set(int kind) {
    std::string err;
    bool ok = xse::setPowerPlan(kind, err);
    g_powerMessage = ok ? "电源计划已切换" : err;
    return ok ? 1 : 0;
}

__declspec(dllexport) int xse_power_query(void) {
    std::string err;
    int kind = xse::queryPowerPlan(err);
    g_powerMessage = err;
    return kind;
}

__declspec(dllexport) const char* xse_power_message(void) { return g_powerMessage.c_str(); }

static std::string g_powerName;

__declspec(dllexport) const char* xse_power_name(void) {
    std::string err;
    g_powerName = xse::activePowerPlanName(err);
    return g_powerName.c_str();
}

static std::string g_profileMessage;

__declspec(dllexport) int xse_trim_workingset(int pid) {
    HANDLE h = OpenProcess(PROCESS_QUERY_INFORMATION | PROCESS_SET_QUOTA, FALSE, static_cast<DWORD>(pid));
    if (!h) return 0;
    BOOL ok = EmptyWorkingSet(h);
    CloseHandle(h);
    return ok ? 1 : 0;
}

__declspec(dllexport) int xse_profile_apply(int pid, int kind) {
    std::string msg, err;
    int okCount = 0;
    bool eco = (kind == 4);
    bool pCore = (kind == 0 || kind == 2);
    if (xse::applyRoute(pid, eco ? 2 : 1, &msg)) okCount++;
    if (eco) {
        if (xse::applyAffinity(pid, false, err)) okCount++;
        if (xse::applyCpuSets(pid, false, err)) okCount++;
        if (xse::setEcoQos(pid, true, err)) okCount++;
    } else if (pCore) {
        if (xse::applyAffinity(pid, true, err)) okCount++;
        if (xse::applyCpuSets(pid, true, err)) okCount++;
        if (xse::setEcoQos(pid, false, err)) okCount++;
    } else {
        if (xse::restoreAffinity(pid, err)) okCount++;
        if (xse::clearCpuSets(pid, err)) okCount++;
        if (xse::setEcoQos(pid, false, err)) okCount++;
    }
    std::string memErr;
    if (xse::setMemoryPriority(pid, eco ? 2u : 5u, memErr)) okCount++;
    std::string gpuErr;
    if (xse::setGpuPreferenceForPid(pid, eco ? 0 : 2, &gpuErr)) okCount++;
    static const char* names[] = {"游戏", "剪辑/视频", "大模型", "3D/渲染", "办公/后台"};
    int idx = (kind >= 0 && kind <= 4) ? kind : 1;
    g_profileMessage = std::string("已应用「") + names[idx] + "」配置：" +
                       std::to_string(okCount) + "/6 项已生效（GPU 偏好下次启动该程序时生效）";
    return okCount;
}

__declspec(dllexport) const char* xse_profile_message(void) { return g_profileMessage.c_str(); }

} // extern "C"
