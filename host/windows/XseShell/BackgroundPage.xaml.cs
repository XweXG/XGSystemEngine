using System;
using System.Collections.Generic;
using System.Collections.ObjectModel;
using System.ComponentModel;
using System.Linq;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Media;
using System.Windows.Media.Animation;
using System.Windows.Threading;

namespace XseShell
{
    public partial class BackgroundPage : UserControl
    {
        private BackgroundCenter _center;
        private XseConfig _cfg;
        private string _dataDir;
        private DispatcherTimer _timer;
        private readonly ObservableCollection<BackgroundItem> _view = new ObservableCollection<BackgroundItem>();
        private List<BackgroundItem> _all = new List<BackgroundItem>();
        private string _filter = "all";
        private bool _scanning;
        private bool _sync;
        private int _lastFrozenPass;
        private DateTime _lastScan = DateTime.MinValue;

        public BackgroundPage()
        {
            InitializeComponent();
            BgList.ItemsSource = _view;
            _view.CollectionChanged += delegate { UpdateSelectionText(); };
        }

        public void Initialize(XseConfig cfg, string dataDir)
        {
            _cfg = cfg;
            _dataDir = dataDir;
            if (_center != null) _center.Dispose();
            _center = new BackgroundCenter();
            _center.Initialize(dataDir);
            ApplyConfigToUi();
            StartIfReady();
        }

        public void Shutdown()
        {
            try { if (_timer != null) _timer.Stop(); } catch { }
            try { if (_center != null) _center.Dispose(); } catch { }
        }

        private void StartIfReady()
        {
            if (_cfg == null || _center == null) return;
            if (_timer != null) return;

            _timer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(CpuProfile.ScanSeconds) };
            _timer.Tick += delegate { Scan(); };
            _timer.Start();
            Scan();
        }

        private void OnLoaded(object sender, RoutedEventArgs e)
        {
            // 轻量入场动画，避免整页硬切
            var transform = new TranslateTransform(0, 8);
            RenderTransform = transform;
            var fade = new DoubleAnimation(0, 1, TimeSpan.FromMilliseconds(180));
            var move = new DoubleAnimation(8, 0, TimeSpan.FromMilliseconds(220));
            BeginAnimation(OpacityProperty, fade);
            transform.BeginAnimation(TranslateTransform.YProperty, move);
            StartIfReady();
        }

        private void OnUnloaded(object sender, RoutedEventArgs e)
        {
            // Tab 切换会触发 Unloaded，但不能在这里解冻；由 MainWindow 关闭时统一 Shutdown。
        }

        private void ApplyConfigToUi()
        {
            if (_cfg == null) return;
            _sync = true;
            try
            {
                AutoFreezeCheck.IsChecked = _cfg.BackgroundAutoFreeze;
                AutoTidyCheck.IsChecked = _cfg.BackgroundAutoTidy;
                SelectChip(IdleChips, _cfg.BackgroundIdleMinutes.ToString());
                SelectChip(PolicyChips, _cfg.BackgroundPreset);
                IdleValueText.Text = _cfg.BackgroundIdleMinutes + " 分钟";
                UpdateMasterState();
                PolicyHint.Text = "常用白名单 " + (_cfg.Allow.Count + _cfg.BgKeep.Count) +
                    " 个 · 自动识别近期高频应用\nXSE 自身不进入清理；退出或重启会自动恢复冻结";
            }
            finally { _sync = false; }
        }

        private static void SelectChip(WrapPanel panel, string tag)
        {
            if (panel == null) return;
            foreach (var obj in panel.Children)
            {
                var chip = obj as ToggleButton;
                if (chip != null)
                    chip.IsChecked = string.Equals(Convert.ToString(chip.Tag), tag, StringComparison.OrdinalIgnoreCase);
            }
        }

        private void Scan()
        {
            if (_center == null || _cfg == null || _scanning) return;
            _scanning = true;
            try
            {
                var result = _center.Scan(_cfg, _cfg.BackgroundAutoFreeze);
                _all = result.Items;
                _lastScan = DateTime.Now;
                _lastFrozenPass = result.FrozenThisPass;
                RebuildView();
                ApplyStats(result);
                if (result.FrozenThisPass > 0)
                    BgStatus.Text = string.Format("自动托管冻结 {0} 个深度后台 · 可随时恢复", result.FrozenThisPass);
                else
                    BgStatus.Text = result.Message;
                BgHint.Text = "最后扫描 " + _lastScan.ToString("HH:mm:ss");
            }
            catch (Exception ex)
            {
                BgStatus.Text = "后台扫描失败：" + ex.Message;
            }
            finally { _scanning = false; }
        }

