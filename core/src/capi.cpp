#include "xse/model.h"
#include "xse/preload.h"
#include "xse/router.h"
#include "xse/gpu.h"
#include "xse/affinity.h"
#include "xse/android.h"
#include "xse/power.h"
#include "xse/turbo3.h"
#include "xse/brute.h"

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
xse::BruteReport g_brute;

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


static xse::CpuProfile3 g_cpu3;
static xse::IsaMatrix g_isa;
static xse::AccelReport g_accel;
static xse::TuneReport g_tune;
static xse::BoostResult g_boost;
static bool g_cpu3Ready = false, g_isaReady = false, g_accelReady = false;

static void ensureCpu3() {
    if (!g_cpu3Ready) { g_cpu3 = xse::profileCpu3(); g_cpu3Ready = true; }
}
static void ensureIsa() {
    if (!g_isaReady) { g_isa = xse::detectIsa(); g_isaReady = true; }
}

__declspec(dllexport) const char* xse_cpu3_mode(void) { ensureCpu3(); return g_cpu3.mode.c_str(); }
__declspec(dllexport) const char* xse_cpu3_detail(void) { ensureCpu3(); return g_cpu3.detail.c_str(); }
__declspec(dllexport) int xse_cpu3_hybrid(void) { ensureCpu3(); return g_cpu3.hybrid ? 1 : 0; }
__declspec(dllexport) int xse_cpu3_three_tier(void) { ensureCpu3(); return g_cpu3.threeTier ? 1 : 0; }
__declspec(dllexport) int xse_cpu3_fallback(void) { ensureCpu3(); return g_cpu3.fallback ? 1 : 0; }
__declspec(dllexport) int xse_cpu3_cpusets_ok(void) { ensureCpu3(); return g_cpu3.cpuSetsOk ? 1 : 0; }
__declspec(dllexport) unsigned xse_cpu3_total_logical(void) { ensureCpu3(); return g_cpu3.totalLogical; }
__declspec(dllexport) int xse_cpu3_group_count(void) {
    ensureCpu3(); return static_cast<int>(g_cpu3.groups.size());
}
__declspec(dllexport) const char* xse_cpu3_group_kind(int i) {
    ensureCpu3();
    if (i < 0 || i >= static_cast<int>(g_cpu3.groups.size())) return "";
    return xse::toString(g_cpu3.groups[i].kind);
}
__declspec(dllexport) unsigned xse_cpu3_group_physical(int i) {
    ensureCpu3();
    if (i < 0 || i >= static_cast<int>(g_cpu3.groups.size())) return 0;
    return g_cpu3.groups[i].physical;
}
__declspec(dllexport) unsigned xse_cpu3_group_logical(int i) {
    ensureCpu3();
    if (i < 0 || i >= static_cast<int>(g_cpu3.groups.size())) return 0;
    return g_cpu3.groups[i].logical;
}
__declspec(dllexport) unsigned xse_cpu3_group_mhz(int i) {
    ensureCpu3();
    if (i < 0 || i >= static_cast<int>(g_cpu3.groups.size())) return 0;
    return g_cpu3.groups[i].maxMHz;
}
__declspec(dllexport) unsigned xse_cpu3_group_cpusets(int i) {
    ensureCpu3();
    if (i < 0 || i >= static_cast<int>(g_cpu3.groups.size())) return 0;
    return static_cast<unsigned>(g_cpu3.groups[i].cpuSetIds.size());
}

__declspec(dllexport) int xse_isa_level(void) { ensureIsa(); return static_cast<int>(g_isa.level); }
__declspec(dllexport) const char* xse_isa_level_name(void) { ensureIsa(); return g_isa.levelName.c_str(); }
__declspec(dllexport) const char* xse_isa_features(void) { ensureIsa(); return g_isa.features.c_str(); }
__declspec(dllexport) const char* xse_isa_limit(void) { ensureIsa(); return g_isa.limitReason.c_str(); }
__declspec(dllexport) int xse_isa_avx2(void) { ensureIsa(); return g_isa.avx2 ? 1 : 0; }
__declspec(dllexport) int xse_isa_avx512(void) { ensureIsa(); return g_isa.avx512f ? 1 : 0; }
__declspec(dllexport) int xse_isa_amx(void) { ensureIsa(); return (g_isa.amx_bf16 || g_isa.amx_int8) ? 1 : 0; }

