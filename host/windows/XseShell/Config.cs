using System;
using System.Collections.Generic;
using System.IO;
using System.Reflection;
using System.Collections.ObjectModel;

namespace XseShell
{
    public sealed class XseConfig
    {
        public string Intensity = "normal"; // light / normal / heavy
        public bool AutoPreload = true;
        public bool AutoSuppress = true;
        public bool Configured = false;
        public bool LowMemory = true;
        // 普通用户默认简洁首页；高级页面仍保留，可随时切回
        public bool SimpleMode = true;

        // 后台生态治理
        public bool BackgroundAutoFreeze = true;
        public bool BackgroundAutoTidy = true;
        public int BackgroundIdleMinutes = 5;
        public string BackgroundPreset = "balanced"; // conservative / balanced / aggressive
        public List<string> BgAllow = new List<string>();
        public List<string> BgKeep = new List<string>(); // 手动钉住的常用软件，永不自动冻结/清理

        // 使用频率画像：office=5,video=3,game=4,dev=2,llm=1,3d=0,web=4（0–5，5=每天）
        public Dictionary<string, int> Usage = new Dictionary<string, int>(StringComparer.OrdinalIgnoreCase);

        public List<string> Allow = new List<string>();
        public List<string> Deny = new List<string>();

        public static string FileFor(string dataDir)
        {
            return Path.Combine(dataDir, "profile.txt");
        }

        public static XseConfig Load(string dataDir)
        {
            var cfg = new XseConfig();
            try
            {
                string file = FileFor(dataDir);
                if (!File.Exists(file)) return cfg;

                foreach (var raw in File.ReadAllLines(file))
                {
                    string line = raw.Trim();
                    if (line.Length == 0 || line[0] == '#') continue;
                    int eq = line.IndexOf('=');
                    if (eq <= 0) continue;
                    string key = line.Substring(0, eq).Trim();
                    string val = line.Substring(eq + 1).Trim();

                    switch (key)
                    {
                        case "intensity": cfg.Intensity = val; break;
                        case "autopreload": cfg.AutoPreload = val == "1"; break;
                        case "autosuppress": cfg.AutoSuppress = val == "1"; break;
                        case "configured": cfg.Configured = val == "1"; break;
                        case "lowmemory": cfg.LowMemory = val == "1"; break;
                        case "simplemode": cfg.SimpleMode = val != "0"; break;
                        case "bgauto": cfg.BackgroundAutoFreeze = val == "1"; break;
                        case "bgtidy": cfg.BackgroundAutoTidy = val == "1"; break;
                        case "bgidle":
                            int mins;
                            if (int.TryParse(val, out mins)) cfg.BackgroundIdleMinutes = Math.Max(1, mins);
                            break;
                        case "bgpreset":
                            if (val == "conservative" || val == "balanced" || val == "aggressive")
                                cfg.BackgroundPreset = val;
                            break;
                        case "bgallow": if (val.Length > 0) cfg.BgAllow.Add(val); break;
                        case "bgkeep": if (val.Length > 0) cfg.BgKeep.Add(val); break;
                        case "allow": if (val.Length > 0) cfg.Allow.Add(val); break;
                        case "deny": if (val.Length > 0) cfg.Deny.Add(val); break;
                        case "usage":
                            foreach (var part in val.Split(new[] { ',' }, StringSplitOptions.RemoveEmptyEntries))
                            {
                                int c = part.IndexOf('=');
                                if (c <= 0) continue;
                                int n;
                                if (int.TryParse(part.Substring(c + 1).Trim(), out n))
                                    cfg.Usage[part.Substring(0, c).Trim()] = n;
                            }
                            break;
                    }
                }
            }
            catch { }
            return cfg;
        }

