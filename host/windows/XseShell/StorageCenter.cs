using System;
using System.Collections.Generic;
using System.Collections.ObjectModel;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Security.Principal;
using System.Text;

namespace XseShell
{
    public sealed class StorageCategory : ObservableObject
    {
        public string Key { get; set; }
        public string Name { get; set; }
        public string Description { get; set; }
        public long Bytes { get; set; }
        public int Files { get; set; }
        public bool CanClean { get; set; }
        public string BlockedReason { get; set; }
        public string[] Roots { get; set; }
        public int MinAgeMinutes { get; set; }

        private bool _selected;
        public bool IsSelected
        {
            get { return _selected; }
            set { if (_selected != value) { _selected = value; Raise("IsSelected"); } }
        }

        public string SizeText { get { return StorageCenter.FormatBytes(Bytes); } }
        public string CountText { get { return Files + " 个文件"; } }
        public string StateText { get { return CanClean ? "可安全清理" : (BlockedReason ?? "跳过"); } }
        public string StateColor { get { return CanClean ? "#8FE8C8" : "#F0B45A"; } }
    }

    public sealed class StorageVolume
    {
        public string Root { get; set; }
        public string Label { get; set; }
        public long TotalBytes { get; set; }
        public long FreeBytes { get; set; }
        public string TotalText { get { return StorageCenter.FormatBytes(TotalBytes); } }
        public string FreeText { get { return StorageCenter.FormatBytes(FreeBytes); } }
        public string UsedText { get { return StorageCenter.FormatBytes(Math.Max(0, TotalBytes - FreeBytes)); } }
        public double UsedPercent
        {
            get
            {
                if (TotalBytes <= 0) return 0;
                return Math.Min(100, Math.Max(0, (TotalBytes - FreeBytes) * 100.0 / TotalBytes));
            }
        }
        public string DisplayName { get { return string.IsNullOrEmpty(Label) ? Root : (Label + "  " + Root); } }
    }

    public sealed class StorageScanResult
    {
        public List<StorageCategory> Categories = new List<StorageCategory>();
        public List<StorageVolume> Volumes = new List<StorageVolume>();
        public long JunkBytes;
        public int JunkFiles;
        public long SystemFreeBytes;
        public long SystemTotalBytes;
        public string Message;
    }

    internal sealed class StorageCenter
    {
        private string _dataDir;

        public void Initialize(string dataDir)
        {
            _dataDir = dataDir;
        }

        public StorageScanResult Scan()
        {
            var result = new StorageScanResult();
            var roots = new List<StorageCategory>();

            var temp = Path.GetTempPath();
            roots.Add(MakeCategory("user-temp", "用户临时文件", "安装包、解压、更新留下的临时文件", new[] { temp }, 30));

            string winTemp = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Windows), "Temp");
            if (!SamePath(winTemp, temp))
                roots.Add(MakeCategory("win-temp", "Windows 临时文件", "系统临时目录；只删除当前用户可访问的文件", new[] { winTemp }, 30));

