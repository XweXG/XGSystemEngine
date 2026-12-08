# XG SYSTEM ENGINE · Android 双版本 2.5.0

两个独立 APK，包名不同，可同时安装：

| 版本 | 包名 | minSdk | 适用 |
|---|---|---|---|
| 标准版 Full | com.xg.xse | 24 (Android 7.0+) | 主流手机、折叠屏、平板、卷轴/滑盖设备 |
| 轻量版 Lite | com.xg.xse.lite | 19 (Android 4.4+) | 老手机、低内存设备、手表、TV 盒子、车机、异形屏 |

构建产物：`out/XSE-Full-2.5.0.apk`、`out/XSE-Lite-2.5.0.apk`，同一 release 密钥签名，可直接覆盖升级 2.4.1。

## 2.5.0：刷机后的异形屏救援

这是 Android 专属功能，Windows 端仍是 2.2.0。面向刷了自定义 ROM / GSI / 解锁 BL 的玩机用户，尤其是折叠屏、卷轴屏、LG Wing 滑盖旋转屏和双屏设备。

### 救援台

`RescueActivity` 汇总机型、ROM 画像、形态、屏幕尺寸、显示数量、刘海安全区、铰链角度传感器和当前输入法。提供：

- 复制完整诊断报告；
- 显示 / 旋转 / 字体大小设置、输入法设置、切换输入法；
- 刷新本页屏幕参数；
- 检测到第二块显示时，显示“XSE 副屏救援面板”，并支持副屏输入测试。

普通手机、没有异形/刷机特征时，不强行出现救援入口。

### XSE 救援键盘（可选）

`RescueKeyboardService` 是一个默认关闭的轻量输入法：

- 只做英文、数字和常用符号，不含中文词库、联想、云输入；
- 不申请联网权限，不记录按键，仅通过当前 `InputConnection` 提交文字；
- 折叠屏展开 / 平板等宽屏自动切成左右分栏，窄屏为普通 QWERTY；
- 需用户在系统“输入法设置”中手动启用并切换，不会自动夺取默认输入法。

### 边界

刷机包缺少铰链、卷轴、副屏或原厂输入法的底层 HAL / 系统服务时，普通应用无法凭公开 API 补出来。救援台只做识别、设置入口、应急键盘和副屏面板，不假装修复驱动。

## 2.4.1：ColorOS 16 繁星编译器

ColorOS 16 的繁星编译器是 OPPO 自研的 Java 到硬件跨级融合编译链，属于系统编译/ART 层。XSE 只识别，不覆盖：

- 通过 `ro.build.version.oplusrom` 主版本 >=16 识别 `fanxingCompiler`。
- 兼容页显示“ColorOS 繁星编译器”；状态页画像追加“繁星编译器”。
- 不执行 `dexopt`、`pm compile`、ART 缓存清理或任何编译产物读写，不打断厂商编译链。
- 继续不写 governor、不执行 `drop_caches` / `fstrim`；只做 `am kill-all` 和本应用缓存清理。

这也是 2.4.0 的厂商适配延续：ColorOS 15+ 潮汐/极光、一加风驰、跨品牌 ColorOS、HyperOS / OriginOS / MagicOS 以及 Android Go / TV 盒子 / 手表的策略不变。

## 2.4.0：异形屏与刷机 ROM 适配

### 折叠屏 / 卷轴屏 / 滑盖 / 双屏

新增 `FormFactorProfile`，只读 `Configuration`、`DisplayManager` 和传感器，不修改系统：

- **折叠屏**：看 `smallestScreenWidthDp`、近方形宽高比、`Sensor.TYPE_HINGE_ANGLE` 铰链传感器和机型名，区分“展开”“合起/外屏”“小折叠”。
- **卷轴屏**：识别 rollable / roll / OPPO X 2021 / Fold n Roll 等机型；宽度变化时按新 Configuration 重建布局，不假设固定横竖。
- **LG Wing 这类滑盖/旋转屏**：识别 Wing / LM-F100 / swivel，旋转后按宽屏留白；不再把普通 LG V60 误判成滑盖，V60 只有检测到第二块显示时才标“双屏/多屏”。
- **双屏 / 多屏**：`DisplayManager.getDisplays()` 数量 ≥2 时标记双屏/多屏，不写死单屏窗口尺寸。
- **大屏 / 平板**：`smallestScreenWidthDp ≥600` 或宽度 ≥720dp，增加左右留白，卡片不横跨整块展开屏。
- **切换处理**：Full/Lite 都监听 `onConfigurationChanged`；折叠、展开、旋转、卷轴伸展导致形态/宽高变化时重建界面。普通手机横竖切换不会无意义重建。

