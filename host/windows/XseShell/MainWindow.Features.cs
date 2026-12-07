using System;
using System.Collections.Generic;
using System.Collections.ObjectModel;
using System.ComponentModel;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using System.Threading;
using System.Windows;
using System.Windows.Input;
using System.Windows.Threading;
using Microsoft.Win32;

namespace XseShell
{
    public class ObservableObject : INotifyPropertyChanged
    {
        public event PropertyChangedEventHandler PropertyChanged;

        protected void Raise(string name)
        {
            var h = PropertyChanged;
            if (h != null) h(this, new PropertyChangedEventArgs(name));
        }
    }

    public sealed class AppEntry : ObservableObject
    {
        private bool _selected;
        private string _result = "尚未预读";

        public string Name { get; set; }
        public string Path { get; set; }

        public bool Selected
        {
            get { return _selected; }
            set { if (_selected != value) { _selected = value; Raise("Selected"); } }
        }

        public string Result
        {
            get { return _result; }
            set { if (_result != value) { _result = value; Raise("Result"); } }
        }
    }

    public sealed class ProcessEntry : ObservableObject
    {
        private bool _selected;

        public string Name { get; set; }
        public int Pid { get; set; }
        public long MemoryBytes { get; set; }
        public bool CanSelect { get; set; }
        public string ProtectedReason { get; set; }

        public string Detail
        {
            get
            {
                if (!string.IsNullOrEmpty(ProtectedReason))
                    return "PID " + Pid + " · 受保护（" + ProtectedReason + "）";
                return "PID " + Pid;
            }
        }

        public string Memory
        {
            get
            {
                double mb = MemoryBytes / 1024.0 / 1024.0;
                return mb >= 1024 ? string.Format("{0:F2} GB", mb / 1024.0) : string.Format("{0:F0} MB", mb);
            }
        }

        public bool Selected
        {
            get { return _selected; }
            set { if (_selected != value) { _selected = value; Raise("Selected"); } }
        }
    }

    public sealed class RouteItem
    {
        public string Name { get; set; }
        public int Pid { get; set; }
        public string Path { get; set; }
        public string Metrics { get; set; }
        public string Kind { get; set; }
        public string Workload { get; set; }
        public string Advice { get; set; }
    }

    public partial class MainWindow
    {
        private readonly ObservableCollection<AppEntry> _apps = new ObservableCollection<AppEntry>();
        private readonly ObservableCollection<RouteItem> _routes = new ObservableCollection<RouteItem>();
        private bool _featuresReady;
        private bool _applyingConfig;
        private XseConfig _cfg = new XseConfig();
        private DispatcherTimer _guardTimer;
        private DispatcherTimer _lowMemTimer;
        private DispatcherTimer _startupTrimTimer;
        private DispatcherTimer _daemonStatusTimer;
        private DateTime _lastUiActive = DateTime.Now;
        private DateTime _lastSuppressLog = DateTime.MinValue;

        [DllImport("user32.dll")]
        private static extern IntPtr GetForegroundWindow();

        [DllImport("user32.dll")]
        private static extern uint GetWindowThreadProcessId(IntPtr hWnd, out uint pid);

        private static readonly HashSet<string> ProtectedNames = new HashSet<string>(StringComparer.OrdinalIgnoreCase)
        {
            "system", "registry", "smss", "csrss", "wininit", "winlogon", "services", "lsass",
            "svchost", "explorer", "dwm", "sihost", "taskhostw", "runtimebroker", "fontdrvhost",
            "ctfmon", "searchhost", "shellexperiencehost", "startmenuexperiencehost",
            "textinputhost", "audiodg", "spoolsv", "msmpeng", "securityhealthservice",
            "securityhealthsystray", "nissrv", "wmiprvse", "dllhost",
            "chsisvr", "sogouinput", "qqpinyin", "baidupinyin", "wpscloudsvr",
            "wechat", "weixin", "qq", "tim", "dingtalk", "telegram", "whatsapp",
            "alipay", "taobao", "jd", "pdd",
            "vgc", "vgtray", "vgk", "easyanticheat", "easyanticheat_eos", "beservice",
            "battleye", "ace-guard", "acegame", "tenprotect", "tp3helper"
        };

        private void InitFeatures()
        {
            if (_featuresReady) return;
            _featuresReady = true;

            AppList.ItemsSource = _apps;
            RouteList.ItemsSource = _routes;
            try
            {
                uint p = Native.xse_cores_p();
                uint e2 = Native.xse_cores_e();
                CoreText.Text = Native.xse_cores_hybrid() != 0
                    ? string.Format("核心划分：P 核 {0} 线程 / E 核 {1} 线程 · {2}",
                        p, e2, Native.CoresMessage())
                    : "核心划分：非混合架构，全部视作 P 核 · 后台进程改用降优先级让路";
                if (Native.xse_cpusets_available() != 0)
                    CoreText.Text += string.Format(" · CPU Sets {0}/{1}", p, e2);
            }
            catch (Exception)
            {
                CoreText.Text = "核心划分：读取失败（核心库版本不匹配）";
            }
            _cfg = XseConfig.Load(_executor.DataDir);
            LoadApps();
            ApplyConfigToUi();
            SetupLowMemory();
            SetupDaemonPanel();
            BgPage.Initialize(_cfg, _executor.DataDir);
            StoragePage.Initialize(_executor.DataDir);
            SimplePage.Initialize(this, _cfg, _executor.DataDir);
            KernelView.Initialize(this);
            ApplySimpleMode();

            // 支持无人值守打开指定页：XSE_PANEL=kernel 直接进内核面板
            try
            {
                string panel = Environment.GetEnvironmentVariable("XSE_PANEL");
                if (!string.IsNullOrEmpty(panel) &&
                    panel.Trim().ToLowerInvariant() == "kernel")
                {
                    ShowKernelPanel();
                }
            }
            catch { }
            Closing += delegate { try { BgPage.Shutdown(); } catch { } };

            // 首次运行引导：等界面画完再弹，避免挡住首帧
            if (!_cfg.Configured)
            {
                Dispatcher.BeginInvoke(new Action(ShowWizard), DispatcherPriority.ApplicationIdle);
            }
            else
            {
                StartAutoPreload();
            }

            _guardTimer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(60) };
            _guardTimer.Tick += OnGuardTick;
            _guardTimer.Start();
            Dispatcher.BeginInvoke(new Action(GuardTickOnce), DispatcherPriority.Background);
        }

