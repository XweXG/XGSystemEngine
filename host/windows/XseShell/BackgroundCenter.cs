using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading;
using Microsoft.Win32;
using System.Windows;

namespace XseShell
{
    // 后台生态项：把“能不能动、为什么不能动、现在是什么状态”一次性讲清楚。
    public sealed class BackgroundItem : ObservableObject
    {
        private bool _selected;
        private bool _frozen;
        private double _cpuPercent;
        private long _ioBytesPerSec;
        private DateTime _lastActive;
        private string _statusNote = "";

        public string Name { get; set; }
        public int Pid { get; set; }
        public long Identity { get; set; }
        public string Path { get; set; }
        public string WindowTitle { get; set; }
        public string Category { get; set; }
        public string CategoryKey { get; set; }
        public string CategoryColor { get; set; }
        public string ProtectedReason { get; set; }
        public long MemoryBytes { get; set; }
        public bool Foreground { get; set; }
        public bool Visible { get; set; }
        public bool AudioActive { get; set; }
        public bool IoActive { get; set; }
        public bool Protected { get; set; }
        public bool SystemProcess { get; set; }
        public bool HasPath { get; set; }

        public bool Selected
        {
            get { return _selected; }
            set { if (_selected != value) { _selected = value; Raise("Selected"); } }
        }

        public bool Frozen
        {
            get { return _frozen; }
            set
            {
                if (_frozen != value)
                {
                    _frozen = value;
                    Raise("Frozen");
                    Raise("ActionLabel");
                    Raise("ActionBackground");
                    Raise("ActionEnabled");
                    Raise("LockVisibility");
                    Raise("FrozenVisibility");
                    Raise("Category");
                    Raise("CategoryColor");
                    Raise("CategoryKey");
                }
            }
        }

        public double CpuPercent
        {
            get { return _cpuPercent; }
            set
            {
                if (Math.Abs(_cpuPercent - value) > 0.01)
                {
                    _cpuPercent = value;
                    Raise("CpuPercent");
                    Raise("CpuText");
                }
            }
        }

        public long IoBytesPerSec
        {
            get { return _ioBytesPerSec; }
            set
            {
                if (_ioBytesPerSec != value)
                {
                    _ioBytesPerSec = value;
                    Raise("IoBytesPerSec");
                    Raise("IoText");
                }
            }
        }

        public DateTime LastActive
        {
            get { return _lastActive; }
            set { _lastActive = value; }
        }

        public string StatusNote
        {
            get { return _statusNote; }
            set { _statusNote = value; Raise("StatusNote"); }
        }

        public bool CanSelect { get; set; }
        public bool CanFreeze { get; set; }
        public int IdleSeconds { get; set; }

        public string Detail
        {
            get
            {
                var parts = new List<string>();
                parts.Add("PID " + Pid);
                if (Frozen) parts.Add("已冻结");
                else if (Foreground) parts.Add("前台");
                else if (Visible) parts.Add("有窗口");
                else if (SystemProcess) parts.Add("系统");
                if (Protected && !string.IsNullOrEmpty(ProtectedReason)) parts.Add("受保护 · " + ProtectedReason);
                return string.Join(" · ", parts.ToArray());
            }
        }

        public string DisplayCategory
        {
            get { return Frozen ? "已冻结" : Category; }
        }

        public string CpuText
        {
            get
            {
                if (Frozen) return "CPU 0%";
                return CpuPercent >= 0.05 ? string.Format("CPU {0:F1}%", CpuPercent) : "CPU 静默";
            }
        }

        public string IoText
        {
            get
            {
                if (Frozen) return "I/O 0";
                if (IoBytesPerSec < 1024) return "I/O 静默";
                if (IoBytesPerSec < 1024 * 1024) return string.Format("I/O {0:F0} KB/s", IoBytesPerSec / 1024.0);
                return string.Format("I/O {0:F1} MB/s", IoBytesPerSec / 1024.0 / 1024.0);
            }
        }

        public string MemoryText
        {
            get
            {
                double mb = MemoryBytes / 1024.0 / 1024.0;
                return mb >= 1024 ? string.Format("{0:F2} GB", mb / 1024.0) : string.Format("{0:F0} MB", mb);
            }
        }

        public string ActionLabel { get { return Frozen ? "恢复" : "冻结"; } }
        public string ActionBackground { get { return Frozen ? "#2E6C55" : "#27344D"; } }
        public bool ActionEnabled { get { return Frozen || CanFreeze; } }
        public Visibility ActionVisibility { get { return Protected && !Frozen ? Visibility.Collapsed : Visibility.Visible; } }
        public Visibility LockVisibility { get { return Protected && !Frozen ? Visibility.Visible : Visibility.Collapsed; } }
        public Visibility FrozenVisibility { get { return Frozen ? Visibility.Visible : Visibility.Collapsed; } }
    }

    public sealed class BackgroundScanResult
    {
        public List<BackgroundItem> Items = new List<BackgroundItem>();
        public int ProcessCount;
        public int BackgroundCount;
        public int FreezableCount;
        public int ProtectedCount;
        public int AudioCount;
        public int ActiveCount;
        public int FrozenThisPass;
        public long BackgroundBytes;
        public int MemoryLoad;
        public string Message;
    }

    // 后台生态管家：只做“可逆”的整理，冻结状态由本进程持有并持久化，退出/异常后可恢复。
    internal sealed class UsageInfo
    {
        public int Count;
        public long LastTicks;
    }

    internal sealed class BackgroundCenter : IDisposable
    {
        private const uint PROCESS_QUERY_LIMITED_INFORMATION = 0x1000;
        private const uint PROCESS_QUERY_INFORMATION = 0x0400;
        private const uint PROCESS_SET_QUOTA = 0x0100;
        private const uint PROCESS_SUSPEND_RESUME = 0x0800;
        private const uint PROCESS_TERMINATE = 0x0001;

        [DllImport("user32.dll")]
        private static extern IntPtr GetForegroundWindow();
        [DllImport("user32.dll")]
        private static extern uint GetWindowThreadProcessId(IntPtr hWnd, out uint pid);
        [DllImport("user32.dll")]
        private static extern bool EnumWindows(EnumWindowsProc cb, IntPtr lParam);
        [DllImport("user32.dll")]
        private static extern bool IsWindowVisible(IntPtr hWnd);
        [DllImport("user32.dll")]
        private static extern bool IsIconic(IntPtr hWnd);
        [DllImport("user32.dll", CharSet = CharSet.Unicode)]
        private static extern int GetWindowText(IntPtr hWnd, StringBuilder text, int max);
        [DllImport("user32.dll")]
        private static extern bool GetWindowRect(IntPtr hWnd, out RECT rect);
        [DllImport("user32.dll")]
        private static extern IntPtr MonitorFromWindow(IntPtr hWnd, uint flags);
        [DllImport("user32.dll", CharSet = CharSet.Unicode)]
        private static extern bool GetMonitorInfo(IntPtr monitor, ref MONITORINFO info);
        [DllImport("dwmapi.dll")]
        private static extern int DwmGetWindowAttribute(IntPtr hwnd, int attr, out int value, int size);

