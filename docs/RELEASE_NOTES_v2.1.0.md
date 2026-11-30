# XG SYSTEM ENGINE 2.1.0 · 存储与后台治理版

发布日期：2026-11-30

2.0 把后台“分类、可逆冻结、异常恢复”做成了体系；2.1 继续把“存储碎片/临时文件、常用保活、无关后台清理、新老 CPU 路径”补齐，Windows 与 Android 同步升级。

## Windows

### 存储治理

- 新增「存储治理」标签页：可释放空间、系统盘剩余、扫描文件数、磁盘卷、可清理类别、磁盘报告。
- 新增 `StorageCenter` 扫描：
  - 用户临时目录、Windows 临时目录；
  - Chrome / Edge / Firefox 缓存；
  - 崩溃转储；
  - 超过 7 天的 XSE 旧日志。
- 安全边界：
  - 只处理白名单目录，不删除桌面、下载、文档、照片；
  - 临时文件默认只删 30 分钟前的文件；
  - 浏览器运行中跳过缓存；
  - 先扫描、勾选、确认，再清理。
- 磁盘分析/整理调用系统 `defrag.exe`：
  - 分析 `/A /V`；
  - 整理 `/O /V`，Win7/8 回退 `/X /V`；
  - 通过 UAC 提权；取消 UAC 会返回“未返回结果”。

### 后台保活与无关后台清理

- `Config` 新增 `BgKeep` 手动常用名单，配置键 `bgkeep`。
- `BackgroundCenter` 新增 `bg-usage.txt` 使用跟踪：
  - 前台进程按去重会话计数；
  - 7 天内出现 ≥3 次自动标记“常用软件保活”；
  - `ProtectReason` 优先返回“常用白名单/常用软件保活”。
- 新增保守型「清理无关后台」：
  - 名称只匹配 updater、updatehelper、updateservice、setup、installer、telemetry、crashpad、crashreporter、feedback、diagnostic 等；
  - 要求空闲 ≥10 分钟、非保护/非前台/无可见窗口/无音频/无 I/O/非系统目录；
  - 排除 Windows 更新自身进程（trustedinstaller、tiworker、wuauclt、usoclient、mousocoreworker、softwareprotection 等）；
  - 先确认，再 `Process.Kill`。
- 后台页新增「清理无关后台」按钮，策略提示改为常用白名单/自动识别高频应用。

### 新老 CPU 路径

- 新增 `CpuProfile`：
  - `LowEnd = Cores <= 4 || !HasAvx2`；
  - 扫描间隔从 9 秒降为 14 秒；
  - 低端机自动冻结单轮上限压到 2；
  - `DecodeThreads` 低端 2、普通最多 4。
- `Native.HasAvx2()` 使用 `IsProcessorFeaturePresent(40)`；不强行要求 AVX/AVX2。
- `XseShell.csproj`：
  - 版本 2.1.0；
  - Release 开启 `Optimize`、关闭 `DebugType`；
  - net8 开启 `PublishReadyToRun`；
  - 2.1 发布包用 `dotnet publish -r win-x64 --self-contained true`，保留 R2R。

### 媒体解码基础层

- 新增 `MediaDecode`：
  - 图片走 WIC，按目标宽度解码；
  - 视频/未知格式走 Shell `IShellItemImageFactory` 缩略图，复用系统编解码器出小图；
  - 只做缩略图，不替代完整播放器；老 CPU 不需要把 4K 原片整帧解进内存。

### 界面修复

- 首次切存储页出现 `XamlParseException`：`StorageVolume.UsedText` 只读属性被 `Run.Text` 默认 TwoWay 绑定。已改为 `Mode=OneWay`。
- 左栏类别列表被卷列表挤出可视区：已把「可清理类别」放到左栏顶部，磁盘卷下移，页面可滚动。

## Android

### 标准版 Full

- 版本 `2.1.0` / `versionCode 21`。
- 新增「存储与保活」卡片：
  - `StatFs` 读取内部存储总/可用；
  - 递归统计本应用 `cacheDir` + `externalCacheDir`；
  - 按钮「扫描存储」「清自身缓存」「保活服务」「授权常用」。