        // ---------- 普通用户模式 ----------

        public void SetSimpleMode(bool simple)
        {
            _cfg.SimpleMode = simple;
            _cfg.Save(_executor.DataDir);
            ApplySimpleMode();
            if (!simple) MainTabs.SelectedItem = OverviewTab;
        }

        public void ShowKernelPanel()
        {
            try
            {
                KernelTab.Visibility = Visibility.Visible;
                MainTabs.SelectedItem = KernelTab;
            }
            catch { }
        }

        public void HideKernelPanel()
        {
            try
            {
                KernelTab.Visibility = Visibility.Collapsed;
                MainTabs.SelectedItem = HomeTab;
            }
            catch { }
        }

        /// <summary>3.0 整机一键提速：内核参数 + 电源 + 自身调度，失败自动回退旧路径。</summary>
        public string KernelBoost(int level)
        {
            try
            {
                int ok = Native3.xse_boost_system(level);
                string detail = Native3.BoostDetail();
                if (ok == 0) return null;   // 交给调用方回退
                return detail;
            }
            catch
            {
                return null;
            }
        }

        private void OnToggleMode(object sender, RoutedEventArgs e)
        {
            SetSimpleMode(!_cfg.SimpleMode);
        }

        private void ApplySimpleMode()
        {
            bool simple = _cfg.SimpleMode;
            HomeTab.Visibility = simple ? Visibility.Visible : Visibility.Collapsed;
            OverviewTab.Visibility = simple ? Visibility.Collapsed : Visibility.Visible;
            OptimizeTab.Visibility = simple ? Visibility.Collapsed : Visibility.Visible;
            AppsTab.Visibility = simple ? Visibility.Collapsed : Visibility.Visible;
            BackgroundTab.Visibility = simple ? Visibility.Collapsed : Visibility.Visible;
            StorageTab.Visibility = simple ? Visibility.Collapsed : Visibility.Visible;
            RoutingTab.Visibility = simple ? Visibility.Collapsed : Visibility.Visible;
            AdbTab.Visibility = simple ? Visibility.Collapsed : Visibility.Visible;
            SettingsTab.Visibility = simple ? Visibility.Collapsed : Visibility.Visible;
            KernelTab.Visibility = Visibility.Collapsed;

            ModeButton.Content = simple ? "高级工具" : "回到简洁版";
            TitleText.Text = simple ? "XG 电脑助手" : "XG SYSTEM ENGINE";
            Title = simple ? "XG 电脑助手" : "XG SYSTEM ENGINE 3.0";
            SubtitleText.Text = simple ? "一键加速 · 清理空间 · 常用软件保护" : "系统性能引擎 · 拓扑识别与策略执行";
            TierCard.Visibility = simple ? Visibility.Collapsed : Visibility.Visible;
            BottomBar.Visibility = simple ? Visibility.Collapsed : Visibility.Visible;
            ElevationBar.Visibility = simple
                ? Visibility.Collapsed
                : (_elevated ? Visibility.Collapsed : Visibility.Visible);

            if (simple)
            {
                MainTabs.SelectedItem = HomeTab;
            }
            else if (MainTabs.SelectedItem == HomeTab || MainTabs.SelectedItem == null)
            {
                MainTabs.SelectedItem = OverviewTab;
            }
        }

        /// <summary>给简洁首页用：只做电源计划和前台优先，不假装“清内存=提速”。</summary>
        public string QuickBoost()
        {
            var done = new List<string>();
            var failed = new List<string>();

            // 3.0：先走内核级一次性提速（系统参数 + 电源 + 本进程调度）
            string kernel = KernelBoost(2);
            if (kernel != null)
            {
                _cfg.BackgroundAutoFreeze = true;
                _cfg.BackgroundAutoTidy = true;
                _cfg.Save(_executor.DataDir);
                return "已加速：电源、系统调度和前台优先级都调好了。改了 " +
                       kernel.Substring(kernel.IndexOf('：') + 1) +
                       "；想还原就进“内核面板”点恢复。";
            }

            try
            {
                _executor.ApplyPowerPlan();
                done.Add("电源计划");
            }
            catch (Exception ex) { failed.Add("电源计划（" + ex.Message + "）"); }

            try
            {
                _executor.BoostForeground();
                done.Add("前台程序优先");
            }
            catch (Exception ex) { failed.Add("前台优先（" + ex.Message + "）"); }

            _cfg.BackgroundAutoFreeze = true;
            _cfg.BackgroundAutoTidy = true;
            _cfg.Save(_executor.DataDir);

            if (done.Count > 0)
                return "已加速：" + string.Join("、", done.ToArray()) +
                       (failed.Count > 0 ? "；还有一项没生效，不影响使用" : "");
            if (!_elevated)
                return "这次没加速成功。关掉本程序后，右键选择“以管理员身份运行”再试。";
            return "这次没加速成功，可以稍后再试。";
        }

        // ---------- 配置与引导 ----------

        private void ApplyConfigToUi()
        {
            _applyingConfig = true;
            try
            {
            IntensityBox.SelectedIndex = _cfg.Intensity == "light" ? 0 : (_cfg.Intensity == "heavy" ? 2 : 1);
            AutoPreloadBox.IsChecked = _cfg.AutoPreload;
            AutoSuppressBox.IsChecked = _cfg.AutoSuppress;
            LowMemoryBox.IsChecked = _cfg.LowMemory;
            UsageText.Text = "使用频率：" + UsageProfile.Summarize(_cfg.Usage);
            PrefHint.Text = string.Format("常用 {0} 个 · 不需要 {1} 个", _cfg.Allow.Count, _cfg.Deny.Count);
            }
            finally { _applyingConfig = false; }
        }

