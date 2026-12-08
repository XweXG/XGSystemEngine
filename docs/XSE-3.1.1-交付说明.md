# XSE 3.1.1 交付说明（Windows + Android）

交付时间：2026-12-08　|　版本：3.1.1（Windows `3.1.1.0`，Android Full versionCode 29 / Lite 12）

3.1.1 是 3.1.0 的加固版，不新增功能。重点修「暴力模式」关闭/切换时误唤醒无关进程、AC/DC 电源值互相覆盖、GPU 盲目解锁，以及 Android 前台服务主线程 ANR。

## 一、这版修了什么

### Windows

1. 新增 `brute-suspended.tsv` 记录本会话真正 `NtSuspendProcess` 成功的 PID；关闭、切回标准压制、游戏退出、守护进程清理只唤醒这些 PID，不再遍历全表。
2. 电源快照改为 `power.<项>.ac` / `power.<项>.dc` 分开记录、分开还原，兼容 3.1.0 旧单值快照。
3. NVIDIA 只还原实际成功锁过的项（`-lgc/-lmc/-pl/-pm`）：驱动拒绝或查询失败的项不再盲目解锁。
4. 切回标准压制或游戏退出待机时先精确解冻，避免后台进程一直停着。
5. 只要还留有频率快照或挂起记录，守护进程就会清理一次，不再只看频率快照。
6. 频率还原有任何一项失败就不删快照，下次关闭继续重试。

### Android

1. `BruteService` 改用 `HandlerThread("xse-brute-worker")`，`dumpsys`、`ps`、`su`、批量 `renice` 全部移出主线程；先 `startForeground` 再清理遗留与扫描，避免 5 秒超时和 ANR。
2. 新增 `frozen_pids` 名单，只对本轮真正 `kill -STOP` 成功的 PID 发 `kill -CONT`；3.1.0 旧状态无名单时做一次全量解冻兜底。
3. 频率快照落盘到 `kernel-snapshot.tsv`，进程被杀后下次启动先按快照还原再重新拉满；回滚失败的条目保留重试。
4. UID 未知或 `<10000` 的进程不再误压，宁可少压，不伤 system。
5. 上轮被冻结的进程如果这轮成为游戏，先 `kill -CONT` 再 `renice -20`。
6. 关闭时先按快照恢复频率，再解冻、回滚；全部成功才清空持久化状态。

## 二、交付文件与 SHA-256

### Windows

| 文件 | 大小 | SHA-256 |
| --- | ---: | --- |
| `XSE-Setup-3.1.1-Win10-11.exe` | 3,423,938 B | `b6c255f92b26f76a10d35170d454b3f5e06a5a85827dd8a34b9c91b1f499d560` |
| `XSE-Setup-3.1.1-Win7-8.exe` | 3,255,209 B | `dcc4922e2b5bb48c8c51d4bff6a7448b3579ce1a1ed02050fb42c443f058bfd0` |
| `RELEASE_NOTES_WINDOWS_3.1.1.md` | 3,340 B | `778da9d0c64af94e8b9fa88eaf744f320fbcf09e294538a3e6ef473a58e44ca8` |

Windows 源码包 `XSE-Windows-Source-3.1.1.zip` 与完整校验和见 GitHub Release / 飞书目录资产。

内置核心文件（两个发布目录一致）：

| 文件 | 大小 | SHA-256 |
| --- | ---: | --- |
| `xse_core.dll` | 3,605,437 B | `41383273885fad2be3ba887652edbbc147d37ff39ca8ac40945646603294b079` |
| `xse_daemon.exe` | 3,318,329 B | `8792380696738a65089b9da9532e8377b6a2fa3968002e84b190b3971295670b` |
| `xse_cli.exe` | 3,595,865 B | `102131d1d9b9c344c8fcd56cbdab77a936607d71267dac4c61f1f640cd4dafad` |
| `XGSystemEngine.exe`（Win10/11） | 183,296 B | `0e92c4833649103b07d33508dc04bafb40f2873282540f5b031d92a2d622a971` |
| `XGSystemEngine.exe`（Win7/8） | 236,544 B | `91163c5e6f2cfe2a49f4689c522c402ce0dd1515d7f6feed963124290c02ec99` |