布局没有写死宽高，仍然是单列可滚动；异形屏只调留白、字号和重建时机，不覆盖系统窗口策略。

### 自定义 ROM / GSI / 已解锁 Bootloader

刷机后厂商调度、HAL、`/sys` 节点都可能不标准，2.4.0 不再把这类设备当普通 AOSP 硬写：

- 识别 `ro.modversion`、Lineage / crDroid / Evolution / Arrow / DotOS / Pixel Experience / Havoc / AICP / PHH 等 ROM 标识。
- 识别 GSI / Treble：`ro.build.product`、`ro.product.name`、fingerprint 中出现 gsi / treble / phh / generic。
- 识别解锁状态：`ro.boot.verifiedbootstate=orange/yellow`、`ro.boot.flash.locked=0`、`ro.boot.vbmeta.device_state=unlocked`。
- `userdebug + test-keys` 也按自定义系统处理。

对上述设备：保留系统自带调度，不写 governor、不执行 `drop_caches` / `fstrim`，不盲写 `/sys`；只做 `am kill-all` 和本应用缓存清理。刷机后如果 HAL 缺失，XSE 不会因为读不到节点就强行补写。

### 2.3.0 的厂商调度适配继续保留

- ColorOS 15+ 潮汐/极光：不写 governor、不丢页缓存。
- 一加 ColorOS 15+ 风驰游戏内核族：保留 CPU/GPU/触控调度。
- 非 OPPO 硬件刷 ColorOS：结合 ROM 属性与 vendor/ODM/original brand 判断跨品牌移植，不盲写 `/sys`。
- HyperOS / OriginOS / MagicOS / Flyme / One UI / 红魔 / ROG / Pixel：保留厂商调度。
- Android Go / 低内存 / 手表 / TV 盒子：跳过深扫描、`fstrim`、`drop_caches`，不常驻保活。

## 权限口径

- `FOREGROUND_SERVICE`：前台保活服务必需。
- `POST_NOTIFICATIONS`：Android 13+ 显示保活通知；拒绝后服务仍在任务管理器可见。
- `PACKAGE_USAGE_STATS`：常用应用识别；属于特殊访问，需手动授权，未授权自动跳过。低内存设备不读取 UsageStats。
- 救援键盘服务由系统 `BIND_INPUT_METHOD` 保护；应用不申请 `INTERNET`，键盘不联网、不记录。

不申请存储全盘权限、不申请无障碍、不申请设备管理员。

## 构建（Linux + Android SDK）

需要 JDK 17、Android SDK Platform 33、Build-Tools 33.0.2。

```bash
export JAVA_HOME=/path/to/jdk17
export ANDROID_SDK_ROOT=/path/to/android-sdk
export XSE_KS_PASS='签名口令'
./build_apk.sh
```

脚本编译 Java、d8 生成 dex、aapt2 打包、zipalign、apksigner 签名，并打印签名证书。

## 设计口径

- 标准版：完整诊断 + 形态画像 + 厂商画像 + 刷机 ROM 画像 + 后台治理 + 存储治理 + 保活 + 刷机救援台 + 可选应急键盘。
- 轻量版：单 Activity、无第三方库、无动画、关闭硬件加速；手表/小屏收紧字号与内边距；老设备用 `interactive/ondemand`；保留救援台和同一套可选应急键盘。
- 无 root 只读扫描，不注入、不修改系统分区；root 后才执行冻结、`am kill-all` 等动作。
- 保活对象仅限用户常用应用 + XSE 自身 + 必要系统组件；低内存设备不启动常驻保活。

## 签名

`keystore/xse-release.jks`，alias `xse`。签名口令通过 `XSE_KS_PASS` 环境变量传入；公开仓库不包含密钥与口令。升级必须使用同一密钥。

签名证书 SHA-256：`9e58b539133ab7a9ea0db93311ccc743bc9e5bdbf46e51fba3077b6263884276`。

## 包体（2.5.0）

| APK | 包名 | versionCode | minSdk | APK 大小 | classes.dex |
|---|---|---:|---:|---:|---:|
| XSE-Full-2.5.0.apk | com.xg.xse | 26 | 24 | 66,091 B | 103,360 B |
| XSE-Lite-2.5.0.apk | com.xg.xse.lite | 9 | 19 | 61,995 B | 94,624 B |

