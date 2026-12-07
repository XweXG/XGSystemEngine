using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;

namespace XseShell
{
    public partial class SimplePage : UserControl
    {
        private MainWindow _owner;
        private XseConfig _cfg;
        private string _dataDir;
        private StorageCenter _storage = new StorageCenter();
        private List<StorageCategory> _pendingClean;
        private bool _confirmClean;

        public SimplePage()
        {
            InitializeComponent();
        }

        public void Initialize(MainWindow owner, XseConfig cfg, string dataDir)
        {
            _owner = owner;
            _cfg = cfg;
            _dataDir = dataDir;
            _storage.Initialize(dataDir);
            RefreshState();
        }

        private void OnLoaded(object sender, RoutedEventArgs e)
        {
            RefreshState();
        }

        private void RefreshState()
        {
            try
            {
                string root = Path.GetPathRoot(Environment.SystemDirectory);
                var drive = new DriveInfo(root);
                double freeGb = drive.AvailableFreeSpace / 1024.0 / 1024 / 1024;
                PcStateText.Text = string.Format("电脑状态正常 · {0} 盘还剩 {1:0.#} GB 可用 · 不用懂参数，点下面三件事就行",
                    root.TrimEnd('\\'), freeGb);
            }
            catch
            {
                PcStateText.Text = "电脑状态正常 · 不用懂参数，点下面三件事就行";
            }

            if (_cfg != null)
            {
                KeepResult.Text = (_cfg.BackgroundAutoFreeze && _cfg.BackgroundAutoTidy)
                    ? "已开启：常用软件会被优先保留"
                    : "当前未开启，点一下即可";
            }
        }

        private void OnBoost(object sender, RoutedEventArgs e)
        {
            if (_owner == null) return;
            BoostBtn.IsEnabled = false;
            BoostResult.Text = "正在加速…";
            try
            {
                BoostResult.Text = _owner.QuickBoost();
            }
            catch (Exception ex)
            {
                BoostResult.Text = "加速没有完成：" + ex.Message;
            }
            finally
            {
                BoostBtn.IsEnabled = true;
                SimpleStatus.Text = "加速不会删你的文件，也不会把清内存当成提速。";
            }
        }

        private async void OnClean(object sender, RoutedEventArgs e)
        {
            if (_storage == null) return;

            if (_confirmClean)
            {
                await RunPendingClean();
                return;
            }

            CleanBtn.IsEnabled = false;
            try
            {
                CleanResult.Text = "正在扫描临时文件和缓存…";
                var scan = await Task.Run(() => _storage.Scan());
                var safe = scan.Categories.Where(c => c.CanClean && c.Bytes > 0).ToList();
                long total = safe.Sum(c => c.Bytes);
                if (safe.Count == 0 || total <= 0)
                {
                    CleanResult.Text = "现在没有可安全清理的内容。";
                    return;
                }

                _pendingClean = safe;
                _confirmClean = true;
                CleanBtn.Content = "确认清理 " + StorageCenter.FormatBytes(total);
                CleanResult.Text = string.Format(
                    "找到 {0}（{1} 个文件）。再点一次按钮确认；只动临时文件和缓存，不碰桌面、下载、文档和照片。",
                    StorageCenter.FormatBytes(total), safe.Sum(c => c.Files));
                SimpleStatus.Text = "确认后才删除，取消就什么都不动。";
            }
            catch (Exception ex)
            {
                CleanResult.Text = "没有扫描完：" + ex.Message;
            }
            finally
            {
                CleanBtn.IsEnabled = true;
            }
        }

        private async Task RunPendingClean()
        {
            var safe = _pendingClean;
            if (safe == null || safe.Count == 0) { _confirmClean = false; return; }

            CleanBtn.IsEnabled = false;
            CleanBtn.Content = "正在清理…";
            try
            {
                var cleaned = await Task.Run(() =>
                {
                    long freed;
                    int files, failed;
                    int groups = _storage.Clean(safe, out freed, out files, out failed);
                    return Tuple.Create(groups, freed, files, failed);
                });

                CleanResult.Text = string.Format("已清理 {0}（{1} 个文件）。桌面、下载、文档和照片都没有动。",
                    StorageCenter.FormatBytes(cleaned.Item2), cleaned.Item3);
                SimpleStatus.Text = "清理完成，可以继续用电脑。";
                RefreshState();
            }
            catch (Exception ex)
            {
                CleanResult.Text = "没有清理完：" + ex.Message;
            }
            finally
            {
                _pendingClean = null;
                _confirmClean = false;
                CleanBtn.Content = "扫描并清理";
                CleanBtn.IsEnabled = true;
            }
        }

        private void OnKeep(object sender, RoutedEventArgs e)
        {
            if (_cfg == null || _owner == null) return;
            try
            {
                _cfg.BackgroundAutoFreeze = true;
                _cfg.BackgroundAutoTidy = true;
                _cfg.Save(_dataDir);
                KeepResult.Text = "已开启：常用软件会被优先保留，只让无关更新器休息。";
                SimpleStatus.Text = "保持常用软件已开启，不会乱杀你正在用的程序。";
            }
            catch (Exception ex)
            {
                KeepResult.Text = "开启失败：" + ex.Message;
            }
        }

        private void OnAdvanced(object sender, RoutedEventArgs e)
        {
            if (_owner != null) _owner.SetSimpleMode(false);
        }

        private void OnKernel(object sender, RoutedEventArgs e)
        {
            if (_owner != null) _owner.ShowKernelPanel();
        }
    }
}