        private void SetupLowMemory()
        {
            Activated += delegate { _lastUiActive = DateTime.Now; };
            StateChanged += delegate
            {
                if (WindowState == WindowState.Minimized) TrimUiIfIdle();
            };

            _lowMemTimer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(30) };
            _lowMemTimer.Tick += delegate { TrimUiIfIdle(); };
            _lowMemTimer.Start();

            _startupTrimTimer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(8) };
            _startupTrimTimer.Tick += delegate { _startupTrimTimer.Stop(); TrimUiIfIdle(true); };
            _startupTrimTimer.Start();
        }

        private void TrimUiIfIdle(bool force = false)
        {
            if (!_cfg.LowMemory) return;
            if (!_cfg.Configured) return; // 首启向导期间不回收，避免界面卡顿
            if (!force && WindowState != WindowState.Minimized &&
                (DateTime.Now - _lastUiActive).TotalSeconds < 5) return;
            try
            {
                long ws = Process.GetCurrentProcess().WorkingSet64;
                if (ws < 40L * 1024 * 1024) return; // 已经很小就不折腾
                Native.TrimSelf();
            }
            catch { }
        }

        // ---------- 引擎守护（开机自启） ----------

        private const string DaemonRunKey = @"Software\Microsoft\Windows\CurrentVersion\Run";
        private const string DaemonRunValue = "XGSystemEngineDaemon";

        private string DaemonPath { get { return Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "xse_daemon.exe"); } }
        private string DaemonStatusPath { get { return Path.Combine(_executor.DataDir, "daemon-status.txt"); } }

        private string DaemonArgs()
        {
            return string.Format("--auto --boost --power-auto --auto-profile \"{0}\" --trim-mem 85 --status \"{1}\" --interval 30",
                                 XseConfig.FileFor(_executor.DataDir), DaemonStatusPath);
        }

        private void SetupDaemonPanel()
        {
            RefreshDaemonState();
            _daemonStatusTimer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(15) };
            _daemonStatusTimer.Tick += delegate { RefreshDaemonState(); };
            _daemonStatusTimer.Start();
        }

        private int DaemonProcessCount()
        {
            try { return Process.GetProcessesByName("xse_daemon").Length; }
            catch { return 0; }
        }

        private bool DaemonAutoStartEnabled()
        {
            try
            {
                using (var key = Registry.CurrentUser.OpenSubKey(DaemonRunKey, false))
                {
                    if (key == null) return false;
                    return key.GetValue(DaemonRunValue) != null;
                }
            }
            catch { return false; }
        }

        private string ReadDaemonSummary()
        {
            try
            {
                if (!File.Exists(DaemonStatusPath)) return "尚未收到守护心跳（启动后一轮内写入）";
                var map = new Dictionary<string, string>();
                foreach (string raw in File.ReadAllLines(DaemonStatusPath))
                {
                    int eq = raw.IndexOf('=');
                    if (eq <= 0) continue;
                    map[raw.Substring(0, eq).Trim()] = raw.Substring(eq + 1).Trim();
                }
                double cpu; double.TryParse(map.ContainsKey("cpu") ? map["cpu"] : "0",
                    System.Globalization.NumberStyles.Float,
                    System.Globalization.CultureInfo.InvariantCulture, out cpu);
                int wsKB; int.TryParse(map.ContainsKey("ws_kb") ? map["ws_kb"] : "0", out wsKB);
                int mem; int.TryParse(map.ContainsKey("mem_load") ? map["mem_load"] : "0", out mem);
                int boosts; int.TryParse(map.ContainsKey("boost_count") ? map["boost_count"] : "0", out boosts);
                string power = map.ContainsKey("power") ? map["power"] : "未知";
                string last = map.ContainsKey("last_boost") ? map["last_boost"] : "-";
                string updated = map.ContainsKey("updated") ? map["updated"] : "-";
                string clock = updated.Length >= 19 ? updated.Substring(11) : updated;
                return string.Format("实时：CPU {0:0.00}% · {1:0.0}MB · 系统内存 {2}% · 已加速 {3} 次 · 电源 {4}\n最近加速：{5} · 心跳 {6}",
                    cpu, wsKB / 1024.0, mem, boosts, power, last, clock);
            }
            catch (Exception ex) { return "状态读取失败：" + ex.Message; }
        }

        private void RefreshDaemonState()
        {
            if (DaemonState == null) return;
            int n = DaemonProcessCount();
            DaemonState.Text = string.Format("开机自启：{0} · 守护进程：{1}",
                DaemonAutoStartEnabled() ? "已启用" : "未启用",
                n > 0 ? ("运行中（" + n + " 个）") : "未运行");
            if (n > 0) DaemonState.Text += "\n" + ReadDaemonSummary();
        }

        private void OnDaemonEnable(object sender, RoutedEventArgs e)
        {
            if (!File.Exists(DaemonPath))
            {
                DaemonState.Text = "找不到 xse_daemon.exe，请把守护程序放在主程序同目录";
                return;
            }
            try
            {
                using (var key = Registry.CurrentUser.CreateSubKey(DaemonRunKey))
                {
                    key.SetValue(DaemonRunValue, "\"" + DaemonPath + "\" " + DaemonArgs());
                }
                if (DaemonProcessCount() == 0) StartDaemonProcess();
                RefreshDaemonState();
            }
            catch (Exception ex) { DaemonState.Text = "写入开机自启失败：" + ex.Message; }
        }

        private void OnDaemonDisable(object sender, RoutedEventArgs e)
        {
            try
            {
                using (var key = Registry.CurrentUser.OpenSubKey(DaemonRunKey, true))
                {
                    if (key != null) key.DeleteValue(DaemonRunValue, false);
                }
                RefreshDaemonState();
            }
            catch (Exception ex) { DaemonState.Text = "删除开机自启失败：" + ex.Message; }
        }

        private void OnDaemonStart(object sender, RoutedEventArgs e)
        {
            if (DaemonProcessCount() > 0) { DaemonState.Text = "守护进程已在运行，不会重复启动"; return; }
            StartDaemonProcess();
            RefreshDaemonState();
        }

        private void StartDaemonProcess()
        {
            if (!File.Exists(DaemonPath))
            {
                DaemonState.Text = "找不到 xse_daemon.exe";
                return;
            }
            try
            {
                var psi = new ProcessStartInfo
                {
                    FileName = DaemonPath,
                    Arguments = DaemonArgs(),
                    CreateNoWindow = true,
                    UseShellExecute = false,
                    WorkingDirectory = AppDomain.CurrentDomain.BaseDirectory
                };
                Process.Start(psi);
            }
            catch (Exception ex) { DaemonState.Text = "启动守护失败：" + ex.Message; }
        }

        private void OnDaemonStop(object sender, RoutedEventArgs e)
        {
            int killed = 0;
            try
            {
                foreach (var p in Process.GetProcessesByName("xse_daemon"))
                {
                    try { p.Kill(); p.WaitForExit(3000); killed++; } catch { }
                    p.Dispose();
                }
            }
            catch { }
            DaemonState.Text = killed > 0 ? ("已停止 " + killed + " 个守护进程") : "没有运行中的守护进程";
            RefreshDaemonState();
        }

        private void OnDaemonRefresh(object sender, RoutedEventArgs e) { RefreshDaemonState(); }

        private void ShowWizard()
        {
            var w = new FirstRunWindow(_cfg);
            w.Owner = this;
            if (w.ShowDialog() == true)
            {
                _cfg.Save(_executor.DataDir);
                ApplyConfigToUi();
                _apps.Clear();
                foreach (var a in _cfg.Allow)
                {
                    _apps.Add(new AppEntry { Name = Path.GetFileNameWithoutExtension(a), Path = a, Result = "尚未预读" });
                }
                SaveApps();
                StartAutoPreload();
                StatusText.Text = "引导完成：已应用使用强度与名单";
            }
        }

        private void OnRerunWizard(object sender, RoutedEventArgs e)
        {
            ShowWizard();
        }

        private void OnIntensityChanged(object sender, System.Windows.Controls.SelectionChangedEventArgs e)
        {
            if (!_featuresReady || _applyingConfig) return;
            _cfg.Intensity = IntensityBox.SelectedIndex == 0 ? "light" : (IntensityBox.SelectedIndex == 2 ? "heavy" : "normal");
            _cfg.Save(_executor.DataDir);
            PrefHint.Text = "使用强度已更新为 " + _cfg.Intensity;
        }

        private void OnPreferenceChanged(object sender, RoutedEventArgs e)
        {
            if (!_featuresReady || _applyingConfig) return;
            _cfg.AutoPreload = AutoPreloadBox.IsChecked == true;
            _cfg.AutoSuppress = AutoSuppressBox.IsChecked == true;
            _cfg.LowMemory = LowMemoryBox.IsChecked == true;
            _cfg.Save(_executor.DataDir);
            PrefHint.Text = string.Format("自动预热 {0} · 自动压制 {1}",
                _cfg.AutoPreload ? "开" : "关", _cfg.AutoSuppress ? "开" : "关");
        }

        // ---------- 应用列表 ----------

        private string AppsFile()
        {
            return Path.Combine(_executor.DataDir, "apps.txt");
        }

        private void LoadApps()
        {
            try
            {
                if (!File.Exists(AppsFile())) return;
                foreach (var line in File.ReadAllLines(AppsFile()))
                {
                    string p = line.Trim();
                    if (p.Length == 0 || !File.Exists(p)) continue;
                    if (_apps.Any(a => string.Equals(a.Path, p, StringComparison.OrdinalIgnoreCase))) continue;
                    _apps.Add(new AppEntry { Name = Path.GetFileNameWithoutExtension(p), Path = p, Result = "尚未预读" });
                }
            }
            catch { }
        }

        private void SaveApps()
        {
            try
            {
                Directory.CreateDirectory(_executor.DataDir);
                File.WriteAllLines(AppsFile(), _apps.Select(a => a.Path).ToArray());
            }
            catch { }
        }

        private void OnAddApp(object sender, RoutedEventArgs e)
        {
            var dlg = new OpenFileDialog
            {
                Title = "选择要加速的程序",
                Filter = "可执行文件 (*.exe)|*.exe|所有文件 (*.*)|*.*"
            };
            if (dlg.ShowDialog() != true) return;

            string p = dlg.FileName;
            if (_apps.Any(a => string.Equals(a.Path, p, StringComparison.OrdinalIgnoreCase)))
            {
                AppHint.Text = "该程序已在列表中";
                return;
            }

            _apps.Add(new AppEntry { Name = Path.GetFileNameWithoutExtension(p), Path = p, Result = "尚未预读" });
            SaveApps();
            AppHint.Text = "已添加 " + Path.GetFileName(p);
        }

        private void OnRemoveApp(object sender, RoutedEventArgs e)
        {
            var targets = _apps.Where(a => a.Selected).ToList();
            if (targets.Count == 0) { AppHint.Text = "先勾选要移除的程序"; return; }

            foreach (var t in targets) _apps.Remove(t);
            SaveApps();
            AppHint.Text = string.Format("已移除 {0} 项", targets.Count);
        }

        private List<AppEntry> Targets(bool allWhenEmpty)
        {
            var targets = _apps.Where(a => a.Selected).ToList();
            if (targets.Count == 0 && allWhenEmpty) targets = _apps.ToList();
            return targets;
        }

        private void OnPreloadApps(object sender, RoutedEventArgs e)
        {
            var targets = Targets(true);
            if (targets.Count == 0) { AppHint.Text = "列表为空，先添加程序"; return; }

            Mouse.OverrideCursor = Cursors.Wait;
            int ok = 0;
            try
            {
                foreach (var app in targets)
                {
                    if (!File.Exists(app.Path)) { app.Result = "文件不存在或已移动"; continue; }

                    if (Native.xse_preload_file(app.Path) != 0)
                    {
                        app.Result = string.Format("主模块 {0:F1} MB · {1} ms · {2}",
                            Native.xse_preload_bytes() / 1024.0 / 1024.0, Native.xse_preload_ms(),
                            Native.PreloadMethod());
                        ok++;
                    }
                    else
                    {
                        string msg = Native.PreloadMessage();
                        app.Result = "未完成：" + (string.IsNullOrEmpty(msg) ? "未知原因" : msg);
                    }
                }
            }
            finally
            {
                Mouse.OverrideCursor = null;
            }

            AppHint.Text = string.Format("主模块预读 {0}/{1} 成功", ok, targets.Count);
            StatusText.Text = "预读完成";
        }

        private void OnPreloadTree(object sender, RoutedEventArgs e)
        {
            var targets = Targets(true);
            if (targets.Count == 0) { AppHint.Text = "列表为空，先添加程序"; return; }

            Mouse.OverrideCursor = Cursors.Wait;
            int ok = 0;
            try
            {
                foreach (var app in targets)
                {
                    if (!File.Exists(app.Path)) { app.Result = "文件不存在或已移动"; continue; }

                    if (Native.xse_preload_tree(app.Path, 2) != 0)
                    {
                        app.Result = string.Format("预热 {0} 个文件（依赖 {1}）· {2:F1} MB · {3} ms",
                            Native.xse_preload_files(), Native.xse_preload_deps(),
                            Native.xse_preload_bytes() / 1024.0 / 1024.0, Native.xse_preload_ms());
                        ok++;
                    }
                    else
                    {
                        string msg = Native.PreloadMessage();
                        app.Result = "未完成：" + (string.IsNullOrEmpty(msg) ? "未知原因" : msg);
                    }
                }
            }
            finally
            {
                Mouse.OverrideCursor = null;
            }

            AppHint.Text = string.Format("含依赖预热 {0}/{1} 成功", ok, targets.Count);
            StatusText.Text = "依赖预热完成";
        }

        private void OnMeasureLaunch(object sender, RoutedEventArgs e)
        {
            var targets = Targets(true);
            if (targets.Count == 0) { AppHint.Text = "先添加要测速的程序"; return; }
            var app = targets[0];

            if (!File.Exists(app.Path)) { AppHint.Text = "文件不存在"; return; }

            var confirm = MessageBox.Show(
                "将启动 " + app.Name + " 两次（一次清缓存直启、一次先预热再启），窗口一出现就立即结束该进程。" +
                "\n\n请先保存正在编辑的内容。非管理员无法清空缓存，结果仅供参考。\n\n继续？",
                "启动计时", MessageBoxButton.OKCancel, MessageBoxImage.Warning);
            if (confirm != MessageBoxResult.OK) return;

            bool elevated = _elevated;
            app.Result = "测速中…";
            AppHint.Text = "测速中，请勿操作该程序";

            var th = new Thread(() =>
            {
                bool purge = _elevated;
                Native.xse_measure_launch(app.Path, 0, purge ? 1 : 0, 20000);
                int coldOk = Native.xse_launch_ok();
                uint coldMs = Native.xse_launch_ms();
                string coldMsg = Native.LaunchMessage();
                bool coldPurged = Native.xse_launch_purged() != 0;

                Native.xse_measure_launch(app.Path, 1, purge ? 1 : 0, 20000);
                int warmOk = Native.xse_launch_ok();
                uint warmMs = Native.xse_launch_ms();
                string warmMsg = Native.LaunchMessage();

                Dispatcher.Invoke(new Action(() =>
                {
                    string text;
                    if (coldOk != 0 && warmOk != 0)
                    {
                        long delta = (long)warmMs - (long)coldMs;
                        text = string.Format("冷启 {0} ms → 预热后 {1} ms（{2}）{3}",
                            coldMs, warmMs,
                            delta <= 0 ? "快 " + (-delta) + " ms" : "慢 " + delta + " ms",
                            coldPurged ? "" : " · 未清缓存，仅参考");
                    }
                    else
                    {
                        text = string.Format("不可测：冷启 {0} / 预热 {1}",
                            coldOk != 0 ? coldMs + " ms" : coldMsg,
                            warmOk != 0 ? warmMs + " ms" : warmMsg);
                    }
                    app.Result = text;
                    AppHint.Text = "测速完成";
                    StatusText.Text = "启动计时完成";
                }));
            });
            th.IsBackground = true;
            th.Start();
        }

        // ---------- 自动预热 ----------

        private void StartAutoPreload()
        {
            if (!_cfg.AutoPreload || _cfg.Allow.Count == 0) return;

            var list = _cfg.Allow.ToList();
            var th = new Thread(() =>
            {
                int ok = 0;
                foreach (var path in list)
                {
                    try
                    {
                        if (!File.Exists(path)) continue;
                        if (Native.xse_preload_tree(path, 1) != 0) ok++;
                    }
                    catch { }
                }
                int finalOk = ok;
                Dispatcher.BeginInvoke(new Action(() =>
                {
                    PrefHint.Text = string.Format("启动预热 {0}/{1} 个常用程序", finalOk, list.Count);
                }));
            });
            th.IsBackground = true;
            th.Priority = ThreadPriority.BelowNormal;
            th.Start();
        }

        // ---------- 自动压制 ----------

        private void OnGuardTick(object sender, EventArgs e)
        {
            GuardTickOnce();
        }

        private void GuardTickOnce()
        {
            if (!_cfg.AutoSuppress || _cfg.Deny.Count == 0) return;
            if (DateTime.Now - _lastSuppressLog < TimeSpan.FromMinutes(1)) return;

            var denyNames = new HashSet<string>(
                _cfg.Deny.Select(p => Path.GetFileNameWithoutExtension(p)), StringComparer.OrdinalIgnoreCase);
            if (denyNames.Count == 0) return;

            uint fgPid = 0;
            IntPtr fg = GetForegroundWindow();
            if (fg != IntPtr.Zero) GetWindowThreadProcessId(fg, out fgPid);

            int selfId = Process.GetCurrentProcess().Id;
            int suppressed = 0;

            foreach (var p in Process.GetProcesses())
            {
                try
                {
                    if (p.Id == selfId || p.Id == (int)fgPid || p.Id <= 4) continue;
                    string name = p.ProcessName;
                    if (!denyNames.Contains(name)) continue;
                    if (ProtectedNames.Contains(name)) continue;
                    if (p.MainWindowHandle != IntPtr.Zero) continue; // 有可见窗口，可能正在用

                    p.Kill();
                    suppressed++;
                    AppendLog("auto-suppress " + name + " pid=" + p.Id);
                }
                catch { }
                finally
                {
                    try { p.Dispose(); } catch { }
                }
            }

            if (suppressed > 0)
            {
                _lastSuppressLog = DateTime.Now;
                StatusText.Text = string.Format("自动压制：关闭 {0} 个不需要的后台进程", suppressed);
            }
        }

        private void AppendLog(string line)
        {
            try
            {
                Directory.CreateDirectory(_executor.DataDir);
                File.AppendAllText(Path.Combine(_executor.DataDir, "engine.log"),
                    DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss") + "  " + line + Environment.NewLine);
            }
            catch { }
        }

        // ---------- 资源调度 ----------

        private void OnRouteSample(object sender, RoutedEventArgs e)
        {
            RouteHint.Text = "采样中（约 1.2 秒）…";
            var th = new Thread(() =>
            {
                int count = Native.xse_route_sample(1200, 25);
                var items = new List<RouteItem>();
                for (int i = 0; i < count; i++)
                {
                    items.Add(new RouteItem
                    {
                        Name = Native.RouteName(i),
                        Pid = Native.xse_route_pid(i),
                        Path = Native.RoutePath(i),
                        Metrics = string.Format("PID {0} · CPU {1:F0}% · GPU {2:F0}%",
                            Native.xse_route_pid(i), Native.xse_route_cpu(i), Native.xse_route_gpu(i)),
                        Kind = Native.RouteKind(i),
                        Workload = Native.RouteWorkload(i),
                        Advice = Native.RouteAdvice(i)
                    });
                }
                int gpuOk = Native.xse_route_gpu_available();
                string msg = Native.RouteMessage();

                Dispatcher.Invoke(new Action(() =>
                {
                    _routes.Clear();
                    foreach (var it in items) _routes.Add(it);
                    RouteHint.Text = string.Format("采样 {0} 条 · GPU 计数器{1}{2}",
                        items.Count, gpuOk != 0 ? "可用" : "不可用",
                        string.IsNullOrEmpty(msg) ? "" : " · " + msg);
                    VramText.Text = Native.xse_vram_ok() != 0
                        ? string.Format("显存 {0} / {1} MB（{2:F0}%）· 接近打满时大模型的层会被挤到 CPU，CPU 单干是结果不是原因",
                            Native.xse_vram_used_mb(), Native.xse_vram_total_mb(),
                            Native.xse_vram_total_mb() > 0
                                ? Native.xse_vram_used_mb() * 100.0 / Native.xse_vram_total_mb() : 0)
                        : "显存不可读（虚拟机或无独显）";
                    StatusText.Text = "资源采样完成";
                }));
            });
            th.IsBackground = true;
            th.Start();
        }

        private RouteItem SelectedRoute()
        {
            return RouteList.SelectedItem as RouteItem;
        }

        private void OnRouteYield(object sender, RoutedEventArgs e)
        {
            var item = SelectedRoute();
            if (item == null) { RouteHint.Text = "先在列表里选中一个进程"; return; }
            int ok = Native.xse_route_apply(item.Pid, 2);
            RouteHint.Text = Native.PreferenceError();
            StatusText.Text = ok != 0 ? "已让路：" + item.Name : "让路失败：" + item.Name;
        }

        private void OnRouteBoost(object sender, RoutedEventArgs e)
        {
            var item = SelectedRoute();
            if (item == null) { RouteHint.Text = "先在列表里选中一个进程"; return; }
            int ok = Native.xse_route_apply(item.Pid, 1);
            RouteHint.Text = Native.PreferenceError();
            StatusText.Text = ok != 0 ? "已加速：" + item.Name : "加速失败：" + item.Name;
        }

        private void OnPreloadModel(object sender, RoutedEventArgs e)
        {
            var dlg = new Microsoft.Win32.OpenFileDialog
            {
                Title = "选择模型权重或素材文件（单次上限 1GB）",
                Filter = "模型权重 (*.gguf;*.safetensors;*.bin;*.onnx;*.pt)|*.gguf;*.safetensors;*.bin;*.onnx;*.pt|所有文件 (*.*)|*.*"
            };
            if (dlg.ShowDialog(this) != true) return;

            string path = dlg.FileName;
            RouteHint.Text = "预热中…";
            var th = new Thread(() =>
            {
                int ok = Native.xse_preload_data(path, 1024);
                string method = Native.PreloadMethod();
                ulong bytes = Native.xse_preload_bytes();
                uint ms = Native.xse_preload_ms();
                string msg = Native.PreloadMessage();
                Dispatcher.Invoke(new Action(() =>
                {
                    RouteHint.Text = ok != 0
                        ? string.Format("已预热 {0:F0} MB · {1} ms · {2}", bytes / 1024.0 / 1024.0, ms, method)
                        : "预热失败：" + msg;
                    StatusText.Text = ok != 0 ? "模型/素材已进物理内存" : "预热失败";
                }));
            });
            th.IsBackground = true;
            th.Start();
        }

        private void OnRouteToE(object sender, RoutedEventArgs e)
        {
            var item = SelectedRoute();
            if (item == null) { RouteHint.Text = "先在列表里选中一个进程"; return; }
            int ok = Native.xse_affinity_apply(item.Pid, 0);
            RouteHint.Text = ok != 0 ? "已绑到 E 核：" + item.Name : Native.AffinityError();
            StatusText.Text = ok != 0 ? "后台进程已移出 P 核" : "绑定失败";
        }

        private void OnRouteToP(object sender, RoutedEventArgs e)
        {
            var item = SelectedRoute();
            if (item == null) { RouteHint.Text = "先在列表里选中一个进程"; return; }
            int ok = Native.xse_affinity_apply(item.Pid, 1);
            RouteHint.Text = ok != 0 ? "已绑到 P 核：" + item.Name : Native.AffinityError();
            StatusText.Text = ok != 0 ? "前台进程独占 P 核" : "绑定失败";
        }

        private void OnAffinityRestore(object sender, RoutedEventArgs e)
        {
            var item = SelectedRoute();
            if (item == null) { RouteHint.Text = "先在列表里选中一个进程"; return; }
            int ok = Native.xse_affinity_restore(item.Pid);
            RouteHint.Text = ok != 0 ? "已恢复全核：" + item.Name : Native.AffinityError();
            StatusText.Text = ok != 0 ? "亲和已恢复" : "恢复失败";
        }

        private void OnEcoOn(object sender, RoutedEventArgs e)
        {
            var item = SelectedRoute();
            if (item == null) { RouteHint.Text = "先在列表里选中一个进程"; return; }
            int ok = Native.EcoSet(item.Pid, true);
            RouteHint.Text = ok != 0 ? "已进入 EcoQoS（节能模式）：" + item.Name : Native.AffinityError();
            StatusText.Text = ok != 0 ? "后台进程已标为可降速" : "设置失败";
        }

        private void OnEcoOff(object sender, RoutedEventArgs e)
        {
            var item = SelectedRoute();
            if (item == null) { RouteHint.Text = "先在列表里选中一个进程"; return; }
            int ok = Native.EcoSet(item.Pid, false);
            RouteHint.Text = ok != 0 ? "已退出 EcoQoS：" + item.Name : Native.AffinityError();
            StatusText.Text = ok != 0 ? "已恢复正常调度" : "设置失败";
        }

        private void OnGpuPid(object sender, RoutedEventArgs e)
        {
            var item = SelectedRoute();
            if (item == null) { RouteHint.Text = "先在列表里选中一个进程"; return; }
            int ok = Native.xse_gpu_pref_pid(item.Pid, 2);
            RouteHint.Text = ok != 0
                ? "已写入高性能 GPU 偏好：" + item.Name + "（下次启动该程序生效）"
                : Native.PreferenceError();
            StatusText.Text = ok != 0 ? "GPU 偏好已更新" : "写入失败（需 Win10 1803+）";
        }

        // ---------- CPU Sets 软亲和 ----------

        private void OnCpuSetsE(object sender, RoutedEventArgs e)
        {
            var item = SelectedRoute();
            if (item == null) { RouteHint.Text = "先在列表里选中一个进程"; return; }
            int ok = Native.xse_cpusets_apply(item.Pid, 0);
            RouteHint.Text = ok != 0
                ? "CPU Sets 已绑 E 组（软亲和）：" + item.Name + " · 回读 " + Native.xse_cpusets_query(item.Pid) + " 个"
                : Native.CpuSetsMessage();
            StatusText.Text = ok != 0 ? "已限制到能效核" : "绑定失败";
        }

        private void OnCpuSetsP(object sender, RoutedEventArgs e)
        {
            var item = SelectedRoute();
            if (item == null) { RouteHint.Text = "先在列表里选中一个进程"; return; }
            int ok = Native.xse_cpusets_apply(item.Pid, 1);
            RouteHint.Text = ok != 0
                ? "CPU Sets 已绑 P 组（软亲和）：" + item.Name + " · 回读 " + Native.xse_cpusets_query(item.Pid) + " 个"
                : Native.CpuSetsMessage();
            StatusText.Text = ok != 0 ? "已优先到性能核" : "绑定失败";
        }

        private void OnCpuSetsClear(object sender, RoutedEventArgs e)
        {
            var item = SelectedRoute();
            if (item == null) { RouteHint.Text = "先在列表里选中一个进程"; return; }
            int ok = Native.xse_cpusets_clear(item.Pid);
            RouteHint.Text = ok != 0 ? "已清除 CPU Sets：" + item.Name : Native.CpuSetsMessage();
            StatusText.Text = ok != 0 ? "恢复系统默认调度" : "清除失败";
        }

        private void OnMemLow(object sender, RoutedEventArgs e) { SetMemPriority(2, "低"); }
        private void OnMemNormal(object sender, RoutedEventArgs e) { SetMemPriority(5, "普通"); }

        private void SetMemPriority(int priority, string label)
        {
            var item = SelectedRoute();
            if (item == null) { RouteHint.Text = "先在列表里选中一个进程"; return; }
            int ok = Native.xse_mem_set(item.Pid, priority);
            RouteHint.Text = ok != 0 ? "内存优先级已设为 " + label + "：" + item.Name : Native.AffinityError();
            StatusText.Text = ok != 0 ? "内存优先级已更新" : "设置失败（需 Win8 以上）";
        }

        // ---------- 一键工作负载配置 ----------

        private void OnTrimMemory(object sender, RoutedEventArgs e)
        {
            var item = SelectedRoute();
            if (item == null) { RouteHint.Text = "先在列表里选中一个进程"; return; }
            int ok = Native.xse_trim_workingset(item.Pid);
            RouteHint.Text = ok != 0 ? "已修剪工作集，物理内存归还系统：" + item.Name
                                     : "修剪失败（权限不足或进程已退出）";
            StatusText.Text = ok != 0 ? "内存已释放" : "释放失败";
        }

        private void ApplyProfile(int kind, string label)
        {
            var item = SelectedRoute();
            if (item == null) { RouteHint.Text = "先在列表里选中一个进程"; return; }
            int done = Native.xse_profile_apply(item.Pid, kind);
            RouteHint.Text = (done > 0 ? "" : "部分失败：") + Native.ProfileMessage() + " · " + item.Name;
            StatusText.Text = done > 0 ? ("已套用「" + label + "」配置") : "套用失败";
        }

        private void OnProfileGame(object sender, RoutedEventArgs e) { ApplyProfile(0, "游戏"); }
        private void OnProfileVideo(object sender, RoutedEventArgs e) { ApplyProfile(1, "剪辑"); }
        private void OnProfileLlm(object sender, RoutedEventArgs e) { ApplyProfile(2, "大模型"); }
        private void OnProfile3d(object sender, RoutedEventArgs e) { ApplyProfile(3, "3D"); }
        private void OnProfileOffice(object sender, RoutedEventArgs e) { ApplyProfile(4, "后台省电"); }

        private void OnPowerHigh(object sender, RoutedEventArgs e) { SetPower(1, "高性能"); }
        private void OnPowerBalanced(object sender, RoutedEventArgs e) { SetPower(2, "平衡"); }

        private void SetPower(int kind, string label)
        {
            int ok = Native.xse_power_set(kind);
            RouteHint.Text = ok != 0 ? "电源计划已切换为「" + label + "」" : Native.PowerMessage();
            StatusText.Text = ok != 0 ? "电源计划已更新" : "切换失败";
        }

        private void OnPowerStatus(object sender, RoutedEventArgs e)
        {
            int kind = Native.xse_power_query();
            string label = kind == 1 ? "高性能" : (kind == 2 ? "平衡" : (kind == 3 ? "节能" : "自定义"));
            string name = Native.PowerName();
            RouteHint.Text = "当前电源计划：" + label + (name.Length > 0 ? " · " + name : "");
        }

        // ---------- 安卓无线 ADB ----------

        private void RunAdb(Func<int> call, string busyText)
        {
            AdbLog.Text = busyText;
            var th = new Thread(() =>
            {
                int ok = call();
                string msg = Native.AdbMessage();
                Dispatcher.Invoke(new Action(() =>
                {
                    AdbLog.Text = msg;
                    StatusText.Text = ok != 0 ? "ADB 操作完成" : "ADB 操作失败";
                }));
            });
            th.IsBackground = true;
            th.Start();
        }

        private void OnAdbDiscover(object sender, RoutedEventArgs e)
        {
            AdbLog.Text = "正在用 mDNS 查找无线调试服务…";
            var th = new Thread(() =>
            {
                int ok = Native.xse_adb_discover();
                string msg = Native.AdbMessage();
                string found = null;
                foreach (var raw in (msg ?? "").Split('\n'))
                {
                    string line = raw.Trim();
                    if (line.Length == 0) continue;
                    if (line.IndexOf("_adb", StringComparison.OrdinalIgnoreCase) < 0) continue;
                    int sp = line.LastIndexOf(' ');
                    string tail = sp >= 0 ? line.Substring(sp + 1).Trim() : "";
                    if (tail.Contains(":") && !tail.Contains("_")) { found = tail; break; }
                }
                Dispatcher.Invoke(new Action(() =>
                {
                    AdbLog.Text = msg;
                    if (found != null)
                    {
                        AdbHost.Text = found;
                        StatusText.Text = "已发现无线调试：" + found;
                    }
                    else
                    {
                        StatusText.Text = ok != 0 ? "未发现可自动填的地址" : "发现失败";
                    }
                }));
            });
            th.IsBackground = true;
            th.Start();
        }

        private void OnAdbDevices(object sender, RoutedEventArgs e)
        {
            RunAdb(() => Native.xse_adb_devices(), "读取设备列表…");
        }

        private void OnAdbPair(object sender, RoutedEventArgs e)
        {
            string host = (AdbHost.Text ?? "").Trim();
            string code = (AdbCode.Text ?? "").Trim();
            if (host.Length == 0 || code.Length == 0)
            {
                AdbLog.Text = "配对需要两个值：配对端口地址（IP:端口）与六位配对码。";
                return;
            }
            RunAdb(() => Native.xse_adb_pair(host, code), "配对中…");
        }

        private void OnAdbConnect(object sender, RoutedEventArgs e)
        {
            string host = (AdbHost.Text ?? "").Trim();
            if (host.Length == 0) { AdbLog.Text = "先填 IP:调试端口"; return; }
            RunAdb(() => Native.xse_adb_connect(host), "连接中…");
        }

        private void OnAdbProbe(object sender, RoutedEventArgs e)
        {
            RunAdb(() => Native.xse_adb_optimize(0), "只读探查中…");
        }

        private void OnAdbApply(object sender, RoutedEventArgs e)
        {
            uint mask = 0;
            if (AdbOptAnim.IsChecked == true) mask |= 1u;
            if (AdbOptStandby.IsChecked == true) mask |= 2u;
            if (AdbOptBattery.IsChecked == true) mask |= 4u;
            if (AdbOptKill.IsChecked == true) mask |= 8u;
            if (AdbOptGovernor.IsChecked == true) mask |= 16u;
            if (mask == 0)
            {
                AdbLog.Text = "一项都没勾。勾选要执行的优化项，或直接点“只读探查”。";
                return;
            }
            RunAdb(() => Native.xse_adb_optimize((int)mask), "下发优化（mask " + mask + "）…");
        }

        private void OnRouteGpu(object sender, RoutedEventArgs e)
        {
            var item = SelectedRoute();
            if (item == null) { RouteHint.Text = "先在列表里选中一个进程"; return; }
            if (string.IsNullOrEmpty(item.Path))
            {
                RouteHint.Text = "拿不到该进程的可执行路径（权限不足）";
                return;
            }
            int ok = Native.xse_set_gpu_preference(item.Path, 2);
            RouteHint.Text = ok != 0
                ? "已把 " + item.Name + " 的首选 GPU 设为高性能（重启该程序生效）"
                : Native.PreferenceError();
        }

        // 后台生态页由 BackgroundPage 独立管理（分类、冻结、整理、崩溃恢复）。
    }
}