        [DllImport("kernel32.dll", SetLastError = true)]
        private static extern IntPtr OpenProcess(uint access, bool inherit, uint pid);
        [DllImport("kernel32.dll")]
        private static extern bool CloseHandle(IntPtr handle);
        [DllImport("kernel32.dll", CharSet = CharSet.Unicode)]
        private static extern bool QueryFullProcessImageName(IntPtr process, int flags, StringBuilder text, ref int size);
        [DllImport("kernel32.dll")]
        private static extern bool GetProcessTimes(IntPtr process, out FILETIME creation, out FILETIME exit,
            out FILETIME kernel, out FILETIME user);
        [DllImport("kernel32.dll")]
        private static extern bool GetProcessIoCounters(IntPtr process, out IO_COUNTERS counters);
        [DllImport("kernel32.dll")]
        private static extern bool GlobalMemoryStatusEx(ref MEMORYSTATUSEX status);
        [DllImport("psapi.dll")]
        private static extern bool EmptyWorkingSet(IntPtr process);

        [DllImport("ntdll.dll")]
        private static extern int NtSuspendProcess(IntPtr process);
        [DllImport("ntdll.dll")]
        private static extern int NtResumeProcess(IntPtr process);

        private delegate bool EnumWindowsProc(IntPtr hWnd, IntPtr lParam);

        [StructLayout(LayoutKind.Sequential)]
        private struct RECT { public int Left, Top, Right, Bottom; }

