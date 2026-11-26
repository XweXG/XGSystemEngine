using System;
using System.Collections.Generic;
using System.Linq;
using System.Windows;

namespace XseShell
{
    public partial class FirstRunWindow : Window
    {
        private readonly XseConfig _cfg;
        private readonly List<AppCandidate> _allow = new List<AppCandidate>();
        private readonly List<AppCandidate> _deny = new List<AppCandidate>();
        private int _step = 1;

        public FirstRunWindow(XseConfig cfg)
        {
            InitializeComponent();
            _cfg = cfg;

            var installed = AppScanner.Scan();
            foreach (var app in installed)
            {
                _allow.Add(new AppCandidate { Name = app.Name, Path = app.Path, Selected = false });
                _deny.Add(new AppCandidate { Name = app.Name, Path = app.Path, Selected = false });
            }

            AllowList.ItemsSource = _allow;
            DenyList.ItemsSource = _deny;

            RbLight.IsChecked = cfg.Intensity == "light";
            RbNormal.IsChecked = cfg.Intensity == "normal";
            RbHeavy.IsChecked = cfg.Intensity == "heavy";
            if (!RbLight.IsChecked.GetValueOrDefault() && !RbNormal.IsChecked.GetValueOrDefault() &&
                !RbHeavy.IsChecked.GetValueOrDefault())
            {
                RbNormal.IsChecked = true;
            }

            foreach (var a in _allow)
                if (cfg.Allow.Any(p => string.Equals(p, a.Path, StringComparison.OrdinalIgnoreCase)))
                    a.Selected = true;
            foreach (var d in _deny)
                if (cfg.Deny.Any(p => string.Equals(p, d.Path, StringComparison.OrdinalIgnoreCase)))
                    d.Selected = true;

            FillFreq(FreqOffice, "office", cfg);
            FillFreq(FreqWeb, "web", cfg);
            FillFreq(FreqGame, "game", cfg);
            FillFreq(FreqVideo, "video", cfg);
            FillFreq(FreqLlm, "llm", cfg);
            FillFreq(Freq3d, "3d", cfg);
            FillFreq(FreqDev, "dev", cfg);
        }

        private static void FillFreq(System.Windows.Controls.ComboBox box, string key, XseConfig cfg)
        {
            var items = new List<string>();
            for (int i = 0; i <= 5; i++) items.Add(i == 5 ? "5（每天）" : i.ToString());
            box.ItemsSource = items;

            int v;
            if (!cfg.Usage.TryGetValue(key, out v))
            {
                // 未填过就按强度给一个合理默认，用户可改
                if (cfg.Intensity == "light") v = (key == "office" || key == "web") ? 4 : 1;
                else if (cfg.Intensity == "heavy") v = (key == "game" || key == "video") ? 4 : 2;
                else v = (key == "office" || key == "web") ? 4 : 2;
            }
            box.SelectedIndex = Math.Max(0, Math.Min(5, v));
        }

        private static int ReadFreq(System.Windows.Controls.ComboBox box)
        {
            return box.SelectedIndex < 0 ? 0 : box.SelectedIndex;
        }

        private Dictionary<string, int> ReadUsage()
        {
            var u = new Dictionary<string, int>(StringComparer.OrdinalIgnoreCase);
            u["office"] = ReadFreq(FreqOffice);
            u["web"] = ReadFreq(FreqWeb);
            u["game"] = ReadFreq(FreqGame);
            u["video"] = ReadFreq(FreqVideo);
            u["llm"] = ReadFreq(FreqLlm);
            u["3d"] = ReadFreq(Freq3d);
            u["dev"] = ReadFreq(FreqDev);
            return u;
        }

        private void OnAutoPick(object sender, RoutedEventArgs e)
        {
            UsageProfile.AutoPick(ReadUsage(), _allow, _deny);
            AllowList.Items.Refresh();
            DenyList.Items.Refresh();
            StepHint.Text = "已按使用频率自动勾选，可继续手动调整";
        }

        private void ShowStep(int step)
        {
            _step = step;
            Step1.Visibility = step == 1 ? Visibility.Visible : Visibility.Collapsed;
            Step2.Visibility = step == 2 ? Visibility.Visible : Visibility.Collapsed;
            Step3.Visibility = step == 3 ? Visibility.Visible : Visibility.Collapsed;

            BackBtn.Visibility = step == 1 ? Visibility.Collapsed : Visibility.Visible;
            NextBtn.Content = step == 3 ? "完成" : "下一步";
            StepHint.Text = string.Format("第 {0} 步，共 3 步", step);
        }

        private void OnNext(object sender, RoutedEventArgs e)
        {
            if (_step < 3)
            {
                ShowStep(_step + 1);
                return;
            }
            Finish();
        }

        private void OnBack(object sender, RoutedEventArgs e)
        {
            if (_step > 1) ShowStep(_step - 1);
        }

        private void OnSkip(object sender, RoutedEventArgs e)
        {
            _cfg.Configured = true;
            DialogResult = true;
        }

        private void Finish()
        {
            string intensity = "normal";
            if (RbLight.IsChecked == true) intensity = "light";
            else if (RbHeavy.IsChecked == true) intensity = "heavy";
            _cfg.Intensity = intensity;
            _cfg.Usage = ReadUsage();

            var allow = _allow.Where(a => a.Selected).Take(8).Select(a => a.Path).ToList();
            var deny = _deny.Where(a => a.Selected).Select(a => a.Path).ToList();

            _cfg.Allow.Clear();
            _cfg.Allow.AddRange(allow);
            _cfg.Deny.Clear();
            _cfg.Deny.AddRange(deny);
            _cfg.Configured = true;

            DialogResult = true;
        }
    }
}