两版均无 native lib。`android/app` 为早期单版本，已被 `android/full`、`android/lite` 取代，保留作历史参考。

## 验证边界

已完成：Java 编译、d8、aapt2 打包、zipalign、apksigner 签名、`aapt2 dump badging` 版本校验、dex 类存在性检查、APK 清单中 IME 服务 / `BIND_INPUT_METHOD` / `method.xml` 检查。

未完成：没有 Android 真机/模拟器，折叠屏、卷轴屏、LG Wing 旋转、双屏、自定义 ROM/GSI、TV 盒子/手表、救援台按钮、副屏面板、救援键盘启用与实际打字均未实测；形态/ROM 画像目前是编译级验证。

## 3.1.1 · 暴力模式加固

3.1.1 不新增入口，专门修 3.1.0 暴力模式的运行安全问题：

- `BruteService` 改用 `HandlerThread`，30 秒扫描、`su`、`dumpsys`、批量 `renice` 不再阻塞主线程；`onStartCommand` 先 `startForeground` 再清理旧状态。
- 冻结 PID 落 `SharedPreferences("xse_brute")` 的 `frozen_pids`，关闭/切换强度时只 `kill -CONT` 本会话冻结的进程；3.1.0 旧状态做一次全量解冻兜底。
- `KernelBridge` 把写前快照落盘 `kernel-snapshot.tsv`，进程被杀后下次启动先还原；`rollbackAll()` 失败条目保留，不再清空。
- `ps` 的 UID 无法解析时跳过该进程，宁可少压，不误伤 system。
- 上一轮冻结的进程如果这轮成为游戏，先解冻再 `renice -20`。

### 包体（3.1.1）

| APK | 包名 | versionCode | minSdk | APK 大小 |
|---|---|---:|---:|---:|
| XSE-Full-3.1.1.apk | com.xg.xse | 29 | 24 | 86,571 B |
| XSE-Lite-3.1.1.apk | com.xg.xse.lite | 12 | 19 | 82,475 B |

### 3.1.1 验证边界

已完成：编译、d8、签名（证书 SHA-256 与 3.1.0 一致）、`aapt2 dump badging` 版本号核对、`BruteService` 与 `<queries>` 清单核对、`classes.dex` 中 `HandlerThread` 引用核对。

未完成：无真机/模拟器，`/proc` 扫描、`dumpsys` 前台包解析、KGSL/devfreq 写入、无 root 降级、深度挂起/解冻、崩溃恢复快照均未实机运行，属于编译级 + 静态核对级验证。

## 3.1.0 · 暴力模式

新增 `common/src/com/xg/xse/core/BruteEngine.java` 与 `BruteService.java`：前台服务每 30 秒扫一次进程表，
非游戏进程 `renice 19` + `oom_score_adj 1000`（深度挂起再 `kill -STOP`），游戏进程 `renice -20` +
`oom_score_adj -1000`；同时把 CPU cluster、Adreno KGSL、Mali/devfreq、DDR/bus 频率写到硬件上限。
所有 sysfs 写入经 `KernelBridge.writeChecked` 快照+回读，关闭时 `rollbackAll()` 逐项还原。
无 root 时只做系统允许的后台回收，通知与首页明确写“锁频不可用”，不伪装。

首页第三张卡片“暴力模式”提供 标准压制 / 深度挂起 / 关闭并还原 三选项，状态存
`SharedPreferences("xse_brute")`，前台服务通知栏常驻并可一键关闭。

### 包体（3.1.0）

| APK | 包名 | versionCode | minSdk | APK 大小 |
|---|---|---:|---:|---:|
| XSE-Full-3.1.0.apk | com.xg.xse | 28 | 24 | 约 85 KB |
| XSE-Lite-3.1.0.apk | com.xg.xse.lite | 11 | 19 | 约 81 KB |

### 3.1.0 验证边界

已完成：编译、d8、签名（证书 SHA-256 与 2.5.0 一致）、`aapt2 dump badging` 版本号核对、
`AndroidManifest.xml` 中 `com.xg.xse.core.BruteService` 服务声明核对、`classes.dex` 中
`BruteEngine` / `BruteService` / `showBruteDialog` 存在性核对。

未完成：无真机/模拟器，`/proc` 扫描、`dumpsys` 前台包解析、KGSL/devfreq 节点写入、
非 root 降级路径、深度挂起的冻结/解冻与频率回滚均未运行时实测。