__declspec(dllexport) int xse_accel_scan(void) {
    g_accel = xse::detectAccelerators();
    g_accelReady = true;
    return static_cast<int>(g_accel.count);
}
__declspec(dllexport) int xse_accel_npu(void) {
    if (!g_accelReady) { g_accel = xse::detectAccelerators(); g_accelReady = true; }
    return g_accel.npuPresent ? 1 : 0;
}
__declspec(dllexport) const char* xse_accel_message(void) {
    if (!g_accelReady) { g_accel = xse::detectAccelerators(); g_accelReady = true; }
    return g_accel.message.c_str();
}
__declspec(dllexport) const char* xse_accel_hint(void) {
    if (!g_accelReady) { g_accel = xse::detectAccelerators(); g_accelReady = true; }
    return g_accel.aiHint.c_str();
}
__declspec(dllexport) int xse_accel_count(void) {
    if (!g_accelReady) { g_accel = xse::detectAccelerators(); g_accelReady = true; }
    return static_cast<int>(g_accel.devices.size());
}
__declspec(dllexport) const char* xse_accel_name(int i) {
    if (!g_accelReady) { g_accel = xse::detectAccelerators(); g_accelReady = true; }
    if (i < 0 || i >= static_cast<int>(g_accel.devices.size())) return "";
    return g_accel.devices[i].name.c_str();
}
__declspec(dllexport) const char* xse_accel_kind(int i) {
    if (!g_accelReady) { g_accel = xse::detectAccelerators(); g_accelReady = true; }
    if (i < 0 || i >= static_cast<int>(g_accel.devices.size())) return "";
    return g_accel.devices[i].kind.c_str();
}
__declspec(dllexport) const char* xse_accel_vendor(int i) {
    if (!g_accelReady) { g_accel = xse::detectAccelerators(); g_accelReady = true; }
    if (i < 0 || i >= static_cast<int>(g_accel.devices.size())) return "";
    return g_accel.devices[i].vendor.c_str();
}
__declspec(dllexport) const char* xse_accel_driver(int i) {
    if (!g_accelReady) { g_accel = xse::detectAccelerators(); g_accelReady = true; }
    if (i < 0 || i >= static_cast<int>(g_accel.devices.size())) return "";
    return g_accel.devices[i].driver.c_str();
}
__declspec(dllexport) unsigned xse_accel_mem_mb(int i) {
    if (!g_accelReady) { g_accel = xse::detectAccelerators(); g_accelReady = true; }
    if (i < 0 || i >= static_cast<int>(g_accel.devices.size())) return 0;
    return g_accel.devices[i].memoryMB;
}