- 新增 `XseKeepAliveService`：
  - 前台服务 + 通知渠道（API 26+）+ `START_STICKY`；
  - 通知点击回主界面；
  - 服务开关持久化到 `keep_alive`，启动时若开启则重新拉起。
- 新增 `UsageStatsManager` 常用应用识别：
  - 最近 7 天、前台时长 ≥5 分钟，取前 12 个；
  - 加入 `commonPackages` 后 `isProtectedBackgroundPackage` 直接保护。
- 无 ROOT 不再直接返回：
  - 仍执行第三方包/前台/可见/音频扫描；
  - 只是不执行冻结；
  - `backgroundProcesses`、`foregroundPackages`、`visiblePackages`、`audioPackages` 均改为 `hasRoot ? runRoot : sh` 回退。
- Manifest：
  - `versionCode 21` / `2.1.0`；
  - 新增 `FOREGROUND_SERVICE`、`POST_NOTIFICATIONS`、`PACKAGE_USAGE_STATS`；
  - 注册 `.XseKeepAliveService`。
- 新增 `MediaDecode`：
  - 图片先读 bounds 再按 2 的幂采样；
  - 低内存/老设备用 RGB_565；
  - 视频用 `MediaMetadataRetriever` 取同步关键帧再缩放；
  - 老设备降低并发，避免整帧解码。

### 轻量版 Lite

- 版本 `2.1.0-lite` / `versionCode 4`。
- 新增「存储」弹窗：扫描内部存储、清本应用缓存、保活服务、授权常用。
- 新增 `XseKeepAliveService`（同标准版，包名 `com.xg.xse.lite`）。
- 后台治理无 ROOT 也执行只读扫描，不再提前返回。
- 新增常用应用识别与 `MediaDecode`，保持单 Activity、无第三方库。

### 权限口径

2.1 打破旧版“0 uses-permission”：
- `FOREGROUND_SERVICE`：前台保活服务必需；
- `POST_NOTIFICATIONS`：Android 13+ 显示保活通知；
- `PACKAGE_USAGE_STATS`：常用应用识别，特殊访问，需系统设置手动授权，未授权自动跳过。

不申请全盘存储、无障碍、设备管理员。若上架 Google Play，需在隐私政策说明 Usage Access 用途；当前按直接 APK 分发。

## 构建与校验

- Windows：
  - `dotnet build -c Release -f net8.0-windows`：0 错误 0 警告；
  - `dotnet build -c Release -f net48`：0 错误 0 警告；
  - `dotnet publish -c Release -f net8.0-windows -r win-x64 --self-contained true` 成功；
  - 发布版启动标题 `XG SYSTEM ENGINE 2.1`，存储页实际扫描正常（本次 908.9 MB / 1192 文件，C/D/F/G 卷）。
- Android：
  - Full/Lite 均编译、d8、aapt2、zipalign、apksigner 通过；
  - 签名证书 SHA-256 与 2.0 一致；
  - Full `versionCode 21` / `2.1.0`；Lite `versionCode 4` / `2.1.0-lite`；
  - 静态校验 service 注册与 DEX 新类存在。
- 未做：
  - 无 Android 真机/模拟器，PSS、冷启动、后台冻结行为未实测；
  - `defrag.exe` UAC 路径未实机跑完整整理；
  - 「清理无关后台」未做误杀用例回归；
  - `MediaDecode` 仅基础层，尚未接入独立相册/播放器 UI。

## 产物

- Windows 10/11：`XSE-Setup-2.1.0-Win10-11.exe`
- Windows 7/8：`XSE-Setup-2.1.0-Win7-8.exe`
- 便携版：`XSE-Portable-2.1.0-Win10-11.zip` / `XSE-Portable-2.1.0-Win7-8.zip`
- Android：`XSE-Full-2.1.0.apk` / `XSE-Lite-2.1.0.apk` / `XSE-Android-Source-2.1.0.zip`

校验和见 `dist/SHA256SUMS.txt`。