            var browser = new List<string>();
            string local = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
            string roaming = Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData);
            AddIfExists(browser, Path.Combine(local, "Google", "Chrome", "User Data", "Default", "Cache"));
            AddIfExists(browser, Path.Combine(local, "Google", "Chrome", "User Data", "Default", "Code Cache"));
            AddIfExists(browser, Path.Combine(local, "Google", "Chrome", "User Data", "Default", "GPUCache"));
            AddIfExists(browser, Path.Combine(local, "Microsoft", "Edge", "User Data", "Default", "Cache"));
            AddIfExists(browser, Path.Combine(local, "Microsoft", "Edge", "User Data", "Default", "Code Cache"));
            AddIfExists(browser, Path.Combine(local, "Microsoft", "Edge", "User Data", "Default", "GPUCache"));
            foreach (var p in SafeDirs(Path.Combine(roaming, "Mozilla", "Firefox", "Profiles")))
            {
                AddIfExists(browser, Path.Combine(p, "cache2"));
                AddIfExists(browser, Path.Combine(p, "startupCache"));
            }
            if (browser.Count > 0)
            {
                var c = MakeCategory("browser-cache", "浏览器缓存", "缩略图、网页缓存；浏览器运行时会自动跳过", browser.ToArray(), 0);
                if (BrowserRunning())
                {
                    c.CanClean = false;
                    c.BlockedReason = "浏览器运行中";
                }
                roots.Add(c);
            }

            var dumps = Path.Combine(local, "CrashDumps");
            if (Directory.Exists(dumps))
                roots.Add(MakeCategory("crash-dumps", "崩溃转储", "应用崩溃留下的 dump；不影响程序运行", new[] { dumps }, 0));

            var logs = new List<string>();
            if (!string.IsNullOrEmpty(_dataDir) && Directory.Exists(_dataDir))
            {
                try
                {
                    foreach (var f in Directory.GetFiles(_dataDir, "*.log"))
                    {
                        if (File.GetLastWriteTimeUtc(f) < DateTime.UtcNow.AddDays(-7)) logs.Add(f);
                    }
                }
                catch { }
            }
            if (logs.Count > 0)
            {
                var c = MakeCategory("xse-logs", "XSE 旧日志", "超过 7 天的引擎日志；当前日志不删除", logs.ToArray(), 0);
                roots.Add(c);
            }

            foreach (var c in roots)
            {
                Measure(c);
                c.IsSelected = c.CanClean && c.Bytes > 0;
                result.Categories.Add(c);
                result.JunkBytes += c.Bytes;
                result.JunkFiles += c.Files;
            }

            foreach (var d in DriveInfo.GetDrives())
            {
                try
                {
                    if (d.DriveType != DriveType.Fixed || !d.IsReady) continue;
                    result.Volumes.Add(new StorageVolume
                    {
                        Root = d.RootDirectory.FullName,
                        Label = d.VolumeLabel,
                        TotalBytes = d.TotalSize,
                        FreeBytes = d.AvailableFreeSpace
                    });
                }
                catch { }
            }

            string sysRoot = Path.GetPathRoot(Environment.SystemDirectory) ?? "C:\\";
            try
            {
                var di = new DriveInfo(sysRoot);
                result.SystemFreeBytes = di.AvailableFreeSpace;
                result.SystemTotalBytes = di.TotalSize;
            }
            catch { }

            result.Message = string.Format("扫描 {0} 类位置 · 找到 {1} 个可清理文件 · {2}",
                result.Categories.Count, result.JunkFiles, FormatBytes(result.JunkBytes));
            return result;
        }

        public int Clean(IEnumerable<StorageCategory> categories, out long freedBytes, out int deletedFiles, out int failed)
        {
            freedBytes = 0;
            deletedFiles = 0;
            failed = 0;
            if (categories == null) return 0;

            int cleaned = 0;
            foreach (var c in categories)
            {
                if (c == null || !c.CanClean || c.Bytes <= 0) continue;
                int ok = 0;
                foreach (var root in c.Roots ?? new string[0])
                {
                    if (string.IsNullOrEmpty(root)) continue;
                    ok += CleanPath(root, c.MinAgeMinutes, ref freedBytes, ref deletedFiles, ref failed);
                }
                if (ok > 0) cleaned++;
            }
            return cleaned;
        }

        public string AnalyzeDrive(string root)
        {
            return RunDefrag(root, "/A /V", "分析");
        }

        public string OptimizeDrive(string root)
        {
            return RunDefrag(root, IsWin8OrLater() ? "/O /V" : "/X /V", "整理");
        }

        public bool IsAdministrator
        {
            get
            {
                try
                {
                    var id = WindowsIdentity.GetCurrent();
                    return new WindowsPrincipal(id).IsInRole(WindowsBuiltInRole.Administrator);
                }
                catch { return false; }
            }
        }

        public static string FormatBytes(long bytes)
        {
            if (bytes < 1024) return bytes + " B";
            double kb = bytes / 1024.0;
            if (kb < 1024) return kb.ToString("0.0") + " KB";
            double mb = kb / 1024.0;
            if (mb < 1024) return mb.ToString("0.0") + " MB";
            return (mb / 1024.0).ToString("0.00") + " GB";
        }

        private static StorageCategory MakeCategory(string key, string name, string desc, string[] roots, int age)
        {
            var c = new StorageCategory
            {
                Key = key,
                Name = name,
                Description = desc,
                Roots = roots,
                MinAgeMinutes = age,
                CanClean = true
            };
            if (roots == null || roots.Length == 0 || roots.All(p => !Directory.Exists(p) && !File.Exists(p)))
            {
                c.CanClean = false;
                c.BlockedReason = "目录不存在";
            }
            return c;
        }

        private static void Measure(StorageCategory c)
        {
            long bytes = 0;
            int files = 0;
            foreach (var root in c.Roots ?? new string[0])
                Walk(root, c.MinAgeMinutes, delegate(string file, long len)
                {
                    files++;
                    bytes += len;
                }, null);
            c.Bytes = bytes;
            c.Files = files;
        }

        private static int CleanPath(string root, int minAge, ref long freed, ref int deleted, ref int failed)
        {
            int ok = 0;
            long localFreed = 0;
            int localDeleted = 0;
            int localFailed = 0;
            var cutoff = DateTime.UtcNow.AddMinutes(-Math.Max(0, minAge));
            var dirs = new List<string>();
            Walk(root, minAge, delegate(string file, long len)
            {
                try
                {
                    if (minAge > 0)
                    {
                        var t = File.GetLastWriteTimeUtc(file);
                        if (t > cutoff) return;
                    }
                    long size = len;
                    File.Delete(file);
                    localFreed += size;
                    localDeleted++;
                    ok++;
                }
                catch { localFailed++; }
            }, dirs);
            freed += localFreed;
            deleted += localDeleted;
            failed += localFailed;

            dirs.Sort(delegate(string a, string b) { return b.Length.CompareTo(a.Length); });
            foreach (var d in dirs)
            {
                try
                {
                    if (Directory.Exists(d) && Directory.GetFileSystemEntries(d).Length == 0)
                        Directory.Delete(d, false);
                }
                catch { }
            }
            return ok;
        }

        private static void Walk(string root, int minAge, Action<string, long> onFile, List<string> dirs)
        {
            if (string.IsNullOrEmpty(root)) return;
            var pending = new Stack<string>();
            if (Directory.Exists(root)) pending.Push(root);
            else if (File.Exists(root)) { TryFile(root, minAge, onFile); return; }

            int guard = 0;
            while (pending.Count > 0 && guard++ < 200000)
            {
                string dir = pending.Pop();
                try
                {
                    if ((File.GetAttributes(dir) & FileAttributes.ReparsePoint) != 0) continue;
                }
                catch { continue; }

                if (dirs != null) dirs.Add(dir);
                try
                {
                    foreach (var f in Directory.EnumerateFiles(dir))
                        TryFile(f, minAge, onFile);
                }
                catch { }
                try
                {
                    foreach (var d in Directory.EnumerateDirectories(dir))
                        pending.Push(d);
                }
                catch { }
            }
        }

        private static void TryFile(string file, int minAge, Action<string, long> onFile)
        {
            try
            {
                var info = new FileInfo(file);
                if (!info.Exists) return;
                if (minAge > 0 && info.LastWriteTimeUtc > DateTime.UtcNow.AddMinutes(-minAge)) return;
                onFile(file, info.Length);
            }
            catch { }
        }

        private static IEnumerable<string> SafeDirs(string root)
        {
            try
            {
                if (!Directory.Exists(root)) return new string[0];
                return Directory.GetDirectories(root);
            }
            catch { return new string[0]; }
        }

        private static void AddIfExists(List<string> list, string path)
        {
            if (Directory.Exists(path)) list.Add(path);
        }

        private static bool SamePath(string a, string b)
        {
            try { return Path.GetFullPath(a).TrimEnd('\\').Equals(Path.GetFullPath(b).TrimEnd('\\'), StringComparison.OrdinalIgnoreCase); }
            catch { return false; }
        }

        private static bool BrowserRunning()
        {
            foreach (var name in new[] { "chrome", "msedge", "firefox", "brave", "opera", "vivaldi", "360se", "360chrome", "qqbrowser" })
            {
                try { if (Process.GetProcessesByName(name).Length > 0) return true; } catch { }
            }
            return false;
        }

        private static bool IsWin8OrLater()
        {
            try { return Environment.OSVersion.Version.Major > 6 || (Environment.OSVersion.Version.Major == 6 && Environment.OSVersion.Version.Minor >= 2); }
            catch { return false; }
        }

        private static string RunDefrag(string root, string args, string action)
        {
            string drive = (root ?? "C:\\").TrimEnd('\\');
            if (drive.Length > 2) drive = drive.Substring(0, 2);
            string defrag = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Windows), "System32", "defrag.exe");
            if (!File.Exists(defrag))
                return "未找到 defrag.exe，当前系统不支持磁盘" + action + "。";

            string log = Path.Combine(Path.GetTempPath(), "xse-defrag-" + Guid.NewGuid().ToString("N") + ".txt");
            string command = string.Format("/c \"\"{0}\" {1} {2} > \"{3}\" 2>&1\"", defrag, drive, args, log);
            try
            {
                var psi = new ProcessStartInfo
                {
                    FileName = "cmd.exe",
                    Arguments = command,
                    UseShellExecute = true,
                    Verb = "runas",
                    WindowStyle = ProcessWindowStyle.Hidden,
                    CreateNoWindow = true
                };
                using (var p = Process.Start(psi))
                {
                    if (p == null) return "无法启动磁盘" + action + "。";
                    p.WaitForExit(180000);
                }
                string text = File.Exists(log) ? File.ReadAllText(log, Encoding.Default) : "";
                try { File.Delete(log); } catch { }
                if (string.IsNullOrWhiteSpace(text)) return "磁盘" + action + "未返回结果，可能被 UAC 取消。";
                return text.Trim();
            }
            catch (Exception ex)
            {
                try { if (File.Exists(log)) File.Delete(log); } catch { }
                return "磁盘" + action + "失败：" + ex.Message;
            }
        }
    }
}