__declspec(dllexport) int xse_tune_apply(int level, int dryRun) {
    g_tune = xse::applyKernelTune(level, dryRun != 0);
    return g_tune.applied;
}
__declspec(dllexport) int xse_tune_revert(void) {
    g_tune = xse::revertKernelTune();
    return g_tune.applied;
}
__declspec(dllexport) int xse_tune_query(void) {
    g_tune = xse::queryKernelTune();
    return g_tune.total;
}
__declspec(dllexport) int xse_has_tune_snapshot(void) { return xse::hasTuneSnapshot() ? 1 : 0; }
__declspec(dllexport) const char* xse_tune_summary(void) { return g_tune.summary.c_str(); }
__declspec(dllexport) const char* xse_tune_profile(void) { return g_tune.profile.c_str(); }
__declspec(dllexport) int xse_tune_total(void) { return g_tune.total; }
__declspec(dllexport) int xse_tune_applied(void) { return g_tune.applied; }
__declspec(dllexport) int xse_tune_failed(void) { return g_tune.failed; }
__declspec(dllexport) int xse_tune_skipped(void) { return g_tune.skipped; }
__declspec(dllexport) int xse_tune_reboot(void) { return g_tune.reboot; }
__declspec(dllexport) int xse_tune_step_count(void) { return static_cast<int>(g_tune.steps.size()); }
__declspec(dllexport) const char* xse_tune_step_id(int i) {
    if (i < 0 || i >= static_cast<int>(g_tune.steps.size())) return "";
    return g_tune.steps[i].id.c_str();
}
__declspec(dllexport) int xse_tune_step_ok(int i) {
    if (i < 0 || i >= static_cast<int>(g_tune.steps.size())) return 0;
    return g_tune.steps[i].ok ? 1 : 0;
}
__declspec(dllexport) const char* xse_tune_step_before(int i) {
    if (i < 0 || i >= static_cast<int>(g_tune.steps.size())) return "";
    return g_tune.steps[i].before.c_str();
}
__declspec(dllexport) const char* xse_tune_step_after(int i) {
    if (i < 0 || i >= static_cast<int>(g_tune.steps.size())) return "";
    return g_tune.steps[i].after.c_str();
}
__declspec(dllexport) const char* xse_tune_step_detail(int i) {
    if (i < 0 || i >= static_cast<int>(g_tune.steps.size())) return "";
    return g_tune.steps[i].detail.c_str();
}
__declspec(dllexport) int xse_tune_step_reboot(int i) {
    if (i < 0 || i >= static_cast<int>(g_tune.steps.size())) return 0;
    return g_tune.steps[i].reboot ? 1 : 0;
}

__declspec(dllexport) int xse_boost_process(int pid, int mode) {
    g_boost = xse::boostProcess(pid, mode);
    return g_boost.ok ? 1 : 0;
}
__declspec(dllexport) int xse_boost_system(int level) {
    g_boost = xse::boostSystem(level);
    return g_boost.ok ? 1 : 0;
}
__declspec(dllexport) const char* xse_boost_detail(void) { return g_boost.detail.c_str(); }
__declspec(dllexport) const char* xse_boost_binding(void) { return g_boost.binding.c_str(); }
__declspec(dllexport) int xse_boost_applied_count(void) {
    return static_cast<int>(g_boost.applied.size());
}
__declspec(dllexport) const char* xse_boost_applied(int i) {
    if (i < 0 || i >= static_cast<int>(g_boost.applied.size())) return "";
    return g_boost.applied[i].c_str();
}
__declspec(dllexport) int xse_boost_failed_count(void) {
    return static_cast<int>(g_boost.failed.size());
}
__declspec(dllexport) const char* xse_boost_failed(int i) {
    if (i < 0 || i >= static_cast<int>(g_boost.failed.size())) return "";
    return g_boost.failed[i].c_str();
}

// ------------------------------------------------------------ 暴力模式

// 开启时确保常驻守护进程在跑，否则只有“开那一轮”生效，30 秒周期没人执行
static void ensureBruteDaemon() {
    HANDLE m = CreateMutexW(nullptr, TRUE, L"Local\\XGSystemEngineDaemon");
    bool running = (m != nullptr && GetLastError() == ERROR_ALREADY_EXISTS);
    if (m) { ReleaseMutex(m); CloseHandle(m); }
    if (running) return;
    wchar_t dll[MAX_PATH];
    HMODULE self = GetModuleHandleW(L"xse_core.dll");
    if (!self || !GetModuleFileNameW(self, dll, MAX_PATH)) return;
    std::wstring path(dll);
    size_t slash = path.find_last_of(L"\\/");
    if (slash == std::wstring::npos) return;
    std::wstring exe = path.substr(0, slash + 1) + L"xse_daemon.exe";
    if (GetFileAttributesW(exe.c_str()) == INVALID_FILE_ATTRIBUTES) return;
    STARTUPINFOW si;
    ZeroMemory(&si, sizeof(si));
    si.cb = sizeof(si);
    si.dwFlags = STARTF_USESHOWWINDOW;
    si.wShowWindow = SW_HIDE;
    PROCESS_INFORMATION pi;
    ZeroMemory(&pi, sizeof(pi));
    std::wstring cmd = L"\"" + exe + L"\" --interval 30";
    if (CreateProcessW(nullptr, const_cast<wchar_t*>(cmd.c_str()), nullptr, nullptr, FALSE,
                       DETACHED_PROCESS | CREATE_NEW_PROCESS_GROUP, nullptr, nullptr, &si, &pi)) {
        CloseHandle(pi.hThread);
        CloseHandle(pi.hProcess);
    }
}