        private void ApplyStats(BackgroundScanResult result)
        {
            TotalText.Text = result.BackgroundCount.ToString();
            TotalSub.Text = "共扫描 " + result.ProcessCount + " 个进程";
            FreezableText.Text = _all.Count(x => x.CanFreeze).ToString();
            FreezableSub.Text = "当前安全可冻结";
            FrozenText.Text = (_center != null ? _center.FrozenCount : _all.Count(x => x.Frozen)).ToString();
            long bytes = _all.Where(x => !x.Foreground && !x.SystemProcess).Sum(x => x.MemoryBytes);
            double mb = bytes / 1024.0 / 1024.0;
            MemoryText.Text = mb >= 1024 ? string.Format("{0:F2} GB", mb / 1024.0) : string.Format("{0:F0} MB", mb);
            MemorySub.Text = "内存压力 " + result.MemoryLoad + "% · 活跃 " + result.ActiveCount;
        }

        private void RebuildView()
        {
            foreach (var item in _all)
            {
                item.PropertyChanged -= OnItemPropertyChanged;
                item.PropertyChanged += OnItemPropertyChanged;
            }

            _view.Clear();
            foreach (var item in _all.Where(MatchesFilter)) _view.Add(item);
            ViewTitle.Text = _view.Count + " 项";
            UpdateSelectionText();
        }

        private bool MatchesFilter(BackgroundItem item)
        {
            switch (_filter)
            {
                case "foreground": return item.Foreground;
                case "visible": return item.Visible && !item.Foreground;
                case "active": return item.AudioActive || item.IoActive;
                case "deep": return item.CanFreeze;
                case "protected": return item.Protected;
                case "frozen": return item.Frozen;
                default: return true;
            }
        }

        private void OnFilterClick(object sender, RoutedEventArgs e)
        {
            var btn = sender as ToggleButton;
            if (btn == null) return;
            _filter = Convert.ToString(btn.Tag);
            foreach (var obj in new object[] { FilterAll, FilterFront, FilterVisible, FilterActive,
                                               FilterDeep, FilterProtected, FilterFrozen })
            {
                var chip = obj as ToggleButton;
                if (chip != null) chip.IsChecked = chip == btn;
            }
            RebuildView();
        }

        private void OnItemPropertyChanged(object sender, PropertyChangedEventArgs e)
        {
            if (e.PropertyName == "Selected") UpdateSelectionText();
        }

        private void UpdateSelectionText()
        {
            if (SelectionText == null) return;
            int selected = _view.Count(x => x.Selected);
            int frozen = _view.Count(x => x.Selected && x.Frozen);
            SelectionText.Text = selected == 0 ? "勾选后可批量冻结 / 恢复 / 结束"
                : string.Format("已选 {0} 个 · 其中冻结 {1} 个", selected, frozen);
            if (FreezeSelectedBtn != null) FreezeSelectedBtn.IsEnabled = selected > 0;
            if (ThawSelectedBtn != null) ThawSelectedBtn.IsEnabled = frozen > 0;
            if (CloseSelectedBtn != null) CloseSelectedBtn.IsEnabled = selected > 0;
        }

        private void OnRowAction(object sender, RoutedEventArgs e)
        {
            var item = (sender as FrameworkElement).DataContext as BackgroundItem;
            if (item == null || _center == null) return;
            string msg;
            if (item.Frozen)
            {
                _center.Thaw(item, out msg);
            }
            else
            {
                _center.Freeze(item, out msg);
            }
            BgStatus.Text = msg;
            UpdateSelectionText();
            Scan();
        }

        private void OnFreezeSelected(object sender, RoutedEventArgs e)
        {
            var items = _view.Where(x => x.Selected && !x.Frozen).ToList();
            if (items.Count == 0) { BgStatus.Text = "没有可冻结的选中项"; return; }
            int ok = 0;
            string last = "";
            foreach (var item in items)
            {
                string msg;
                if (_center.Freeze(item, out msg)) ok++;
                last = msg;
            }
            BgStatus.Text = string.Format("冻结 {0}/{1} 个 · {2}", ok, items.Count, last);
            Scan();
        }

        private void OnThawSelected(object sender, RoutedEventArgs e)
        {
            var items = _view.Where(x => x.Selected && x.Frozen).ToList();
            if (items.Count == 0) { BgStatus.Text = "没有选中已冻结进程"; return; }
            int ok = 0;
            foreach (var item in items)
            {
                string msg;
                if (_center.Thaw(item, out msg)) ok++;
            }
            BgStatus.Text = string.Format("恢复 {0}/{1} 个进程", ok, items.Count);
            Scan();
        }