        public void Save(string dataDir)
        {
            try
            {
                Directory.CreateDirectory(dataDir);
                var lines = new List<string>
                {
                    "# XG SYSTEM ENGINE 用户画像",
                    "intensity=" + Intensity,
                    "autopreload=" + (AutoPreload ? "1" : "0"),
                    "autosuppress=" + (AutoSuppress ? "1" : "0"),
                    "configured=" + (Configured ? "1" : "0"),
                    "lowmemory=" + (LowMemory ? "1" : "0"),
                    "simplemode=" + (SimpleMode ? "1" : "0"),
                    "bgauto=" + (BackgroundAutoFreeze ? "1" : "0"),
                    "bgtidy=" + (BackgroundAutoTidy ? "1" : "0"),
                    "bgidle=" + BackgroundIdleMinutes,
                    "bgpreset=" + BackgroundPreset
                };
                if (Usage.Count > 0)
                {
                    var parts = new List<string>();
                    foreach (var kv in Usage) parts.Add(kv.Key + "=" + kv.Value);
                    lines.Add("usage=" + string.Join(",", parts.ToArray()));
                }
                foreach (var a in Allow) lines.Add("allow=" + a);
                foreach (var d in Deny) lines.Add("deny=" + d);
                foreach (var b in BgAllow) lines.Add("bgallow=" + b);
                foreach (var k in BgKeep) lines.Add("bgkeep=" + k);
                File.WriteAllLines(FileFor(dataDir), lines.ToArray());
            }
            catch { }
        }
    }

    // 使用频率画像 → 自动挑出常用程序 / 可关闭程序
    public static class UsageProfile
    {
        public static readonly string[] Keys = { "office", "web", "game", "video", "llm", "3d", "dev" };

        public static string Label(string key)
        {
            switch (key)
            {
                case "office": return "办公文档";
                case "web": return "浏览器";
                case "game": return "游戏";
                case "video": return "视频剪辑";
                case "llm": return "大模型";
                case "3d": return "3D/渲染";
                case "dev": return "开发";
                default: return key;
            }
        }

        private static readonly Dictionary<string, string[]> Words = new Dictionary<string, string[]>
        {
            { "office", new[] { "winword", "excel", "powerpnt", "wps", "et.exe", "wpp", "office", "onenote", "acrobat" } },
            { "web", new[] { "chrome", "msedge", "firefox", "opera", "brave", "360se", "360chrom", "qqbrowser", "sogouexplorer" } },
            { "game", new[] { "steam", "epicgame", "wegame", "battle.net", "riot", "ubisoft", "gog", "game", "minecraft", "genshin", "yuanshen", "starrail", "valorant", "delta" } },
            { "video", new[] { "premiere", "adobe premiere", "davinci", "resolve", "vegas", "capcut", "jianying", "剪映", "aftereffects", "after effects", "filmora", "edius", "shotcut" } },
            { "llm", new[] { "ollama", "lmstudio", "lm-studio", "llama", "kobold", "text-generation", "oobabooga", "comfyui", "stable-diffusion", "sd-webui", "chatglm", "qwen" } },
            { "3d", new[] { "blender", "3dsmax", "3ds max", "maya", "cinema4d", "c4d", "houdini", "zbrush", "unreal", "unity", "keyshot", "vray" } },
            { "dev", new[] { "code", "devenv", "idea", "pycharm", "webstorm", "clion", "goland", "androidstudio", "sublime", "notepad++", "git-bash", "xshell", "putty" } }
        };

        public static string Summarize(Dictionary<string, int> usage)
        {
            var parts = new List<string>();
            foreach (var k in Keys)
            {
                int v;
                if (usage.TryGetValue(k, out v) && v > 0) parts.Add(Label(k) + " " + v + "/5");
            }
            return parts.Count == 0 ? "未填写" : string.Join(" · ", parts.ToArray());
        }

