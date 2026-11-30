using System;
using System.Collections.Generic;
using System.Collections.ObjectModel;
using System.Linq;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;

namespace XseShell
{
    public partial class StoragePage : UserControl
    {
        private readonly StorageCenter _center = new StorageCenter();
        private readonly ObservableCollection<StorageCategory> _categories =
            new ObservableCollection<StorageCategory>();
        private string _dataDir;
        private bool _loadedOnce;
        private bool _busy;

        public StoragePage()
        {
            InitializeComponent();
            CategoryList.ItemsSource = _categories;
        }

        public void Initialize(string dataDir)
        {
            _dataDir = dataDir;
            _center.Initialize(dataDir);
        }

        private async void OnLoaded(object sender, RoutedEventArgs e)
        {
            if (_loadedOnce || string.IsNullOrEmpty(_dataDir)) return;
            _loadedOnce = true;
            await ScanAsync();
        }

        private async Task ScanAsync()
        {
            if (_busy) return;
            SetBusy(true);
            StatusText.Text = "正在只读扫描临时目录、缓存和磁盘卷…";
            try
            {
                var result = await Task.Run(delegate { return _center.Scan(); });
                Apply(result);
                StatusText.Text = result.Message;
            }
            catch (Exception ex)
            {
                StatusText.Text = "扫描失败：" + ex.Message;
            }
            finally
            {
                SetBusy(false);
            }
        }

        private void Apply(StorageScanResult result)
        {
            _categories.Clear();
            foreach (var c in result.Categories) _categories.Add(c);
            CategoryList.ItemsSource = _categories;
            VolumeList.ItemsSource = result.Volumes;

            JunkText.Text = StorageCenter.FormatBytes(result.JunkBytes);
            JunkHint.Text = result.JunkFiles + " 个文件 · 仅安全项";
            FreeText.Text = StorageCenter.FormatBytes(result.SystemFreeBytes);
            FreeHint.Text = "系统盘共 " + StorageCenter.FormatBytes(result.SystemTotalBytes);
            FilesText.Text = result.JunkFiles.ToString();
            FilesHint.Text = result.Categories.Count + " 类位置已扫描";
            int selected = result.Categories.Count(x => x.IsSelected && x.CanClean && x.Bytes > 0);
            SelectHint.Text = selected + " 类已选中";
        }

        private async void OnScan(object sender, RoutedEventArgs e)
        {
            await ScanAsync();
        }

        private async void OnClean(object sender, RoutedEventArgs e)
        {
            if (_busy) return;
            var selected = _categories.Where(x => x.IsSelected && x.CanClean && x.Bytes > 0).ToList();
            if (selected.Count == 0)
            {
                MessageBox.Show("没有选中可清理项。", "XSE 存储治理", MessageBoxButton.OK, MessageBoxImage.Information);
                return;
            }
            long total = selected.Sum(x => x.Bytes);
            var ok = MessageBox.Show(
                string.Format("将清理 {0} 类，共 {1}。\n\n不会删除桌面、下载、文档和照片；浏览器运行时缓存会跳过。继续？",
                    selected.Count, StorageCenter.FormatBytes(total)),
                "确认安全清理", MessageBoxButton.OKCancel, MessageBoxImage.Question);
            if (ok != MessageBoxResult.OK) return;

            SetBusy(true);
            StatusText.Text = "正在清理选中项…";
            try
            {
                long freed = 0;
                int deleted = 0;
                int failed = 0;
                int cleaned = 0;
                await Task.Run(delegate
                {
                    cleaned = _center.Clean(selected, out freed, out deleted, out failed);
                });
                StatusText.Text = string.Format("已清理 {0} 类 · 释放 {1} · 删除 {2} 个文件 · 失败 {3}",
                    cleaned, StorageCenter.FormatBytes(freed), deleted, failed);
                await ScanAsync();
            }
            catch (Exception ex)
            {
                StatusText.Text = "清理失败：" + ex.Message;
            }
            finally
            {
                SetBusy(false);
            }
        }

        private async void OnAnalyze(object sender, RoutedEventArgs e)
        {
            if (_busy) return;
            SetBusy(true);
            DiskReport.Text = "正在请求管理员权限并分析磁盘碎片…\n会弹出 UAC，请在弹窗中允许。";
            StatusText.Text = "磁盘分析中；只读，不会改动数据";
            try
            {
                string report = await Task.Run(delegate { return _center.AnalyzeDrive("C:\\"); });
                DiskReport.Text = report;
                StatusText.Text = "磁盘分析完成";
            }
            catch (Exception ex)
            {
                DiskReport.Text = "分析失败：" + ex.Message;
                StatusText.Text = "磁盘分析失败";
            }
            finally
            {
                SetBusy(false);
            }
        }

        private async void OnOptimize(object sender, RoutedEventArgs e)
        {
            if (_busy) return;
            var ok = MessageBox.Show(
                "将调用 Windows 磁盘优化：机械硬盘做整理，SSD 做系统优化/TRIM。\n" +
                "需要管理员权限，过程可能持续数分钟。继续？",
                "确认磁盘整理", MessageBoxButton.OKCancel, MessageBoxImage.Warning);
            if (ok != MessageBoxResult.OK) return;

            SetBusy(true);
            DiskReport.Text = "正在整理系统盘…\n会弹出 UAC，请在弹窗中允许。";
            StatusText.Text = "磁盘整理中，请勿强制关机";
            try
            {
                string report = await Task.Run(delegate { return _center.OptimizeDrive("C:\\"); });
                DiskReport.Text = report;
                StatusText.Text = "磁盘整理完成";
            }
            catch (Exception ex)
            {
                DiskReport.Text = "整理失败：" + ex.Message;
                StatusText.Text = "磁盘整理失败";
            }
            finally
            {
                SetBusy(false);
            }
        }

        private void SetBusy(bool busy)
        {
            _busy = busy;
            ScanBtn.IsEnabled = !busy;
            CleanBtn.IsEnabled = !busy;
            AnalyzeBtn.IsEnabled = !busy;
            OptimizeBtn.IsEnabled = !busy;
            Cursor = busy ? System.Windows.Input.Cursors.Wait : null;
        }
    }
}