        private void OnCloseSelected(object sender, RoutedEventArgs e)
        {
            var items = _view.Where(x => x.Selected && !x.Protected).ToList();
            if (items.Count == 0) { BgStatus.Text = "没有可结束的选中项"; return; }
            string names = string.Join("、", items.Take(8).Select(x => x.Name).ToArray());
            if (items.Count > 8) names += " 等";
            var result = MessageBox.Show("将结束 " + items.Count + " 个后台进程：\n\n" + names +
                "\n\n未保存的数据可能丢失。冻结中的进程会被强制结束。", "确认结束后台进程",
                MessageBoxButton.OKCancel, MessageBoxImage.Warning);
            if (result != MessageBoxResult.OK) return;

            int ok = 0;
            foreach (var item in items)
            {
                string msg;
                if (_center.CloseItem(item, true, out msg)) ok++;
            }
            BgStatus.Text = string.Format("已结束 {0}/{1} 个进程", ok, items.Count);
            Scan();
        }

        private void OnRefresh(object sender, RoutedEventArgs e) { Scan(); }

        private void OnCleanNoise(object sender, RoutedEventArgs e)
        {
            if (_center == null) return;
            var candidates = _center.NoiseCandidates(_all);
            if (candidates.Count == 0)
            {
                BgStatus.Text = "没有符合条件的无关后台（只处理更新器、遥测、残留安装器）";
                return;
            }
            string names = string.Join("、", candidates.Take(10).Select(x => x.Name).ToArray());
            if (candidates.Count > 10) names += " 等";
            var result = MessageBox.Show("将结束 " + candidates.Count + " 个无关后台：\n\n" + names +
                "\n\n只处理空闲超过 10 分钟、可重建的更新器/遥测/安装残留；不碰常用软件与系统进程。继续？",
                "确认清理无关后台", MessageBoxButton.OKCancel, MessageBoxImage.Question);
            if (result != MessageBoxResult.OK) return;

            List<string> cleaned;
            int failed;
            int n = _center.CleanNoise(candidates, out cleaned, out failed);
            BgStatus.Text = string.Format("已清理 {0} 个无关后台{1}", n,
                failed > 0 ? "，失败 " + failed + " 个" : "");
            Scan();
        }

        private void OnOrganize(object sender, RoutedEventArgs e)
        {
            if (_center == null) return;
            int n = _center.Organize(_all, false, _cfg);
            BgStatus.Text = n == 0 ? "没有需要整理的安全后台" :
                string.Format("已整理 {0} 个后台：EcoQoS + 低内存优先级 + 离 P 核", n);
            Scan();
        }

        private void OnThawAll(object sender, RoutedEventArgs e)
        {
            if (_center == null) return;
            int failed = 0;
            int n = _center.ThawAll(out failed);
            BgStatus.Text = string.Format("已恢复 {0} 个冻结进程{1}", n,
                failed > 0 ? "，失败 " + failed + " 个" : "");
            Scan();
        }

        private void OnAutoChanged(object sender, RoutedEventArgs e)
        {
            if (_sync || _cfg == null) return;
            _cfg.BackgroundAutoFreeze = AutoFreezeCheck.IsChecked == true;
            SaveConfig();
            UpdateMasterState();
            if (_cfg.BackgroundAutoFreeze) Scan();
        }

        private void OnTidyChanged(object sender, RoutedEventArgs e)
        {
            if (_sync || _cfg == null) return;
            _cfg.BackgroundAutoTidy = AutoTidyCheck.IsChecked == true;
            SaveConfig();
        }

        private void OnIdleChip(object sender, RoutedEventArgs e)
        {
            if (_sync || _cfg == null) return;
            var chip = sender as ToggleButton;
            if (chip == null) return;
            int mins = 5;
            int.TryParse(Convert.ToString(chip.Tag), out mins);
            _cfg.BackgroundIdleMinutes = Math.Max(1, mins);
            IdleValueText.Text = _cfg.BackgroundIdleMinutes + " 分钟";
            SelectChip(IdleChips, _cfg.BackgroundIdleMinutes.ToString());
            SaveConfig();
        }

        private void OnPolicyChip(object sender, RoutedEventArgs e)
        {
            if (_sync || _cfg == null) return;
            var chip = sender as ToggleButton;
            if (chip == null) return;
            _cfg.BackgroundPreset = Convert.ToString(chip.Tag);
            SelectChip(PolicyChips, _cfg.BackgroundPreset);
            SaveConfig();
        }

        private void SaveConfig()
        {
            try { if (_cfg != null && !string.IsNullOrEmpty(_dataDir)) _cfg.Save(_dataDir); }
            catch { }
        }

        private void UpdateMasterState()
        {
            bool on = _cfg != null && _cfg.BackgroundAutoFreeze;
            MasterText.Text = on ? "自动托管已开启" : "自动托管已暂停";
            MasterText.Foreground = new SolidColorBrush(on
                ? Color.FromRgb(0x9F, 0xE8, 0xC9)
                : Color.FromRgb(0x8A, 0x93, 0xA3));
            MasterDot.Fill = new SolidColorBrush(on
                ? Color.FromRgb(0x3D, 0xDC, 0x97)
                : Color.FromRgb(0x5F, 0x6B, 0x7C));
        }
    }
}
