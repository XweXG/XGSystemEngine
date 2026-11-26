using System;
using System.Diagnostics;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.RegularExpressions;

namespace XseShell
{
    internal sealed class Executor
    {
        private const uint PROCESS_QUERY_INFORMATION = 0x0400;
        private const uint PROCESS_SET_INFORMATION = 0x0200;
        private const uint HIGH_PRIORITY_CLASS = 0x00000080;
        private const uint NORMAL_PRIORITY_CLASS = 0x00000020;

        [DllImport("user32.dll")]
        private static extern IntPtr GetForegroundWindow();

        [DllImport("user32.dll")]
        private static extern uint GetWindowThreadProcessId(IntPtr hWnd, out uint pid);

        [DllImport("kernel32.dll", SetLastError = true)]
        private static extern IntPtr OpenProcess(uint access, bool inherit, uint pid);

        [DllImport("kernel32.dll", SetLastError = true)]
        private static extern bool SetPriorityClass(IntPtr handle, uint priorityClass);

        [DllImport("kernel32.dll", SetLastError = true)]
        private static extern uint GetPriorityClass(IntPtr handle);

        [DllImport("kernel32.dll")]
        private static extern bool CloseHandle(IntPtr handle);

        private readonly string _rollbackFile;
        private readonly string _logFile;

        public Executor()
        {
            DataDir = Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                "XGSystemEngine");
            Directory.CreateDirectory(DataDir);
            _rollbackFile = Path.Combine(DataDir, "rollback.txt");
            _logFile = Path.Combine(DataDir, "engine.log");
        }

        public string DataDir { get; private set; }
        public event Action<string> Log;

        private void Emit(string message)
        {
            string line = DateTime.Now.ToString("HH:mm:ss") + "  " + message;
            try { File.AppendAllText(_logFile, line + Environment.NewLine, Encoding.UTF8); } catch { }
            var handler = Log;
            if (handler != null) handler(line);
        }

        public void ApplyPowerPlan()
        {
            string current = GetActiveScheme();
            if (string.IsNullOrEmpty(current))
            {
                Emit("电源方案：无法读取当前方案，已跳过");
                return;
            }
            AppendRollback("power|" + current);
            string result = Run("powercfg", "/setactive SCHEME_MIN");
            Emit("电源方案：切至高性能（原方案 " + current + "）" +
                 (string.IsNullOrEmpty(result) ? "" : " / " + result.Trim()));
        }

        public void BoostForeground()
        {
            IntPtr hwnd = GetForegroundWindow();
            if (hwnd == IntPtr.Zero)
            {
                Emit("前台进程：未取得前台窗口，已跳过");
                return;
            }

            uint pid;
            GetWindowThreadProcessId(hwnd, out pid);
            if (pid == 0 || pid == (uint)Process.GetCurrentProcess().Id)
            {
                Emit("前台进程：目标为本程序自身，已跳过");
                return;
            }

            IntPtr h = OpenProcess(PROCESS_QUERY_INFORMATION | PROCESS_SET_INFORMATION, false, pid);
            if (h == IntPtr.Zero)
            {
                Emit("前台进程：无访问权限（可能需要管理员），已跳过");
                return;
            }
            try
            {
                uint original = GetPriorityClass(h);
                if (original == HIGH_PRIORITY_CLASS)
                {
                    Emit("前台进程：已处于高优先级，无需调整");
                    return;
                }
                AppendRollback("prio|" + pid + "|" + original);
                bool ok = SetPriorityClass(h, HIGH_PRIORITY_CLASS);
                Emit("前台进程：PID " + pid + " 提至 HIGH " + (ok ? "成功" : "失败"));
            }
            finally
            {
                CloseHandle(h);
            }
        }

        public string RollbackAll()
        {
            if (!File.Exists(_rollbackFile)) return "无可回滚记录";

            var lines = File.ReadAllLines(_rollbackFile);
            var report = new StringBuilder();
            foreach (var raw in lines)
            {
                if (string.IsNullOrWhiteSpace(raw)) continue;
                string[] parts = raw.Split('|');
                try
                {
                    if (parts[0] == "power" && parts.Length >= 2)
                    {
                        Run("powercfg", "/setactive " + parts[1]);
                        report.AppendLine("已恢复电源方案 " + parts[1]);
                    }
                    else if (parts[0] == "prio" && parts.Length >= 3)
                    {
                        uint pid = uint.Parse(parts[1]);
                        uint cls = uint.Parse(parts[2]);
                        IntPtr h = OpenProcess(PROCESS_SET_INFORMATION, false, pid);
                        if (h != IntPtr.Zero)
                        {
                            SetPriorityClass(h, cls);
                            CloseHandle(h);
                            report.AppendLine("已恢复 PID " + pid + " 优先级");
                        }
                        else
                        {
                            report.AppendLine("PID " + pid + " 已退出，跳过");
                        }
                    }
                }
                catch (Exception ex)
                {
                    report.AppendLine("回滚失败: " + ex.Message);
                }
            }

            try { File.Delete(_rollbackFile); } catch { }
            Emit("回滚完成：" + report.ToString().Replace(Environment.NewLine, "；"));
            return report.ToString();
        }

        private void AppendRollback(string line)
        {
            try { File.AppendAllText(_rollbackFile, line + Environment.NewLine, Encoding.UTF8); }
            catch (Exception ex) { Emit("写入回滚记录失败: " + ex.Message); }
        }

        private static string GetActiveScheme()
        {
            string output = Run("powercfg", "/getactivescheme");
            var match = Regex.Match(output,
                @"([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})");
            return match.Success ? match.Groups[1].Value : null;
        }

        private static string Run(string file, string args)
        {
            try
            {
                var psi = new ProcessStartInfo(file, args)
                {
                    RedirectStandardOutput = true,
                    RedirectStandardError = true,
                    UseShellExecute = false,
                    CreateNoWindow = true
                };
                using (var p = Process.Start(psi))
                {
                    string stdout = p.StandardOutput.ReadToEnd();
                    string stderr = p.StandardError.ReadToEnd();
                    p.WaitForExit(10000);
                    return string.IsNullOrWhiteSpace(stderr) ? stdout : stdout + " " + stderr;
                }
            }
            catch
            {
                return null;
            }
        }
    }
}
