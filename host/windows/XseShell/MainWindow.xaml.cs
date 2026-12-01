using System;
using System.Collections.ObjectModel;
using System.Diagnostics;
using System.IO;
using System.Windows;
using System.Windows.Controls;

namespace XseShell
{
    public sealed class InfoItem
    {
        public string Key { get; set; }
        public string Value { get; set; }
    }

    public sealed class ActionItem
    {
        public string Id { get; set; }
        public string Title { get; set; }
        public string Mechanism { get; set; }
        public string Risk { get; set; }
        public string Note { get; set; }
        public string Support { get; set; }
        public bool Selected { get; set; }
    }

    public partial class MainWindow : Window
    {
        private readonly ObservableCollection<InfoItem> _info = new ObservableCollection<InfoItem>();
        private readonly ObservableCollection<ActionItem> _actions = new ObservableCollection<ActionItem>();
        private Executor _executor;
        private bool _elevated;

        public MainWindow()
        {
            InitializeComponent();

            InfoList.ItemsSource = _info;
            ActionList.ItemsSource = _actions;

            _executor = new Executor();
            _executor.Log += OnEngineLog;

            Loaded += OnLoaded;
        }

        private void OnLoaded(object sender, RoutedEventArgs e)
        {
            FillTopology();
            FillActions();

            _elevated = Native.xse_is_elevated() != 0;
            ElevationBar.Visibility = _elevated ? Visibility.Collapsed : Visibility.Visible;

            SubtitleText.Text = _elevated
                ? "系统性能引擎 · 管理员权限 · 存储与后台治理"
                : "系统性能引擎 · 普通权限 · 存储与后台治理";

            EnvText.Text = string.Format(
                "操作系统：{0} {1}\n运行时：{2}\n权限：{3}",
                Native.OsName(), Native.OsVersion(),
                DetectRuntime(), _elevated ? "管理员" : "普通用户");

            DataPathText.Text = "数据目录：" + _executor.DataDir;
            VersionText.Text = "XG SYSTEM ENGINE v2.2.0 · 存储与后台治理版 · Win7–Win11";

            InitFeatures();
        }

        private static string DetectRuntime()
        {
#if NET48
            return ".NET Framework 4.8（Win7/8.1 兼容产物）";
#else
            return ".NET " + Environment.Version.ToString(3);
#endif
        }

        private void FillTopology()
        {
            int vendor = Native.xse_vendor_id();
            string[] vendors = { "Unknow", "Intel", "AMD", "Qualcomm", "MediaTek", "Arm" };
            string vendorName = vendor >= 0 && vendor < vendors.Length ? vendors[vendor] : "Unknown";

            TierText.Text = Native.TierName();

            _info.Add(new InfoItem { Key = "处理器厂商", Value = vendorName });
            _info.Add(new InfoItem { Key = "处理器型号", Value = Native.Brand() });
            _info.Add(new InfoItem
            {
                Key = "核心配置",
                Value = string.Format("物理 {0} 核 / 逻辑 {1} 线程{2}",
                    Native.xse_physical_cores(), Native.xse_logical_cores(),
                    Native.xse_hybrid() != 0 ? " · 混合架构" : "")
            });
            _info.Add(new InfoItem
            {
                Key = "核心构成",
                Value = string.Format("P-core {0} / E-core {1}",
                    Native.xse_pcores(), Native.xse_ecores())
            });
            _info.Add(new InfoItem
            {
                Key = "三级缓存",
                Value = string.Format("{0} 个实例 · 单实例 {1} KB{2}",
                    Native.xse_l3_instances(), Native.xse_l3_kb(),
                    Native.xse_x3d() != 0 ? " · 3D V-Cache" : "")
            });
            _info.Add(new InfoItem
            {
                Key = "指令集",
                Value = Native.xse_avx2() != 0 ? "AVX2 可用" : "无 AVX2 · 走 SSE 基线"
            });
            _info.Add(new InfoItem
            {
                Key = "物理内存",
                Value = string.Format("{0} MB", Native.xse_ram_mb())
            });
            _info.Add(new InfoItem
            {
                Key = "预读能力",
                Value = Native.xse_prefetch_available() != 0
                    ? "PrefetchVirtualMemory 可用（工作集直填）"
                    : "仅顺序预读（Win7 降级路径）"
            });
            _info.Add(new InfoItem
            {
                Key = "策略档位",
                Value = Native.TierName()
            });
        }

        private void FillActions()
        {
            int count = Native.xse_action_count();
            for (int i = 0; i < count; i++)
            {
                string id = Native.ActionId(i);
                _actions.Add(new ActionItem
                {
                    Id = id,
                    Title = Native.ActionTitle(i),
                    Mechanism = Native.ActionMechanism(i),
                    Risk = Native.ActionRisk(i),
                    Note = Native.ActionNote(i),
                    Selected = Native.xse_action_default(i) != 0,
                    Support = IsImplemented(id) ? "已接入" : "待接入"
                });
            }
        }

        private static bool IsImplemented(string id)
        {
            switch (id)
            {
                case "power.boost":
                case "power.legacy":
                case "sched.pcore":
                case "sched.threadDirector":
                case "preload.pvm":
                case "preload.seq":
                case "preload.cap":
                    return true;
                default:
                    return false;
            }
        }

        private void OnEngineLog(string line)
        {
            Dispatcher.Invoke(() => { StatusText.Text = line; });
        }

        private void OnExecute(object sender, RoutedEventArgs e)
        {
            int applied = 0, skipped = 0;
            foreach (var item in _actions)
            {
                if (!item.Selected) continue;

                switch (item.Id)
                {
                    case "power.boost":
                    case "power.legacy":
                        _executor.ApplyPowerPlan();
                        applied++;
                        break;

                    case "sched.pcore":
                    case "sched.threadDirector":
                        _executor.BoostForeground();
                        applied++;
                        break;

                    default:
                        skipped++;
                        break;
                }
            }

            HintText.Text = string.Format("本次执行 {0} 项，未接入 {1} 项（改动已记录，可回滚）", applied, skipped);
            StatusText.Text = applied > 0 ? "执行完成" : "没有可执行的选中项";
        }

        private void OnRollback(object sender, RoutedEventArgs e)
        {
            string report = _executor.RollbackAll();
            HintText.Text = "回滚结果：" + report.Replace(Environment.NewLine, " / ");
            StatusText.Text = "回滚完成";
        }

        private void OnOpenLogs(object sender, RoutedEventArgs e)
        {
            try { Process.Start("explorer.exe", _executor.DataDir); }
            catch { }
        }

        private void OnRelaunchElevated(object sender, RoutedEventArgs e)
        {
            try
            {
                var psi = new ProcessStartInfo
                {
                    FileName = Process.GetCurrentProcess().MainModule.FileName,
                    UseShellExecute = true,
                    Verb = "runas"
                };
                Process.Start(psi);
                Application.Current.Shutdown();
            }
            catch
            {
                StatusText.Text = "提权被取消或失败";
            }
        }
    }
}