        [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
        private struct MONITORINFO
        {
            public int cbSize;
            public RECT rcMonitor;
            public RECT rcWork;
            public uint dwFlags;
        }

        [StructLayout(LayoutKind.Sequential)]
        private struct FILETIME { public uint Low, High; }

        [StructLayout(LayoutKind.Sequential)]
        private struct IO_COUNTERS
        {
            public ulong ReadOperationCount, WriteOperationCount, OtherOperationCount;
            public ulong ReadTransferCount, WriteTransferCount, OtherTransferCount;
        }

        [StructLayout(LayoutKind.Sequential)]
        private struct MEMORYSTATUSEX
        {
            public uint dwLength;
            public uint dwMemoryLoad;
            public ulong ullTotalPhys, ullAvailPhys, ullTotalPageFile, ullAvailPageFile;
            public ulong ullTotalVirtual, ullAvailVirtual, ullAvailExtendedVirtual;
        }

        private sealed class CpuState
        {
            public long TotalMs;
            public long WallMs;
            public double LastPercent;
            public long LastRead;
            public long LastWrite;
            public long LastIoTicks;
        }

        private static readonly HashSet<string> ProtectedNames = new HashSet<string>(StringComparer.OrdinalIgnoreCase)
        {
            "system", "registry", "smss", "csrss", "wininit", "winlogon", "services", "lsass",
            "svchost", "explorer", "dwm", "sihost", "taskhostw", "runtimebroker", "fontdrvhost",
            "ctfmon", "searchhost", "shellexperiencehost", "startmenuexperiencehost",
            "textinputhost", "audiodg", "spoolsv", "msmpeng", "securityhealthservice",
            "securityhealthsystray", "nissrv", "wmiprvse", "dllhost", "searchindexer",
            "searchprotocolhost", "searchfilterhost", "applicationframehost", "lockapp",
            "logonui", "userinit", "winlogon", "consent", "securityhealthhost",
            "chsisvr", "sogouinput", "qqpinyin", "baidupinyin", "wpscloudsvr",
            "wechat", "weixin", "qq", "tim", "dingtalk", "telegram", "whatsapp",
            "alipay", "taobao", "jd", "pdd", "feishu", "lark", "slack", "discord",
            "teams", "ms-teams", "zoom", "skype",
            "photos", "microsoft.photos", "phoneexperiencehost", "yourphone",
            "widgets", "widgetservice", "crossdevice", "crossdeviceresume",
            "xgworkshell", "xgflow", "xgruntimebroker", "xgworkphone", "xgwork",
            "pip", "pip_main",
            "softlandingtask",
            "vgc", "vgtray", "vgk", "easyanticheat", "easyanticheat_eos", "beservice",
            "battleye", "ace-guard", "acegame", "tenprotect", "tp3helper",
            "chrome", "msedge", "firefox", "brave", "opera", "chromium", "vivaldi",
            "iexplore", "360se", "360chrome", "qqbrowser", "sogouexplorer",
            "msedgewebview2", "webviewhost",
            "code", "devenv", "idea64", "pycharm64", "webstorm64", "clion64", "goland64",
            "androidstudio64", "studio64", "vbcscompiler", "msbuild", "csc", "dotnet",
            "nuget", "node", "java", "javaw", "python", "pythonw", "git", "cmake",
            "ninja", "clang", "gcc", "gdb", "lldb",
            "unity", "unityhub", "unity.licensing.client", "unitylicensingclient",
            "mumunxmain", "mumu", "nemu", "ldplayer", "bluestacks", "bluestacks_nxt",
            "nox", "memu", "genymotion", "mumunxservice",
            "tabtip", "aha_doctor", "adb", "appactions", "cefview", "cefviewwing", "maxsun",
            "onedrive", "dropbox", "googledrivefs", "baidunetdisk", "baiduyunguanjia",
            "quarkclouddrive", "alipan", "aliyundrive", "115chrome", "lanzou",
            "steam", "steamwebhelper", "epicgameslauncher", "wegame", "battle.net",
            "riotclient", "riotclientservices", "ubisoftconnect", "goggalaxy",
            "gameviewer", "todesk", "sunlogin", "rustdesk", "anydesk", "parsec",
            "moonlight", "steamlink", "esrv", "file_utils_host",
            "nvidia share", "nvidia overlay", "nvidia app", "nvapp", "nvogre",
            "nvcontainer", "nvsphelper64",
            "amd overlay", "radeon overlay", "rtss", "msi afterburner", "afterburner",
            "wallpaperengine", "wallpaper engine",
            "radeonsoftware",
            "armourycrate", "msicenter", "asusframework", "gigabytecontrolcenter",
            "audio", "realtek", "waves", "nahimic", "dolby", "sonicstudio",
            "vmware", "vmware-vmx", "virtualbox", "vboxheadless", "qemu-system",
            "docker", "com.docker.backend", "wsl", "wslservice", "vmmem",
            "taskmgr", "regedit", "mmc", "eventvwr", "perfmon", "resmon",
            "powershell", "pwsh", "cmd", "conhost", "windowsterminal", "openconsole",
            "doubao", "bytedance", "feishu"
        };

        private static readonly string[] MediaStems = new[] {
            "spotify", "cloudmusic", "qqmusic", "kuwo", "kugou", "foobar2000", "musicbee",
            "aimp", "potplayer", "potplayermini64", "vlc", "mpv", "obs64", "obs32",
            "wmplayer", "groove", "itunes", "applemusic", "tidal", "deezer", "audacity",
            "douyin", "tiktok", "aweme", "bilibili", "ixigua", "kuaishou", "xiaohongshu",
            "抖音", "哔哩哔哩", "小红书", "快手", "爱奇艺", "腾讯视频", "优酷"
        };

        private static readonly string[] BrowserStems = new[] {
            "chrome", "msedge", "firefox", "brave", "opera", "chromium", "vivaldi",
            "iexplore", "360se", "360chrome", "qqbrowser", "sogouexplorer", "msedgewebview2"
        };

        private readonly HashSet<int> _frozen = new HashSet<int>();
        private readonly Dictionary<int, long> _frozenIdentity = new Dictionary<int, long>();
        private readonly Dictionary<int, CpuState> _cpu = new Dictionary<int, CpuState>();
        private readonly Dictionary<int, DateTime> _activeAt = new Dictionary<int, DateTime>();
        private readonly Dictionary<string, string> _descriptionCache = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        private readonly List<int> _selfFrozenThisSession = new List<int>();
        private string _dataDir;
        private string _stateFile;
        private string _usageFile;
        private Dictionary<string, UsageInfo> _usage = new Dictionary<string, UsageInfo>(StringComparer.OrdinalIgnoreCase);
        private string _lastForegroundStem;
        private DateTime _lastUsageSave = DateTime.MinValue;
        private int _selfPid;
        private int _lastMemoryLoad;
        private DateTime _lastAutoFreeze = DateTime.MinValue;
        private DateTime _lastAutoTidy = DateTime.MinValue;
        private bool _disposed;

        public BackgroundCenter()
        {
            _selfPid = Process.GetCurrentProcess().Id;
        }

        public int FrozenCount { get { return _frozen.Count; } }

        public void Initialize(string dataDir)
        {
            _dataDir = dataDir;
            _stateFile = Path.Combine(dataDir, "bg-frozen.txt");
            _usageFile = Path.Combine(dataDir, "bg-usage.txt");
            LoadUsage();
            RecoverOrphans();
        }

        public BackgroundScanResult Scan(XseConfig cfg, bool allowAutoFreeze)
        {
            var result = new BackgroundScanResult();
            var now = DateTime.Now;

            uint foregroundPid = 0;
            IntPtr fg = GetForegroundWindow();
            bool fgFullscreen = false;
            if (fg != IntPtr.Zero)
            {
                GetWindowThreadProcessId(fg, out foregroundPid);
                fgFullscreen = IsFullscreen(fg);
            }

            var visible = CollectVisibleWindows();
            var audioPids = GetAudioProcessPids();
            var parents = CollectParents();

            var raw = new List<BackgroundItem>();
            foreach (var p in Process.GetProcesses())
            {
                try
                {
                    int pid = p.Id;
                    if (pid <= 4 || pid == _selfPid) continue;
                    string name = p.ProcessName;
                    if (string.IsNullOrEmpty(name)) continue;

                    string path = TryGetPath(pid);
                    bool hasPath = !string.IsNullOrEmpty(path);
                    long startTicks = TryGetStartTicks(pid);
                    long ws = 0;
                    try { ws = p.WorkingSet64; } catch { }
                    bool system = IsSystemPath(path);

                    bool isForeground = pid == (int)foregroundPid;
                    bool isVisible = visible.ContainsKey(pid);
                    bool audio = audioPids.Contains(pid);
                    if (isForeground) TrackUsage(name, path);
                    double cpu = SampleCpu(pid, startTicks, p);
                    long io = SampleIo(pid, startTicks);
                    bool ioActive = io >= 96L * 1024L; // 约 96 KB/s，避免把普通轮询当下载

                    bool frozen = _frozen.Contains(pid) && _frozenIdentity.ContainsKey(pid) &&
                                  _frozenIdentity[pid] == startTicks;

                    string protectReason = ProtectReason(name, path, pid, foregroundPid, parents, isForeground, isVisible, audio, cfg);
                    bool protectedProc = protectReason != null;

                    if (frozen)
                    {
                        cpu = 0;
                        io = 0;
                        ioActive = false;
                    }

                    bool active = isForeground || isVisible || audio || ioActive || cpu >= 0.8;
                    if (active && !frozen)
                    {
                        _activeAt[pid] = now;
                    }
                    else if (!_activeAt.ContainsKey(pid))
                    {
                        _activeAt[pid] = frozen ? now.AddMinutes(-120) : now;
                    }

                    var item = new BackgroundItem
                    {
                        Name = name,
                        Pid = pid,
                        Identity = startTicks,
                        Path = path,
                        WindowTitle = visible.ContainsKey(pid) ? visible[pid] : "",
                        MemoryBytes = ws,
                        Foreground = isForeground,
                        Visible = isVisible,
                        AudioActive = audio,
                        IoActive = ioActive,
                        Protected = protectedProc,
                        SystemProcess = system,
                        HasPath = hasPath,
                        Frozen = frozen,
                        CpuPercent = cpu,
                        IoBytesPerSec = io,
                        LastActive = _activeAt[pid],
                        CanSelect = !protectedProc,
                        StatusNote = frozen ? "已由 XSE 挂起，点击可立即恢复" : "",
                        ProtectedReason = protectReason
                    };
                    item.Category = CategoryFor(item);
                    item.CategoryKey = CategoryKeyFor(item);
                    item.CategoryColor = CategoryColorFor(item.CategoryKey);

                    item.IdleSeconds = (int)Math.Max(0, (now - item.LastActive).TotalSeconds);
                    item.CanFreeze = !protectedProc && !frozen && !isForeground && !isVisible &&
                                     !audio && !ioActive && !fgFullscreen && ws >= 20L * 1024 * 1024;

                    raw.Add(item);
                }
                catch { }
                finally
                {
                    try { p.Dispose(); } catch { }
                }
            }

            // 冻结后的进程可能暂时无法从常规扫描取得路径/名称；
            // 保留占位行，确保“已冻结”不会从 UI 消失，也避免误清状态文件。
            var rawPids = new HashSet<int>(raw.Select(x => x.Pid));
            foreach (int pid in _frozen.ToList())
            {
                if (rawPids.Contains(pid)) continue;
                try
                {
                    using (var p = Process.GetProcessById(pid))
                    {
                        long identity = _frozenIdentity.ContainsKey(pid) ? _frozenIdentity[pid] : TryGetStartTicks(pid);
                        var item = new BackgroundItem
                        {
                            Name = p.ProcessName,
                            Pid = pid,
                            Identity = identity,
                            Path = TryGetPath(pid),
                            MemoryBytes = p.WorkingSet64,
                            Frozen = true,
                            Protected = true,
                            HasPath = false,
                            CanSelect = false,
                            CanFreeze = false,
                            StatusNote = "已冻结 · 常规扫描暂不可见",
                            ProtectedReason = "XSE 已挂起，等待恢复",
                            LastActive = now.AddMinutes(-120)
                        };
                        item.Category = "已冻结";
                        item.CategoryKey = "frozen";
                        item.CategoryColor = CategoryColorFor("frozen");
                        raw.Add(item);
                        rawPids.Add(pid);
                    }
                }
                catch { }
            }

            // 清理已退出的冻结登记，保证状态文件不会无限膨胀
            CleanupFrozen(raw);

            var ordered = raw.OrderByDescending(x => x.Frozen)
                .ThenByDescending(x => x.Frozen ? 1 : 0)
                .ThenByDescending(x => FreezableRank(x, cfg))
                .ThenByDescending(x => x.MemoryBytes)
                .Take(80).ToList();

            result.Items = ordered;
            result.ProcessCount = raw.Count;
            result.BackgroundCount = raw.Count(x => !x.Protected && !x.SystemProcess);
            result.FreezableCount = raw.Count(x => x.CanFreeze);
            result.ProtectedCount = raw.Count(x => x.Protected);
            result.AudioCount = raw.Count(x => x.AudioActive);
            result.ActiveCount = raw.Count(x => x.IoActive);
            result.BackgroundBytes = raw.Where(x => !x.Foreground && !x.SystemProcess).Sum(x => x.MemoryBytes);
            result.MemoryLoad = ReadMemoryLoad();
            _lastMemoryLoad = result.MemoryLoad;

            result.Message = string.Format("扫描 {0} 个进程 · 可冻结 {1} 个 · 已冻结 {2} 个 · 内存压力 {3}%",
                result.ProcessCount, result.FreezableCount, _frozen.Count, result.MemoryLoad);

            if (allowAutoFreeze)
            {
                int frozen = AutoFreeze(result.Items, cfg);
                if (frozen > 0)
                {
                    result.Message += string.Format(" · 本轮自动冻结 {0} 个", frozen);
                    result.FrozenThisPass = frozen;
                }
            }

            if (cfg.BackgroundAutoTidy && result.MemoryLoad >= 78 &&
                (now - _lastAutoTidy).TotalMinutes >= 5)
            {
                int tidied = Organize(result.Items, false, cfg);
                _lastAutoTidy = now;
                if (tidied > 0) result.Message += string.Format(" · 低压整理 {0} 个", tidied);
            }

            return result;
        }

        public bool Freeze(BackgroundItem item, out string message)
        {
            message = "";
            if (item == null) return false;
            if (item.Pid <= 4) { message = "系统进程不可冻结"; return false; }
            if (item.Protected) { message = "受保护进程不可冻结：" + item.ProtectedReason; return false; }
            if (item.Frozen) { message = "该进程已经冻结"; return true; }
            if (item.Foreground) { message = "前台应用不可冻结"; return false; }
            if (item.Visible) { message = "有可见窗口的应用不可冻结"; return false; }
            if (item.AudioActive) { message = "正在播放音频的应用不可冻结"; return false; }
            if (!item.HasPath) { message = "无法确认程序路径，安全起见不冻结"; return false; }

            IntPtr h = OpenProcess(PROCESS_SUSPEND_RESUME | PROCESS_QUERY_LIMITED_INFORMATION, false, (uint)item.Pid);
            if (h == IntPtr.Zero)
            {
                message = "没有挂起权限（可能需要管理员，或进程已退出）";
                return false;
            }
            try
            {
                int status = NtSuspendProcess(h);
                if (status < 0)
                {
                    message = "挂起失败（NTSTATUS 0x" + status.ToString("X8") + "）";
                    return false;
                }
                _frozen.Add(item.Pid);
                _frozenIdentity[item.Pid] = item.Identity;
                if (!_selfFrozenThisSession.Contains(item.Pid)) _selfFrozenThisSession.Add(item.Pid);
                item.Frozen = true;
                item.CpuPercent = 0;
                item.IoBytesPerSec = 0;
                item.CanFreeze = false;
                item.StatusNote = "已冻结";
                SaveFrozenState();
                message = "已冻结 " + item.Name + "（点击恢复可立即唤醒）";
                return true;
            }
            finally { CloseHandle(h); }
        }

        public bool Thaw(BackgroundItem item, out string message)
        {
            message = "";
            if (item == null) return false;
            IntPtr h = OpenProcess(PROCESS_SUSPEND_RESUME | PROCESS_QUERY_LIMITED_INFORMATION, false, (uint)item.Pid);
            if (h == IntPtr.Zero)
            {
                ForgetFrozen(item.Pid);
                message = "进程已退出，冻结登记已清理";
                return true;
            }
            try
            {
                int status = NtResumeProcess(h);
                if (status < 0)
                {
                    message = "恢复失败（NTSTATUS 0x" + status.ToString("X8") + "）";
                    return false;
                }
                ForgetFrozen(item.Pid);
                item.Frozen = false;
                item.StatusNote = "已解除冻结";
                _activeAt[item.Pid] = DateTime.Now;
                message = "已恢复 " + item.Name;
                return true;
            }
            finally { CloseHandle(h); }
        }

        public int ThawAll(out int failed)
        {
            failed = 0;
            var pids = _frozen.ToList();
            int ok = 0;
            foreach (int pid in pids)
            {
                IntPtr h = OpenProcess(PROCESS_SUSPEND_RESUME | PROCESS_QUERY_LIMITED_INFORMATION, false, (uint)pid);
                if (h == IntPtr.Zero)
                {
                    ForgetFrozen(pid);
                    continue;
                }
                try
                {
                    int status = NtResumeProcess(h);
                    if (status >= 0) { ok++; ForgetFrozen(pid); }
                    else failed++;
                }
                finally { CloseHandle(h); }
            }
            _frozen.Clear();
            _frozenIdentity.Clear();
            SaveFrozenState();
            return ok;
        }

        public int Organize(IEnumerable<BackgroundItem> items, bool includeActive, XseConfig cfg)
        {
            int done = 0;
            foreach (var item in items)
            {
                if (item.Frozen || item.Protected || item.Foreground) continue;
                if (!includeActive && (item.Visible || item.AudioActive || item.IoActive)) continue;
                if (item.MemoryBytes < 18L * 1024 * 1024) continue;

                bool any = false;
                try
                {
                    if (item.MemoryBytes >= 40L * 1024 * 1024 && EmptyWorkingSetForPid(item.Pid)) any = true;
                }
                catch { }
                try { if (Native.EcoSet(item.Pid, true) != 0) any = true; } catch { }
                try { if (Native.xse_mem_set(item.Pid, 2) != 0) any = true; } catch { }
                try { if (Native.xse_affinity_apply(item.Pid, 0) != 0) any = true; } catch { }
                try { Native.xse_cpusets_apply(item.Pid, 0); } catch { }
                if (any) { done++; item.StatusNote = "已整理"; }
            }
            return done;
        }

        public bool CloseItem(BackgroundItem item, bool force, out string message)
        {
            message = "";
            try
            {
                var p = Process.GetProcessById(item.Pid);
                bool gentle = false;
                if (!item.Frozen && !force)
                {
                    try { gentle = p.CloseMainWindow(); } catch { }
                    if (gentle) { try { p.WaitForExit(2000); } catch { } }
                }
                bool alive = true;
                try { alive = !p.HasExited; } catch { alive = false; }
                if (alive) p.Kill();
                try { p.WaitForExit(3000); } catch { }
                ForgetFrozen(item.Pid);
                message = "已结束 " + item.Name;
                return true;
            }
            catch (Exception ex)
            {
                message = "结束失败：" + ex.Message;
                return false;
            }
        }

        public List<BackgroundItem> NoiseCandidates(IEnumerable<BackgroundItem> items)
        {
            var list = new List<BackgroundItem>();
            foreach (var item in items)
            {
                if (item == null || item.Frozen || item.Foreground || item.Visible || item.AudioActive ||
                    item.IoActive || item.Protected || item.SystemProcess || !item.HasPath) continue;
                if (item.IdleSeconds < 600) continue;
                if (!IsNoiseName(item.Name)) continue;
                list.Add(item);
            }
            return list;
        }

        public int CleanNoise(IEnumerable<BackgroundItem> items, out List<string> names, out int failed)
        {
            names = new List<string>();
            failed = 0;
            foreach (var item in NoiseCandidates(items))
            {
                try
                {
                    using (var p = Process.GetProcessById(item.Pid))
                    {
                        p.Kill();
                        try { p.WaitForExit(2000); } catch { }
                    }
                    names.Add(item.Name + " (" + item.Pid + ")");
                }
                catch { failed++; }
            }
            return names.Count;
        }

        private static bool IsNoiseName(string name)
        {
            if (string.IsNullOrEmpty(name)) return false;
            string n = name.Replace(" ", "").Replace("-", "").Replace("_", "").ToLowerInvariant();
            // Windows 自身更新/维护进程不碰
            if (n.Contains("trustedinstaller") || n.Contains("tiworker") || n.Contains("wuauclt") ||
                n.Contains("usoclient") || n.Contains("mousocoreworker") || n.Contains("softwareprotection") ||
                n.Contains("windowsupdate") || n.Contains("update orchestrator")) return false;
            string[] patterns = { "updater", "updatehelper", "updateservice", "setup", "installer",
                                  "telemetry", "crashpad", "crashreporter", "feedback", "diagnostic" };
            foreach (var p in patterns) if (n.Contains(p)) return true;
            return false;
        }

        private int AutoFreeze(List<BackgroundItem> items, XseConfig cfg)
        {
            if (!cfg.BackgroundAutoFreeze) return 0;
            if ((DateTime.Now - _lastAutoFreeze).TotalSeconds < 12) return 0;

            int cap = cfg.BackgroundPreset == "aggressive" ? 8 : (cfg.BackgroundPreset == "conservative" ? 2 : 4);
            if (CpuProfile.LowEnd) cap = Math.Min(cap, 2);
            int frozen = 0;
            foreach (var item in items)
            {
                if (frozen >= cap) break;
                if (!item.CanFreeze) continue;
                if (item.MemoryBytes < (cfg.BackgroundPreset == "aggressive" ? 18L : 28L) * 1024L * 1024L) continue;
                if (item.IdleSeconds < cfg.BackgroundIdleMinutes * 60) continue;
                string msg;
                if (Freeze(item, out msg)) frozen++;
            }
            if (frozen > 0) _lastAutoFreeze = DateTime.Now;
            return frozen;
        }

        private static double FreezableRank(BackgroundItem item, XseConfig cfg)
        {
            if (item.CanFreeze) return 1000 + item.MemoryBytes;
            if (item.Frozen) return 900;
            if (item.Foreground) return 800;
            if (item.Visible) return 700;
            if (item.AudioActive) return 650;
            if (item.Protected) return 600;
            if (item.IoActive) return 550;
            return item.MemoryBytes;
        }

        private static string CategoryFor(BackgroundItem item)
        {
            if (item.Frozen) return "已冻结";
            if (item.Foreground) return "前台";
            if (item.Visible) return "可见窗口";
            if (item.AudioActive) return "音频占用";
            if (item.IoActive) return "I/O 活跃";
            if (item.Protected) return "受保护";
            if (item.CanFreeze) return "深度后台";
            return "后台驻留";
        }

        private static string CategoryKeyFor(BackgroundItem item)
        {
            if (item.Frozen) return "frozen";
            if (item.Foreground) return "foreground";
            if (item.Visible) return "visible";
            if (item.AudioActive || item.IoActive) return "active";
            if (item.Protected) return "protected";
            if (item.CanFreeze) return "deep";
            return "background";
        }

        private static string CategoryColorFor(string key)
        {
            switch (key)
            {
                case "foreground": return "#3DDC97";
                case "visible": return "#6FA8FF";
                case "active": return "#F0B45A";
                case "frozen": return "#A78BFA";
                case "protected": return "#5F6B7C";
                case "deep": return "#7DE2D1";
                default: return "#8A93A3";
            }
        }

        private string ProtectReason(string name, string path, int pid, uint foregroundPid,
                                     Dictionary<int, int> parents, bool isForeground, bool isVisible,
                                     bool audio, XseConfig cfg)
        {
            if (!string.IsNullOrEmpty(path))
            {
                string stem = Path.GetFileNameWithoutExtension(path).ToLowerInvariant();
                if (IsUserWhitelisted(stem, cfg)) return "常用白名单";
                if (IsFrequentApp(stem)) return "常用软件保活";
            }

            if (IsProtectedName(name)) return "系统/关键组件";
            if (IsMediaStem(name)) return "媒体/音频保护";
            if (IsBrowserStem(name)) return "浏览器内核";

            if (string.IsNullOrEmpty(path))
                return "无路径访问权限";

            if (IsSystemPath(path)) return "系统目录进程";

            if (isForeground) return "当前前台";
            if (isVisible) return "有可见窗口";
            if (audio) return "正在播放音频";

            int cursor = pid;
            for (int depth = 0; depth < 12 && cursor > 4; depth++)
            {
                int parent = parents.ContainsKey(cursor) ? parents[cursor] : 0;
                if (parent <= 4 || parent == cursor) break;
                if (parent == (int)foregroundPid) return "前台应用子进程";
                string parentName = TryGetName(parent);
                if (IsMediaStem(parentName)) return "媒体进程子进程";
                if (IsBrowserStem(parentName)) return "浏览器子进程";
                cursor = parent;
            }

            if (name.Equals("msedgewebview2", StringComparison.OrdinalIgnoreCase)) return "WebView 宿主";
            if (name.Equals("rundll32", StringComparison.OrdinalIgnoreCase) ||
                name.Equals("regsvr32", StringComparison.OrdinalIgnoreCase)) return "系统宿主";
            return null;
        }

        private static bool IsProtectedName(string name)
        {
            if (string.IsNullOrEmpty(name)) return false;
            if (ProtectedNames.Contains(name)) return true;
            string compact = name.Replace(" ", "").Replace("-", "").Replace("_", "");
            if (compact.StartsWith("xg", StringComparison.OrdinalIgnoreCase)) return true;
            foreach (var n in ProtectedNames)
            {
                string c = n.Replace(" ", "").Replace("-", "").Replace("_", "");
                if (c.Equals(compact, StringComparison.OrdinalIgnoreCase)) return true;
                if (c.Length >= 4 && compact.IndexOf(c, StringComparison.OrdinalIgnoreCase) >= 0) return true;
            }
            return false;
        }

        private static bool IsUserWhitelisted(string stem, XseConfig cfg)
        {
            if (cfg == null) return false;
            foreach (var path in cfg.BgAllow)
            {
                string p = Path.GetFileNameWithoutExtension(path);
                if (string.Equals(p, stem, StringComparison.OrdinalIgnoreCase)) return true;
            }
            foreach (var path in cfg.BgKeep)
            {
                string p = Path.GetFileNameWithoutExtension(path);
                if (string.Equals(p, stem, StringComparison.OrdinalIgnoreCase)) return true;
            }
            foreach (var path in cfg.Allow)
            {
                string p = Path.GetFileNameWithoutExtension(path);
                if (string.Equals(p, stem, StringComparison.OrdinalIgnoreCase)) return true;
            }
            return false;
        }

        private bool IsFrequentApp(string stem)
        {
            if (string.IsNullOrEmpty(stem)) return false;
            UsageInfo info;
            if (!_usage.TryGetValue(stem, out info)) return false;
            if (info.Count < 3) return false;
            long sevenDays = TimeSpan.FromDays(7).Ticks;
            return DateTime.UtcNow.Ticks - info.LastTicks <= sevenDays;
        }

        private void TrackUsage(string name, string path)
        {
            if (string.IsNullOrEmpty(name) || IsSystemPath(path)) return;
            string stem = Path.GetFileNameWithoutExtension(path ?? name);
            if (string.IsNullOrEmpty(stem)) return;
            if (string.Equals(stem, _lastForegroundStem, StringComparison.OrdinalIgnoreCase)) return;
            _lastForegroundStem = stem;
            UsageInfo info;
            if (!_usage.TryGetValue(stem, out info))
            {
                info = new UsageInfo();
                _usage[stem] = info;
            }
            info.Count++;
            info.LastTicks = DateTime.UtcNow.Ticks;
            if ((DateTime.UtcNow - _lastUsageSave).TotalSeconds >= 60) SaveUsage();
        }

        private void LoadUsage()
        {
            try
            {
                if (string.IsNullOrEmpty(_usageFile) || !File.Exists(_usageFile)) return;
                foreach (var line in File.ReadAllLines(_usageFile))
                {
                    var parts = line.Split('|');
                    if (parts.Length != 3) continue;
                    int count;
                    long ticks;
                    if (!int.TryParse(parts[1], out count) || !long.TryParse(parts[2], out ticks)) continue;
                    _usage[parts[0]] = new UsageInfo { Count = count, LastTicks = ticks };
                }
            }
            catch { }
        }

        private void SaveUsage()
        {
            if (string.IsNullOrEmpty(_usageFile)) return;
            try
            {
                Directory.CreateDirectory(Path.GetDirectoryName(_usageFile));
                var lines = new List<string>();
                foreach (var kv in _usage)
                    if (kv.Value.Count > 0) lines.Add(kv.Key + "|" + kv.Value.Count + "|" + kv.Value.LastTicks);
                File.WriteAllLines(_usageFile, lines.ToArray());
                _lastUsageSave = DateTime.UtcNow;
            }
            catch { }
        }

        private static bool IsMediaStem(string name)
        {
            if (string.IsNullOrEmpty(name)) return false;
            string lower = name.ToLowerInvariant();
            foreach (var s in MediaStems) if (lower.Contains(s)) return true;
            return false;
        }

        private static bool IsBrowserStem(string name)
        {
            if (string.IsNullOrEmpty(name)) return false;
            string lower = name.ToLowerInvariant();
            foreach (var s in BrowserStems) if (lower.Contains(s)) return true;
            return false;
        }

        private static bool IsSystemPath(string path)
        {
            if (string.IsNullOrEmpty(path)) return false;
            string lower = path.ToLowerInvariant();
            string windows = Environment.GetFolderPath(Environment.SpecialFolder.Windows).ToLowerInvariant();
            return lower.StartsWith(windows + "\\system32\\") || lower.StartsWith(windows + "\\syswow64\\") ||
                   lower.StartsWith(windows + "\\winsxs\\");
        }

        private Dictionary<int, string> CollectVisibleWindows()
        {
            var map = new Dictionary<int, string>();
            EnumWindows(delegate(IntPtr h, IntPtr l)
            {
                try
                {
                    if (!IsWindowVisible(h) || IsIconic(h)) return true;
                    int cloaked = 0;
                    try { DwmGetWindowAttribute(h, 14, out cloaked, sizeof(int)); } catch { }
                    if (cloaked != 0) return true;
                    uint pid = 0;
                    GetWindowThreadProcessId(h, out pid);
                    if (pid <= 4) return true;
                    var sb = new StringBuilder(260);
                    GetWindowText(h, sb, sb.Capacity);
                    int key = (int)pid;
                    if (!map.ContainsKey(key) || (sb.Length > 0 && map[key].Length == 0))
                        map[key] = sb.ToString();
                }
                catch { }
                return true;
            }, IntPtr.Zero);
            return map;
        }

        // ---------- Core Audio：识别真正在发声的进程，避免把音乐/视频/会议冻住 ----------

        [ComImport, Guid("BCDE0395-E52F-467C-8E3D-C4579291692E")]
        private class MMDeviceEnumeratorComObject { }

        [ComImport, Guid("A95664D2-9614-4F35-A746-DE8DB63617E6"),
         InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        private interface IMMDeviceEnumerator
        {
            [PreserveSig] int EnumAudioEndpoints(int dataFlow, int stateMask,
                [MarshalAs(UnmanagedType.IUnknown)] out object devices);
            [PreserveSig] int GetDefaultAudioEndpoint(int dataFlow, int role, out IMMDevice device);
            [PreserveSig] int GetDevice([MarshalAs(UnmanagedType.LPWStr)] string id, out IMMDevice device);
            [PreserveSig] int RegisterEndpointNotificationCallback(IntPtr client);
            [PreserveSig] int UnregisterEndpointNotificationCallback(IntPtr client);
        }

        [ComImport, Guid("D666063F-1587-4E43-81F1-B948E807363F"),
         InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        private interface IMMDevice
        {
            [PreserveSig] int Activate(ref Guid iid, uint clsCtx, IntPtr activationParams,
                [MarshalAs(UnmanagedType.IUnknown)] out object iface);
            [PreserveSig] int OpenPropertyStore(uint access, out IntPtr properties);
            [PreserveSig] int GetId([MarshalAs(UnmanagedType.LPWStr)] out string id);
            [PreserveSig] int GetState(out uint state);
        }

        [ComImport, Guid("BFA971F1-4D5E-40BB-935E-967039BFBEE4"),
         InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        private interface IAudioSessionManager
        {
            [PreserveSig] int GetAudioSessionControl(ref Guid audioSessionGuid, uint streamFlags,
                out IAudioSessionControl sessionControl);
            [PreserveSig] int GetSimpleAudioVolume(ref Guid audioSessionGuid, uint streamFlags, out IntPtr audioVolume);
        }

        [ComImport, Guid("77AA99A0-1BD6-484F-8BC7-2C654C9A9B6F"),
         InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        private interface IAudioSessionManager2 : IAudioSessionManager
        {
            [PreserveSig] int GetSessionEnumerator(out IAudioSessionEnumerator sessionEnum);
            [PreserveSig] int RegisterSessionNotification(IntPtr notification);
            [PreserveSig] int UnregisterSessionNotification(IntPtr notification);
            [PreserveSig] int RegisterDuckNotification([MarshalAs(UnmanagedType.LPWStr)] string sessionId, IntPtr notification);
            [PreserveSig] int UnregisterDuckNotification(IntPtr notification);
        }

        [ComImport, Guid("E2F5BB11-0570-40CA-ACDD-3AA01277DEE8"),
         InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        private interface IAudioSessionEnumerator
        {
            [PreserveSig] int GetCount(out int count);
            [PreserveSig] int GetSession(int index, out IAudioSessionControl session);
        }

        [ComImport, Guid("F4B1A599-7266-4319-A8CA-E70ACB11E8CD"),
         InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        private interface IAudioSessionControl
        {
            [PreserveSig] int GetState(out int state);
            [PreserveSig] int GetDisplayName([MarshalAs(UnmanagedType.LPWStr)] out string name);
            [PreserveSig] int SetDisplayName([MarshalAs(UnmanagedType.LPWStr)] string name, ref Guid eventContext);
            [PreserveSig] int GetIconPath([MarshalAs(UnmanagedType.LPWStr)] out string path);
            [PreserveSig] int SetIconPath([MarshalAs(UnmanagedType.LPWStr)] string path, ref Guid eventContext);
            [PreserveSig] int GetGroupingParam(out Guid grouping);
            [PreserveSig] int SetGroupingParam(ref Guid grouping, ref Guid eventContext);
            [PreserveSig] int RegisterAudioSessionNotification(IntPtr notifications);
            [PreserveSig] int UnregisterAudioSessionNotification(IntPtr notifications);
        }

        [ComImport, Guid("BF19B7DB-6CF0-4FFB-BFCB-9DE9F5F5E2E4"),
         InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        private interface IAudioSessionControl2 : IAudioSessionControl
        {
            [PreserveSig] int GetSessionIdentifier([MarshalAs(UnmanagedType.LPWStr)] out string id);
            [PreserveSig] int GetSessionInstanceIdentifier([MarshalAs(UnmanagedType.LPWStr)] out string id);
            [PreserveSig] int GetProcessId(out uint pid);
            [PreserveSig] int IsSystemSoundsSession();
            [PreserveSig] int SetDuckingPreference(bool optOut);
        }

        private static HashSet<int> GetAudioProcessPids()
        {
            var pids = new HashSet<int>();
            object enumeratorObject = null;
            object deviceObject = null;
            object managerObject = null;
            object sessionsObject = null;
            try
            {
                Type type = Type.GetTypeFromCLSID(new Guid("BCDE0395-E52F-467C-8E3D-C4579291692E"));
                if (type == null) return pids;
                enumeratorObject = Activator.CreateInstance(type);
                var enumerator = (IMMDeviceEnumerator)enumeratorObject;
                IMMDevice device = null;
                // eRender = 0, eMultimedia = 1
                if (enumerator.GetDefaultAudioEndpoint(0, 1, out device) != 0 || device == null) return pids;
                deviceObject = device;

                Guid iid = typeof(IAudioSessionManager2).GUID;
                object manager = null;
                if (device.Activate(ref iid, 23, IntPtr.Zero, out manager) != 0 || manager == null) return pids;
                managerObject = manager;

                IAudioSessionEnumerator sessions = null;
                if (((IAudioSessionManager2)manager).GetSessionEnumerator(out sessions) != 0 || sessions == null)
                    return pids;
                sessionsObject = sessions;

                int count = 0;
                if (sessions.GetCount(out count) != 0) return pids;
                for (int i = 0; i < count; i++)
                {
                    IAudioSessionControl control = null;
                    try
                    {
                        if (sessions.GetSession(i, out control) != 0 || control == null) continue;
                        int state = 0;
                        if (control.GetState(out state) != 0 || state != 1) continue; // 1 = Active
                        var control2 = control as IAudioSessionControl2;
                        if (control2 == null) continue;
                        uint pid = 0;
                        if (control2.GetProcessId(out pid) >= 0 && pid > 4) pids.Add((int)pid);
                    }
                    catch { }
                    finally
                    {
                        if (control != null)
                        {
                            try { Marshal.ReleaseComObject(control); } catch { }
                        }
                    }
                }
            }
            catch { }
            finally
            {
                try { if (sessionsObject != null) Marshal.ReleaseComObject(sessionsObject); } catch { }
                try { if (managerObject != null) Marshal.ReleaseComObject(managerObject); } catch { }
                try { if (deviceObject != null) Marshal.ReleaseComObject(deviceObject); } catch { }
                try { if (enumeratorObject != null) Marshal.ReleaseComObject(enumeratorObject); } catch { }
            }
            return pids;
        }

        private static bool IsFullscreen(IntPtr hwnd)
        {
            if (hwnd == IntPtr.Zero || !IsWindowVisible(hwnd) || IsIconic(hwnd)) return false;
            RECT r;
            if (!GetWindowRect(hwnd, out r)) return false;
            var mi = new MONITORINFO { cbSize = Marshal.SizeOf(typeof(MONITORINFO)) };
            IntPtr mon = MonitorFromWindow(hwnd, 2);
            if (mon == IntPtr.Zero || !GetMonitorInfo(mon, ref mi)) return false;
            const int tol = 3;
            return r.Left <= mi.rcMonitor.Left + tol && r.Top <= mi.rcMonitor.Top + tol &&
                   r.Right >= mi.rcMonitor.Right - tol && r.Bottom >= mi.rcMonitor.Bottom - tol;
        }

        private Dictionary<int, int> CollectParents()
        {
            var map = new Dictionary<int, int>();
            foreach (var p in Process.GetProcesses())
            {
                try { map[p.Id] = 0; } catch { } finally { try { p.Dispose(); } catch { } }
            }
            // 用 WMI 太重；从进程命令行拿父进程不可靠，这里用 .NET 的父子关系快照代价高。
            // Windows 进程没有公开的 PPID API，使用 NtQueryInformationProcess 读取 InheritedFromUniqueProcessId。
            foreach (var p in Process.GetProcesses())
            {
                try
                {
                    int parent = ReadParentPid(p.Id);
                    if (parent > 4) map[p.Id] = parent;
                }
                catch { }
                finally { try { p.Dispose(); } catch { } }
            }
            return map;
        }

        [StructLayout(LayoutKind.Sequential)]
        private struct PROCESS_BASIC_INFORMATION
        {
            public IntPtr ExitStatus;
            public IntPtr PebBaseAddress;
            public IntPtr AffinityMask;
            public IntPtr BasePriority;
            public IntPtr UniqueProcessId;
            public IntPtr InheritedFromUniqueProcessId;
        }

        [DllImport("ntdll.dll")]
        private static extern int NtQueryInformationProcess(IntPtr process, int cls,
            ref PROCESS_BASIC_INFORMATION info, int size, out int returnLength);

        private static int ReadParentPid(int pid)
        {
            IntPtr h = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, (uint)pid);
            if (h == IntPtr.Zero) return 0;
            try
            {
                var info = new PROCESS_BASIC_INFORMATION();
                int ret = 0;
                int status = NtQueryInformationProcess(h, 0, ref info, Marshal.SizeOf(info), out ret);
                if (status < 0) return 0;
                return (int)(long)info.InheritedFromUniqueProcessId;
            }
            catch { return 0; }
            finally { CloseHandle(h); }
        }

        private static string TryGetName(int pid)
        {
            try
            {
                using (var p = Process.GetProcessById(pid)) return p.ProcessName;
            }
            catch { return ""; }
        }

        private static string TryGetPath(int pid)
        {
            IntPtr h = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, (uint)pid);
            if (h == IntPtr.Zero) return null;
            try
            {
                var sb = new StringBuilder(520);
                int size = sb.Capacity;
                if (QueryFullProcessImageName(h, 0, sb, ref size) && size > 0)
                {
                    sb.Length = size;
                    return sb.ToString();
                }
                return null;
            }
            catch { return null; }
            finally { CloseHandle(h); }
        }

        private static long TryGetStartTicks(int pid)
        {
            IntPtr h = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, (uint)pid);
            if (h == IntPtr.Zero) return 0;
            try
            {
                FILETIME c, e, k, u;
                if (!GetProcessTimes(h, out c, out e, out k, out u)) return 0;
                return ((long)c.High << 32) | c.Low;
            }
            catch { return 0; }
            finally { CloseHandle(h); }
        }

        private double SampleCpu(int pid, long identity, Process p)
        {
            if (identity == 0) return 0;
            long totalMs = 0;
            try
            {
                TimeSpan t = p.TotalProcessorTime;
                totalMs = (long)t.TotalMilliseconds;
            }
            catch { return 0; }

            var st = _cpu.ContainsKey(pid) ? _cpu[pid] : null;
            var now = DateTime.Now;
            if (st == null)
            {
                st = new CpuState();
                st.TotalMs = totalMs;
                st.WallMs = now.Ticks / TimeSpan.TicksPerMillisecond;
                st.LastPercent = 0;
                _cpu[pid] = st;
                return 0;
            }
            long wall = now.Ticks / TimeSpan.TicksPerMillisecond;
            long deltaWall = wall - st.WallMs;
            if (deltaWall <= 0) return st.LastPercent;
            long deltaProc = totalMs - st.TotalMs;
            double cpu = deltaProc / (double)deltaWall * 100.0 / Math.Max(1, Environment.ProcessorCount);
            st.LastPercent = st.LastPercent * 0.55 + cpu * 0.45;
            st.TotalMs = totalMs;
            st.WallMs = wall;
            return st.LastPercent < 0.03 ? 0 : st.LastPercent;
        }

        private long SampleIo(int pid, long identity)
        {
            IntPtr h = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, (uint)pid);
            if (h == IntPtr.Zero) return 0;
            try
            {
                IO_COUNTERS c;
                if (!GetProcessIoCounters(h, out c)) return 0;
                var st = _cpu.ContainsKey(pid) ? _cpu[pid] : new CpuState();
                if (st.LastIoTicks == 0)
                {
                    st.LastRead = (long)c.ReadTransferCount;
                    st.LastWrite = (long)c.WriteTransferCount;
                    st.LastIoTicks = DateTime.Now.Ticks;
                    _cpu[pid] = st;
                    return 0;
                }
                long now = DateTime.Now.Ticks;
                double seconds = (now - st.LastIoTicks) / (double)TimeSpan.TicksPerSecond;
                if (seconds < 0.5) return 0;
                long delta = Math.Max(0, (long)c.ReadTransferCount - st.LastRead) +
                             Math.Max(0, (long)c.WriteTransferCount - st.LastWrite);
                st.LastRead = (long)c.ReadTransferCount;
                st.LastWrite = (long)c.WriteTransferCount;
                st.LastIoTicks = now;
                return (long)(delta / seconds);
            }
            finally { CloseHandle(h); }
        }

        private static int ReadMemoryLoad()
        {
            var ms = new MEMORYSTATUSEX { dwLength = (uint)Marshal.SizeOf(typeof(MEMORYSTATUSEX)) };
            return GlobalMemoryStatusEx(ref ms) ? (int)ms.dwMemoryLoad : 0;
        }

        private static bool EmptyWorkingSetForPid(int pid)
        {
            IntPtr h = OpenProcess(PROCESS_QUERY_INFORMATION | PROCESS_SET_QUOTA, false, (uint)pid);
            if (h == IntPtr.Zero) return false;
            try { return EmptyWorkingSet(h); }
            finally { CloseHandle(h); }
        }

        private void CleanupFrozen(List<BackgroundItem> inventory)
        {
            if (_frozen.Count == 0) return;
            var alive = new HashSet<int>(inventory.Select(i => i.Pid));
            foreach (int pid in _frozen.ToList())
            {
                if (alive.Contains(pid)) continue;
                long current = TryGetStartTicks(pid);
                long recorded = _frozenIdentity.ContainsKey(pid) ? _frozenIdentity[pid] : 0;
                if (current != 0)
                {
                    if (recorded == 0 || recorded == current) continue;
                    ForgetFrozen(pid);
                    continue;
                }
                // 取不到启动时间时，只要进程仍然存在就保留登记；
                // 重启恢复会再次核对创建时间，避免 PID 复用误恢复。
                if (ProcessExists(pid)) continue;
                ForgetFrozen(pid);
            }
            SaveFrozenState();
        }

        private static bool ProcessExists(int pid)
        {
            try
            {
                using (var p = Process.GetProcessById(pid))
                    return !p.HasExited;
            }
            catch { return false; }
        }

        private void ForgetFrozen(int pid)
        {
            _frozen.Remove(pid);
            _frozenIdentity.Remove(pid);
            SaveFrozenState();
        }

        private void SaveFrozenState()
        {
            if (string.IsNullOrEmpty(_stateFile)) return;
            try
            {
                Directory.CreateDirectory(_dataDir);
                if (_frozen.Count == 0)
                {
                    try { File.Delete(_stateFile); } catch { }
                    return;
                }
                var sb = new StringBuilder();
                foreach (int pid in _frozen)
                {
                    long id = _frozenIdentity.ContainsKey(pid) ? _frozenIdentity[pid] : 0;
                    sb.Append(pid).Append('|').Append(id).Append(Environment.NewLine);
                }
                File.WriteAllText(_stateFile, sb.ToString(), Encoding.UTF8);
            }
            catch { }
        }

        private void RecoverOrphans()
        {
            if (string.IsNullOrEmpty(_stateFile) || !File.Exists(_stateFile)) return;
            try
            {
                var lines = File.ReadAllLines(_stateFile, Encoding.UTF8);
                var recovered = new List<string>();
                foreach (var raw in lines)
                {
                    var parts = raw.Trim().Split('|');
                    if (parts.Length < 2) continue;
                    int pid = 0;
                    long id = 0;
                    try { pid = int.Parse(parts[0]); id = long.Parse(parts[1]); } catch { continue; }
                    if (pid <= 4) continue;
                    long current = TryGetStartTicks(pid);
                    if (current == 0) continue;
                    if (id != 0 && current != id)
                    {
                        recovered.Add(pid + "|" + id + " -> " + current);
                        continue;
                    }
                    IntPtr h = OpenProcess(PROCESS_SUSPEND_RESUME | PROCESS_QUERY_LIMITED_INFORMATION, false, (uint)pid);
                    if (h == IntPtr.Zero) continue;
                    try { NtResumeProcess(h); } catch { }
                    finally { CloseHandle(h); }
                    recovered.Add(pid + "|" + id);
                }
                try { File.Delete(_stateFile); } catch { }
                if (recovered.Count > 0) AppendLog("bg-recover", string.Join(",", recovered.ToArray()));
            }
            catch { }
        }

        private void AppendLog(string tag, string line)
        {
            if (string.IsNullOrEmpty(_dataDir)) return;
            try
            {
                Directory.CreateDirectory(_dataDir);
                File.AppendAllText(Path.Combine(_dataDir, "engine.log"),
                    DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss") + "  " + tag + " " + line + Environment.NewLine);
            }
            catch { }
        }

        public void Dispose()
        {
            if (_disposed) return;
            _disposed = true;
            SaveUsage();
            try
            {
                int failed = 0;
                ThawAll(out failed);
            }
            catch { }
        }
    }
}
