using System;
using System.Runtime.InteropServices;
using System.Text;

namespace XseShell
{
    // 注意：字符串一律用 IntPtr 返回再手动转换。
    // 用 MarshalAs(LPStr) 直接返回 string 时，CoreCLR 会尝试释放该指针，
    // 而本引擎返回的是 DLL 内部静态缓冲区，释放它会造成堆损坏。
    internal static class Native
    {
        private const string Dll = "xse_core.dll";

        [DllImport("kernel32.dll")]
        private static extern IntPtr GetCurrentProcess();

        [DllImport("kernel32.dll")]
        private static extern bool IsProcessorFeaturePresent(uint feature);

        internal static bool HasAvx2()
        {
            try { return IsProcessorFeaturePresent(40); } catch { return false; }
        }

        [DllImport("psapi.dll")]
        private static extern bool EmptyWorkingSet(IntPtr hProcess);

        internal static bool TrimSelf() { return EmptyWorkingSet(GetCurrentProcess()); }

        private static string Str(IntPtr p)
        {
            if (p == IntPtr.Zero) return string.Empty;
            int len = 0;
            while (Marshal.ReadByte(p, len) != 0) len++;
            if (len == 0) return string.Empty;
            byte[] bytes = new byte[len];
            Marshal.Copy(p, bytes, 0, len);
            return Encoding.UTF8.GetString(bytes);
        }

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_vendor_id();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_brand();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern uint xse_physical_cores();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern uint xse_logical_cores();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern uint xse_pcores();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern uint xse_ecores();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern uint xse_l3_instances();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern uint xse_l3_kb();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_hybrid();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_x3d();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_avx2();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern uint xse_ram_mb();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_os_name();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_os_version();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_prefetch_available();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_tier();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_tier_name();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_action_count();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_action_id(int index);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_action_title(int index);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_action_mechanism(int index);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_action_risk(int index);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_action_default(int index);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_action_note(int index);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_is_elevated();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_preload_file(string utf8Path);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_preload_method();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern ulong xse_preload_bytes();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern uint xse_preload_ms();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_preload_message();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_preload_tree(string utf8Path, int depth);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_preload_files();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_preload_deps();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_measure_launch(string utf8Path, int preloadFirst, int purgeStandby, uint timeoutMs);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_launch_ok();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern uint xse_launch_ms();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_launch_purged();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_launch_message();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_route_sample(uint settleMs, int maxEntries);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_route_scanned();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_route_gpu_available();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_route_message();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_route_pid(int index);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_route_name(int index);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_route_path(int index);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern double xse_route_cpu(int index);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern double xse_route_gpu(int index);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_route_kind(int index);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_route_advice(int index);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_route_apply(int pid, int mode);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_set_gpu_preference(string utf8Path, int pref);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_gpu_pref_pid(int pid, int pref);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_gpu_preference_error();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern void xse_self_sample(uint ms);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern double xse_self_cpu();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern ulong xse_self_mem_kb();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_route_workload(int index);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_vram_ok();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern uint xse_vram_total_mb();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern uint xse_vram_used_mb();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_preload_data(string utf8Path, uint capMB);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_cores_hybrid();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern uint xse_cores_p();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern uint xse_cores_e();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_cores_message();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_affinity_apply(int pid, int foreground);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_affinity_restore(int pid);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_affinity_error();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_eco_set(int pid, int on);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_eco_query(int pid);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_adb_available();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_adb_devices();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_adb_discover();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_adb_connect(string hostPort);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_adb_pair(string hostPort, string code);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_adb_optimize(int apply);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_adb_message();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_cpusets_available();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern uint xse_cpusets_p();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern uint xse_cpusets_e();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_cpusets_message();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_cpusets_apply(int pid, int foreground);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_cpusets_clear(int pid);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern uint xse_cpusets_query(int pid);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_profile_apply(int pid, int kind);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_profile_message();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_trim_workingset(int pid);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_mem_set(int pid, int priority);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_power_set(int kind);

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_power_query();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_power_message();

        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_power_name();

        // 托管侧包装：统一做指针到字符串的转换
        internal static string Brand() { return Str(xse_brand()); }
        internal static string OsName() { return Str(xse_os_name()); }
        internal static string OsVersion() { return Str(xse_os_version()); }
        internal static string TierName() { return Str(xse_tier_name()); }
        internal static string ActionId(int i) { return Str(xse_action_id(i)); }
        internal static string ActionTitle(int i) { return Str(xse_action_title(i)); }
        internal static string ActionMechanism(int i) { return Str(xse_action_mechanism(i)); }
        internal static string ActionRisk(int i) { return Str(xse_action_risk(i)); }
        internal static string ActionNote(int i) { return Str(xse_action_note(i)); }
        internal static string PreloadMethod() { return Str(xse_preload_method()); }
        internal static string PreloadMessage() { return Str(xse_preload_message()); }
        internal static string LaunchMessage() { return Str(xse_launch_message()); }
        internal static string RouteName(int i) { return Str(xse_route_name(i)); }
        internal static string RoutePath(int i) { return Str(xse_route_path(i)); }
        internal static string RouteKind(int i) { return Str(xse_route_kind(i)); }
        internal static string RouteAdvice(int i) { return Str(xse_route_advice(i)); }
        internal static string RouteWorkload(int i) { return Str(xse_route_workload(i)); }
        internal static string CoresMessage() { return Str(xse_cores_message()); }
        internal static string AffinityError() { return Str(xse_affinity_error()); }
        internal static int EcoSet(int pid, bool on) { return xse_eco_set(pid, on ? 1 : 0); }
        internal static int EcoQuery(int pid) { return xse_eco_query(pid); }
        internal static string AdbMessage() { return Str(xse_adb_message()); }
        internal static string CpuSetsMessage() { return Str(xse_cpusets_message()); }
        internal static string ProfileMessage() { return Str(xse_profile_message()); }
        internal static string PowerMessage() { return Str(xse_power_message()); }
        internal static string PowerName() { return Str(xse_power_name()); }
        internal static string RouteMessage() { return Str(xse_route_message()); }
        internal static string PreferenceError() { return Str(xse_gpu_preference_error()); }
    }
}