__declspec(dllexport) int xse_brute_apply(const char* mode, int dryRun) {
    std::string m = (mode && std::string(mode) == "suspend") ? "suspend" : "throttle";
    xse::BruteConfig cfg;
    xse::bruteLoadConfig(cfg);
    g_brute = xse::applyBruteRound(m, dryRun != 0, cfg.requireGame);
    return g_brute.suppressed;
}

__declspec(dllexport) int xse_brute_enable(int on, const char* mode) {
    xse::BruteConfig cfg;
    xse::bruteLoadConfig(cfg);
    cfg.enabled = (on != 0);
    if (mode && *mode) cfg.mode = (std::string(mode) == "suspend") ? "suspend" : "throttle";
    if (!cfg.enabled) cfg.mode = "throttle";
    xse::bruteSaveConfig(cfg);
    if (cfg.enabled) {
        ensureBruteDaemon();
        g_brute = xse::applyBruteRound(cfg.mode, false, cfg.requireGame);
        return 1;
    }
    int resumed = 0;
    xse::bruteResumeAll(resumed);
    std::vector<xse::BruteStep> steps;
    std::string sum;
    xse::bruteFreqRestore(steps, sum);
    return resumed;
}

__declspec(dllexport) int xse_brute_enabled(void) { return xse::bruteEnabled() ? 1 : 0; }
__declspec(dllexport) int xse_brute_freq_active(void) { return xse::bruteFreqActive() ? 1 : 0; }
__declspec(dllexport) const char* xse_brute_summary(void) { return g_brute.summary.c_str(); }
__declspec(dllexport) int xse_brute_games(void) { return g_brute.gameCount; }
__declspec(dllexport) int xse_brute_suppressed(void) { return g_brute.suppressed; }
__declspec(dllexport) int xse_brute_suspended(void) { return g_brute.suspended; }
__declspec(dllexport) int xse_brute_failed(void) { return g_brute.failed; }
__declspec(dllexport) const char* xse_brute_game_list(void) { return g_brute.gameList.c_str(); }
__declspec(dllexport) int xse_brute_step_count(void) {
    return static_cast<int>(g_brute.steps.size());
}
__declspec(dllexport) const char* xse_brute_step_target(int i) {
    if (i < 0 || i >= static_cast<int>(g_brute.steps.size())) return "";
    return g_brute.steps[i].target.c_str();
}
__declspec(dllexport) const char* xse_brute_step_before(int i) {
    if (i < 0 || i >= static_cast<int>(g_brute.steps.size())) return "";
    return g_brute.steps[i].before.c_str();
}
__declspec(dllexport) const char* xse_brute_step_after(int i) {
    if (i < 0 || i >= static_cast<int>(g_brute.steps.size())) return "";
    return g_brute.steps[i].after.c_str();
}
__declspec(dllexport) const char* xse_brute_step_detail(int i) {
    if (i < 0 || i >= static_cast<int>(g_brute.steps.size())) return "";
    return g_brute.steps[i].detail.c_str();
}
__declspec(dllexport) int xse_brute_step_ok(int i) {
    if (i < 0 || i >= static_cast<int>(g_brute.steps.size())) return 0;
    return g_brute.steps[i].ok ? 1 : 0;
}
__declspec(dllexport) int xse_brute_step_skipped(int i) {
    if (i < 0 || i >= static_cast<int>(g_brute.steps.size())) return 0;
    return g_brute.steps[i].skipped ? 1 : 0;
}

} // extern "C"

