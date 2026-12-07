using System;
using System.Collections.Generic;
using System.Windows;
using System.Windows.Controls;

namespace XseShell
{
    public partial class KernelPage : UserControl
    {
        private MainWindow _owner;

        public KernelPage()
        {
            InitializeComponent();
        }

        public void Initialize(MainWindow owner)
        {
            _owner = owner;
            Refresh();
            ShowBrute();
        }

        // ---------------- 读取 ----------------

        private void Refresh()
        {
            try
            {
                CpuMode.Text = Native3.Cpu3Mode();
                CpuDetail.Text = Native3.Cpu3Detail();

                var groups = new List<string>();
                int gc = Native3.xse_cpu3_group_count();
                for (int i = 0; i < gc; i++)
                {
                    uint phys = Native3.xse_cpu3_group_physical(i);
                    uint logi = Native3.xse_cpu3_group_logical(i);
                    uint mhz = Native3.xse_cpu3_group_mhz(i);
                    uint sets = Native3.xse_cpu3_group_cpusets(i);
                    string line = "· " + Native3.GroupKind(i) + "：物理核 " + phys +
                                  " / 逻辑 " + logi;
                    if (mhz > 0) line += " / " + mhz + " MHz";
                    if (sets > 0) line += " / CPU Sets " + sets;
                    groups.Add(line);
                }
                if (gc == 0) groups.Add("· 未能枚举核心分组，已按统一调度运行");
                CoreGroups.ItemsSource = groups;

                int lvl = Native3.xse_isa_level();
                IsaLevel.Text = "L" + lvl + " · " + Native3.IsaLevelName();
                IsaFeatures.Text = Native3.IsaFeatures();
                string limit = Native3.IsaLimit();
                IsaLimit.Text = string.IsNullOrEmpty(limit) ? "" : "限制：" + limit;

                Native3.xse_accel_scan();
                AccelMsg.Text = Native3.AccelMessage();
                var acc = new List<string>();
                int ac = Native3.xse_accel_count();
                for (int i = 0; i < ac; i++)
                {
                    string line = "· [" + Native3.AccelKind(i) + "] " + Native3.AccelName(i);
                    string vendor = Native3.AccelVendor(i);
                    if (!string.IsNullOrEmpty(vendor)) line += " · " + vendor;
                    acc.Add(line);
                }
                if (ac == 0) acc.Add("· 未发现独立加速器");
                AccelList.ItemsSource = acc;
                AccelHint.Text = Native3.AccelHint();

                HeadHint.Text = "看这台机器真实吃到了多少硬件能力，再决定要不要改。";
            }
            catch (Exception ex)
            {
                HeadHint.Text = "读取失败：" + ex.Message;
            }
        }

        // 把原始数值换成普通人能看懂的说法
        private static string ShowVal(string id, string raw)
        {
            if (string.IsNullOrEmpty(raw)) return raw;
            if (id == "net_throttle" && raw == "4294967295") return "关闭（不限速）";
            return raw;
        }

        private void ShowTune()
        {
            try
            {
                int total = Native3.xse_tune_step_count();
                var lines = new List<string>();
                for (int i = 0; i < total; i++)
                {
                    bool ok = Native3.xse_tune_step_ok(i) != 0;
                    string id = Native3.StepId(i);
                    string before = Native3.StepBefore(i);
                    string after = Native3.StepAfter(i);
                    string detail = Native3.StepDetail(i);
                    string line = (ok ? "✓ " : "✗ ") + id + "  " +
                                  ShowVal(id, before) + " → " + ShowVal(id, after);
                    if (!string.IsNullOrEmpty(detail)) line += " · " + detail;
                    lines.Add(line);
                }
                TuneSteps.ItemsSource = lines;
                TuneSummary.Text = Native3.TuneSummary();
            }
            catch (Exception ex)
            {
                TuneSummary.Text = "读取参数结果失败：" + ex.Message;
            }
        }

        // ---------------- 操作 ----------------

        private void ApplyLevel(int level)
        {
            if (Native.xse_is_elevated() == 0)
            {
                TuneSummary.Text = "需要管理员权限：关掉本程序，右键“以管理员身份运行”后再试。";
                TuneSteps.ItemsSource = new List<string>();
                return;
            }
            try
            {
                Native3.xse_tune_apply(level, 0);
                ShowTune();
            }
            catch (Exception ex)
            {
                TuneSummary.Text = "写入失败：" + ex.Message;
            }
        }

