using System;
using System.Runtime.InteropServices;
using System.Text;

namespace XseShell
{
    // XSE 3.0 新增导出：核心分档 / 指令集 / 加速器 / 内核参数 / 一键提速。
    // 字符串仍然返回 IntPtr，由本类自行定长读取，避免 CoreCLR 误释放静态缓冲区。
    internal static class Native3
    {
        private const string Dll = "xse_core.dll";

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

        // ---------------- 核心分档 ----------------
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_cpu3_mode();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_cpu3_detail();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_cpu3_hybrid();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_cpu3_three_tier();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_cpu3_fallback();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_cpu3_cpusets_ok();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern uint xse_cpu3_total_logical();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_cpu3_group_count();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_cpu3_group_kind(int i);
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern uint xse_cpu3_group_physical(int i);
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern uint xse_cpu3_group_logical(int i);
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern uint xse_cpu3_group_mhz(int i);
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern uint xse_cpu3_group_cpusets(int i);

        internal static string Cpu3Mode() { return Str(xse_cpu3_mode()); }
        internal static string Cpu3Detail() { return Str(xse_cpu3_detail()); }
        internal static string GroupKind(int i) { return Str(xse_cpu3_group_kind(i)); }

        // ---------------- 指令集 ----------------
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_isa_level();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_isa_level_name();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_isa_features();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_isa_limit();

        internal static string IsaLevelName() { return Str(xse_isa_level_name()); }
        internal static string IsaFeatures() { return Str(xse_isa_features()); }
        internal static string IsaLimit() { return Str(xse_isa_limit()); }

        // ---------------- 加速器 ----------------
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_accel_scan();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_accel_npu();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_accel_count();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_accel_name(int i);
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_accel_kind(int i);
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_accel_vendor(int i);
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_accel_message();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_accel_hint();

        internal static string AccelName(int i) { return Str(xse_accel_name(i)); }
        internal static string AccelKind(int i) { return Str(xse_accel_kind(i)); }
        internal static string AccelVendor(int i) { return Str(xse_accel_vendor(i)); }
        internal static string AccelMessage() { return Str(xse_accel_message()); }
        internal static string AccelHint() { return Str(xse_accel_hint()); }

        // ---------------- 内核参数 ----------------
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_tune_apply(int level, int dryRun);
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_tune_revert();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_tune_query();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_has_tune_snapshot();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_tune_summary();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_tune_total();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_tune_applied();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_tune_failed();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_tune_skipped();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_tune_reboot();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_tune_step_count();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_tune_step_id(int i);
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_tune_step_ok(int i);
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_tune_step_before(int i);
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_tune_step_after(int i);
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_tune_step_detail(int i);

        internal static string TuneSummary() { return Str(xse_tune_summary()); }
        internal static string StepId(int i) { return Str(xse_tune_step_id(i)); }
        internal static string StepBefore(int i) { return Str(xse_tune_step_before(i)); }
        internal static string StepAfter(int i) { return Str(xse_tune_step_after(i)); }
        internal static string StepDetail(int i) { return Str(xse_tune_step_detail(i)); }

        // ---------------- 提速 ----------------
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_boost_process(int pid, int mode);
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_boost_system(int level);
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_boost_detail();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_boost_binding();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_boost_applied_count();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_boost_applied(int i);
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_boost_failed_count();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_boost_failed(int i);

        internal static string BoostDetail() { return Str(xse_boost_detail()); }
        internal static string BoostBinding() { return Str(xse_boost_binding()); }

        // ---------------- 暴力模式 ----------------
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_brute_apply(string mode, int dryRun);
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_brute_enable(int on, string mode);
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_brute_enabled();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_brute_freq_active();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_brute_summary();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_brute_games();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_brute_suppressed();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_brute_suspended();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_brute_failed();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_brute_game_list();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_brute_step_count();
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_brute_step_target(int i);
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_brute_step_before(int i);
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_brute_step_after(int i);
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern IntPtr xse_brute_step_detail(int i);
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_brute_step_ok(int i);
        [DllImport(Dll, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int xse_brute_step_skipped(int i);

        internal static string BruteSummary() { return Str(xse_brute_summary()); }
        internal static string BruteGameList() { return Str(xse_brute_game_list()); }
        internal static string BruteStepTarget(int i) { return Str(xse_brute_step_target(i)); }
        internal static string BruteStepBefore(int i) { return Str(xse_brute_step_before(i)); }
        internal static string BruteStepAfter(int i) { return Str(xse_brute_step_after(i)); }
        internal static string BruteStepDetail(int i) { return Str(xse_brute_step_detail(i)); }
    }
}