### Android

| 文件 | 大小 | SHA-256 |
| --- | ---: | --- |
| `XSE-Full-3.1.1.apk` | 86,571 B | `dd1f8b1afc749b1cdf19dd8f2a98845c78ddb13034e898b06c47f48e2320da98` |
| `XSE-Lite-3.1.1.apk` | 82,475 B | `504e3437216e300cd977c747bd68cfe1e1fdfb72747cafcb5743cca593ba5ed4` |
| `XSE-Android-Source-3.1.1.zip` | 118,521 B | `b08c985b8c9ea3a425ce930c08533a24182a6b9ab8189522acdb9f84d9c91f85` |
| `RELEASE_NOTES_ANDROID_3.1.1.md` | 3,874 B | `5a10e97f214a3f65fa1a3b8cfc1f48aa9badacdeaa23a8a25f5972bace0ee31e` |

Android 签名证书 SHA-256：`9e58b539133ab7a9ea0db93311ccc743bc9e5bdbf46e51fba3077b6263884276`，与 3.1.0 相同，可直接覆盖安装升级。

## 三、安装与升级

- Win10/11：运行 `XSE-Setup-3.1.1-Win10-11.exe`，自带 .NET 8，默认装当前用户；要锁频/挂起时右键“以管理员身份运行”。
- Win7/8：运行 `XSE-Setup-3.1.1-Win7-8.exe`，需 .NET Framework 4.8，仅 64 位；Win7 需 SP1 与 KB2999226。
- 覆盖安装保留 `%LOCALAPPDATA%\XGSystemEngine` 下的配置、游戏名单和状态文件。
- Android：Full 覆盖 3.1.0 Full，Lite 覆盖 3.1.0 Lite；两者包名不同，不能互覆盖，但签名证书相同，可分别原位升级。
- 安装包未做代码签名，Windows 首次运行可能出现 SmartScreen 提示；选择“更多信息 → 仍要运行”。Android 侧载需允许“安装未知来源应用”。

## 四、发布与备份

- GitHub Windows：<https://github.com/XweXG/XGSystemEngine/releases/tag/v3.1.1-windows>
- GitHub Android：<https://github.com/XweXG/XGSystemEngine/releases/tag/v3.1.1-android>
- 飞书云盘目录：<https://my.feishu.cn/drive/folder/ZGx2fU6yTlwxqddcrmuc3LDPnYf>
- 飞书上上级目录：<https://my.feishu.cn/drive/folder/KHOQf7bQIlNpLEdKIysc8IQjnAh>

Windows Release 资产：两个安装包、源码 zip、SHA256SUMS、Windows 发布说明、`BRUTE_MODE.md`。
Android Release 资产：Full/Lite APK、源码 zip、SHA256SUMS、Android 发布说明、`README-Android.md`。

## 五、验证边界

已完成：双端源码修改；Windows `build_win.ps1` 编译 RC=0，两个安装包 Inno Setup 打包，VersionInfo `3.1.1.0` / ProductVersion `3.1.1`；Android `build_apk.sh` 编译、d8、aapt2、zipalign、apksigner 全流程成功；APK 版本、Manifest、`classes.dex` 关键符号静态核对；全部产物 SHA-256 复核。

未完成（已知边界）：没有在用户主机安装或运行暴力模式，未执行 `--brute on/suspend/off`、未锁频、未杀进程、未压测；Android 没有真机/模拟器，`/proc` 扫描、`dumpsys` 前台识别、KGSL/devfreq 写入、无 root 降级、深度挂起/解冻、崩溃恢复均未实机运行。以上属于编译级 + 静态核对级验证，运行时行为需在目标设备验收。

## 六、回滚

- Windows：卸载 3.1.1 后重装 3.1.0；配置目录可保留。若频率还原失败，运行 `xse_cli --brute restore`，仍失败则在 Windows 电源选项恢复默认方案。
- Android：卸载 3.1.1 后装回 3.1.0 同签名同包名版本；深度挂起异常时可重启设备清除冻结。