        private void OnDaily(object sender, RoutedEventArgs e) { ApplyLevel(1); }
        private void OnGame(object sender, RoutedEventArgs e) { ApplyLevel(2); }

        private void OnExtreme(object sender, RoutedEventArgs e)
        {
            ApplyLevel(3);
            TuneSummary.Text = (TuneSummary.Text ?? "") +
                               "　（极限档会锁高频，笔记本请留意温度）";
        }

        private void OnRevert(object sender, RoutedEventArgs e)
        {
            if (Native.xse_is_elevated() == 0)
            {
                TuneSummary.Text = "需要管理员权限才能回滚。";
                return;
            }
            try
            {
                Native3.xse_tune_revert();
                ShowTune();
            }
            catch (Exception ex)
            {
                TuneSummary.Text = "回滚失败：" + ex.Message;
            }
        }

        private void OnRefresh(object sender, RoutedEventArgs e)
        {
            Native3.xse_tune_query();
            ShowTune();
        }

        private void ShowBrute()
        {
            try
            {
                var lines = new List<string>();
                int n = Native3.xse_brute_step_count();
                for (int i = 0; i < n; i++)
                {
                    bool ok = Native3.xse_brute_step_ok(i) != 0;
                    bool skip = Native3.xse_brute_step_skipped(i) != 0;
                    string target = Native3.BruteStepTarget(i);
                    string before = Native3.BruteStepBefore(i);
                    string after = Native3.BruteStepAfter(i);
                    string detail = Native3.BruteStepDetail(i);
                    string line = (ok ? "✓ " : (skip ? "– " : "✗ ")) + target;
                    if (!string.IsNullOrEmpty(before)) line += "  " + before + " → " + after;
                    if (!string.IsNullOrEmpty(detail)) line += " · " + detail;
                    lines.Add(line);
                }
                BruteSteps.ItemsSource = lines;

                string state = Native3.xse_brute_enabled() != 0
                    ? (Native3.xse_brute_freq_active() != 0 ? "已开启 · 频率已锁定" : "已开启")
                    : "已关闭";
                string summary = Native3.BruteSummary();
                if (string.IsNullOrEmpty(summary)) summary = "还没有执行过";
                BruteSummary.Text = state + " · " + summary +
                                    "　游戏：" + Native3.BruteGameList();
            }
            catch (Exception ex)
            {
                BruteSummary.Text = "读取暴力模式状态失败：" + ex.Message;
            }
        }

        private void StartBrute(string mode)
        {
            if (Native.xse_is_elevated() == 0)
            {
                BruteSummary.Text = "需要管理员权限：关掉本程序，右键“以管理员身份运行”后再试。";
                return;
            }
            string warn = mode == "suspend"
                ? "深度挂起会把所有非游戏进程冻结（含浏览器/下载/聊天），只保留游戏与系统关键进程。\n\n确定开启？"
                : "开启后每 30 秒压制一次所有非游戏进程，并把 CPU/GPU/显存频率拉到上限。\n\n确定开启？";
            if (MessageBox.Show(warn, "暴力模式", MessageBoxButton.OKCancel,
                                MessageBoxImage.Warning) != MessageBoxResult.OK)
                return;
            try
            {
                Native3.xse_brute_enable(1, mode);
                ShowBrute();
            }
            catch (Exception ex)
            {
                BruteSummary.Text = "开启失败：" + ex.Message;
            }
        }

        private void OnBruteThrottle(object sender, RoutedEventArgs e) { StartBrute("throttle"); }
        private void OnBruteSuspend(object sender, RoutedEventArgs e) { StartBrute("suspend"); }

        private void OnBruteOnce(object sender, RoutedEventArgs e)
        {
            if (Native.xse_is_elevated() == 0)
            {
                BruteSummary.Text = "需要管理员权限才能压制进程与锁频。";
                return;
            }
            try
            {
                Native3.xse_brute_apply("throttle", 0);
                ShowBrute();
            }
            catch (Exception ex)
            {
                BruteSummary.Text = "执行失败：" + ex.Message;
            }
        }

        private void OnBruteOff(object sender, RoutedEventArgs e)
        {
            try
            {
                Native3.xse_brute_enable(0, "throttle");
                ShowBrute();
            }
            catch (Exception ex)
            {
                BruteSummary.Text = "关闭失败：" + ex.Message;
            }
        }

        private void OnBruteRefresh(object sender, RoutedEventArgs e) { ShowBrute(); }

        private void OnBack(object sender, RoutedEventArgs e)
        {
            if (_owner != null) _owner.HideKernelPanel();
        }
    }
}