        // 按频率给程序打分：最高频类别的权重更高，匹配多个类别可叠加
        public static void AutoPick(Dictionary<string, int> usage,
                                    List<AppCandidate> allow, List<AppCandidate> deny)
        {
            var scored = new List<KeyValuePair<int, AppCandidate>>();
            foreach (var app in allow)
            {
                string text = (app.Name + " " + app.Path).ToLowerInvariant();
                int score = 0;
                foreach (var k in Keys)
                {
                    int freq;
                    if (!usage.TryGetValue(k, out freq) || freq <= 0) continue;
                    foreach (var w in Words[k])
                        if (text.Contains(w)) { score = Math.Max(score, freq * 10); break; }
                }
                if (score > 0) scored.Add(new KeyValuePair<int, AppCandidate>(score, app));
            }
            scored.Sort((a, b) => b.Key.CompareTo(a.Key));

            foreach (var a in allow) a.Selected = false;
            int top = scored.Count == 0 ? 0 : scored[0].Key;
            int take = 0;
            foreach (var kv in scored)
            {
                if (take >= 8) break;
                // 只勾最高频档位，避免把“偶尔用”的也全部预热
                if (kv.Key < top) break;
                kv.Value.Selected = true;
                take++;
            }

            foreach (var d in deny)
            {
                string text = (d.Name + " " + d.Path).ToLowerInvariant();
                bool matchedZero = false;
                foreach (var k in Keys)
                {
                    int freq;
                    if (!usage.TryGetValue(k, out freq) || freq != 0) continue;
                    foreach (var w in Words[k])
                        if (text.Contains(w)) { matchedZero = true; break; }
                }
                d.Selected = matchedZero;
            }
        }
    }

    public sealed class AppCandidate : ObservableObject
    {
        private bool _selected;

        public string Name { get; set; }
        public string Path { get; set; }

        public bool Selected
        {
            get { return _selected; }
            set { if (_selected != value) { _selected = value; Raise("Selected"); } }
        }
    }

    public static class AppScanner
    {
        // 解析 .lnk 目标路径。用反射调 COM，避免在 net48 / net8 上引入不同互操作程序集。
        public static string ResolveShortcut(string lnkPath)
        {
            try
            {
                Type shellType = Type.GetTypeFromProgID("WScript.Shell");
                if (shellType == null) return null;

                object shell = Activator.CreateInstance(shellType);
                object shortcut = shellType.InvokeMember("CreateShortcut",
                    BindingFlags.InvokeMethod, null, shell, new object[] { lnkPath });
                if (shortcut == null) return null;

                object target = shortcut.GetType().InvokeMember("TargetPath",
                    BindingFlags.GetProperty, null, shortcut, null);
                return target as string;
            }
            catch { return null; }
        }

        public static List<AppCandidate> Scan()
        {
            var found = new List<AppCandidate>();
            var seen = new Dictionary<string, bool>(StringComparer.OrdinalIgnoreCase);

            var roots = new List<string>();
            string common = Environment.GetFolderPath(Environment.SpecialFolder.CommonStartMenu);
            string user = Environment.GetFolderPath(Environment.SpecialFolder.StartMenu);
            if (!string.IsNullOrEmpty(common)) roots.Add(Path.Combine(common, "Programs"));
            if (!string.IsNullOrEmpty(user)) roots.Add(Path.Combine(user, "Programs"));

            foreach (var root in roots)
            {
                if (!Directory.Exists(root)) continue;
                string[] links;
                try
                {
                    links = Directory.GetFiles(root, "*.lnk", SearchOption.AllDirectories);
                }
                catch { continue; }

                foreach (var lnk in links)
                {
                    string target = ResolveShortcut(lnk);
                    if (string.IsNullOrEmpty(target)) continue;
                    if (!target.EndsWith(".exe", StringComparison.OrdinalIgnoreCase)) continue;
                    if (!File.Exists(target)) continue;
                    if (seen.ContainsKey(target)) continue;

                    // 跳过卸载器与更新器
                    string low = target.ToLowerInvariant();
                    if (low.Contains("unins") || low.Contains("update") || low.Contains("setup")) continue;

                    seen[target] = true;
                    found.Add(new AppCandidate
                    {
                        Name = Path.GetFileNameWithoutExtension(target),
                        Path = target
                    });
                }
            }

            found.Sort((x, y) => string.Compare(x.Name, y.Name, StringComparison.OrdinalIgnoreCase));
            return found;
        }
    }
}
