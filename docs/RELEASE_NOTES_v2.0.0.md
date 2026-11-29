# XG SYSTEM ENGINE 2.0.0 · 后台生态治理版

发布日期：2026-11-29

## 这一版解决什么问题

1.x 的后台管理只有“列出进程 / 结束进程”。2.0 把后台当作一个可分类、可冻结、可整理、可恢复的生态来管理：

- **分类**：前台、可见窗口、音频占用、I/O 活跃、受保护、深度后台、已冻结、后台驻留。
- **冻结**：使用 `NtSuspendProcess` 可逆挂起，不结束进程，不丢未保存数据。
- **整理**：EcoQoS、低内存优先级、Working Set 修剪、移出 P 核 / CPU Sets，不改进程状态。
- **恢复**：手动恢复、退出自动恢复、异常退出后按 `pid + 创建时间` 核对恢复。
- **自动托管**：默认开启，默认 5 分钟空闲、均衡策略；仅 XSE 运行期间生效。

## Windows 2.0.0

### 新增

- 独立“后台管理”页：指标卡、7 类筛选、进程列表、策略面板、批量操作。
- 自动冻结深度后台：同一轮最多 2 / 4 / 8 个（保守 / 均衡 / 激进）。
- 一键整理后台：不结束进程，只降低后台资源优先级。
- 冻结状态持久化：`%LOCALAPPDATA%\XGSystemEngine\bg-frozen.txt`。
- 异常退出恢复：下次启动读取状态文件，核对创建时间后恢复，避免 PID 复用误恢复。
- 音频会话识别：只认默认渲染设备上的 Active 会话，正在播放音频的进程不冻结。
- 父子进程保护：前台进程的子进程一并保护。
- 开发工具保护：`MSBuild`、`VBCSCompiler`、`csc`、`dotnet`、`node`、`java`、`Python`、`git`、CMake / Ninja / GCC / LLDB、Unity Hub、MuMu / 蓝叠 / LDPlayer 等模拟器不进入自动冻结。
- 媒体与覆盖层保护：抖音、TikTok、哔哩哔哩、小红书、快手等短视频/直播应用，以及 NVIDIA Overlay、AMD Overlay、RTSS、Wallpaper Engine 不进入自动冻结。
- 云同步 / 远程 / 系统外壳保护：OneDrive、CrossDeviceResume、Widgets、XGWorkShell / XG Flow 等不进入自动冻结。
- 阈值与策略改为芯片式选择，避免下拉框渲染空白。
- 核心中文字符串改为 UTF-8 手动封送，修复“当前档位”乱码。
- 默认窗口 1120×900，后台策略主要控件进入首屏。

### 安全边界

以下进程不会被自动冻结：系统目录进程、已知系统 / 安全 / 输入法 / 桌面外壳 / 反作弊、浏览器内核、媒体播放器、聊天支付、云同步、游戏启动器、前台及前台子进程、有可见窗口、正在播放音频、I/O ≥ 约 96KB/s、无路径权限。手动冻结仍拦截前台、可见窗口、音频与无路径进程。

### 验证

- `net8.0-windows` 与 `net48` 均编译通过。
- 实机验证手动冻结 `MSBuild`、`xse.probe` 后 UI 显示“已冻结”，恢复后工作集回落。
- 实机验证强杀 XSE 后重启，`engine.log` 记录 `bg-recover`，状态文件清理，探针恢复运行。
- 自动冻结以 3 分钟阈值加速验证：达到空闲阈值后实际写入 `bg-frozen.txt` 并挂起后台进程；测试中发现抖音、NVIDIA Overlay、Unity Hub、MuMu 等不应被自动处理，已加入保护名单并复验不再出现在候选列表。
- 安装包静默安装到临时目录后启动，窗口标题为 `XG SYSTEM ENGINE 2.0`。
- Android 两版 APK 用 `apksigner` 校验：v2/v3 签名通过，证书 SHA-256 与发布密钥一致；`aapt dump badging` 确认包名、versionCode、versionName，且无 `uses-permission`。

### 已知限制

- 自动冻结的默认 5 分钟阈值未单独跑满，使用 3 分钟阈值验证了同一链路；5 分钟仅是默认配置，不影响冻结逻辑。
- 进程父子关系枚举在 400+ 进程时可能带来 100–300ms UI 卡顿，后续可缓存 PPID。
- 右侧策略面板在 1120×900 下仍需内部滚动才能看全底部说明。

## Android 2.0.0 / 2.0.0-lite

### 新增

- Full 主界面“后台生态”卡片：ROOT / 只读徽章、后台统计、扫描 / 整理 / 自动 / 解冻。
- Lite 主按钮行新增“后台”，用 `AlertDialog` 提供同一组操作，保持手表 / TV / D-pad 轻量布局。
- root 模式使用 `am set-inactive <pkg> true` + 可选 `am set-standby-bucket <pkg> restricted` 做系统级冻结；解冻使用 `false` / `active`。
- 前台包、可见窗口、音频包识别；系统 / 厂商组件、输入法、桌面、聊天支付、媒体、云同步默认保护。
- 自动冻结每 2 分钟扫描一次，仅在 XSE 进程存活期间托管；退出不自动解冻，需手动“解冻”或下次进入处理。
- 无 root 只读降级，不新增任何 `uses-permission`。

### 版本

- Full：`com.xg.xse`，`versionCode 20`，`versionName 2.0.0`，minSdk 24。
- Lite：`com.xg.xse.lite`，`versionCode 3`，`versionName 2.0.0-lite`，minSdk 19。
- 同一 release 密钥签名，证书 SHA-256 `9E58B539133AB7A9EA0DB93311CCC743BC9E5BD8F46E51FBA3077B6263884276`。

### 验证与限制

- 两个 APK 均编译、签名成功；仅有一个 deprecated API 警告。
- **尚未真机 / 模拟器验证**：`am set-inactive` 在不同 OEM / Android 版本上的行为、应用再次启动是否自动恢复、自动冻结定时器、5–6 寸手机布局，均需真机确认。
- 自动冻结不执行 `am kill-all`，避免把 XSE 自己杀掉；手动“整理”才执行 `am kill-all` + `drop_caches`。

## 产物

| 平台 | 文件 |
| --- | --- |
| Windows 10/11 安装 | `XSE-Setup-2.0.0-Win10-11.exe` |
| Windows 7/8 安装 | `XSE-Setup-2.0.0-Win7-8.exe` |
| Windows 10/11 便携 | `XSE-Portable-2.0.0-Win10-11.zip` |
| Windows 7/8 便携 | `XSE-Portable-2.0.0-Win7-8.zip` |
| Android Full | `XSE-Full-2.0.0.apk` |
| Android Lite | `XSE-Lite-2.0.0.apk` |
| Android 源码 | `XSE-Android-Source-2.0.0.zip` |

## 升级说明

- Windows 2.0 可直接覆盖 1.0 安装目录，配置保留并新增 `bgauto` / `bgtidy` / `bgidle` / `bgpreset`。
- Android 2.0 与 1.x 同签名，可直接覆盖；Full / Lite 包名不同，可并存。
- 安装包未做 EV 代码签名，SmartScreen 可能提示“未知发布者”。
