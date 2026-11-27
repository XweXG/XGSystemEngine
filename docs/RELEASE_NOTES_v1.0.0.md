# XSE v1.0.0 · 第一个可分发版本

> 12MB 的 Windows 常驻守护，20.5KB 的 Android 轻量版。
> 不清理垃圾，直接把 CPU、内存、GPU、电源调度到位。

## 亮点

- **Windows 双目标**：net8 自包含（Win10/11）+ net48（Win7/8.x），一套 WPF 界面。
- **一键工作负载**：游戏 / 剪辑 / 大模型 / 3D / 办公，一次完成 6 项调度（优先级、P/E 亲和、CPU Sets、EcoQoS、内存优先级、GPU 偏好）。
- **前台全屏加速**：不认识的游戏，只要无边框/独占全屏也能命中；同一 PID 只执行一次。
- **低内存模式**：界面启动 10 秒工作集 7.2MB；net48 版 4.1MB；8GB 机器也能常驻。
- **守护自律**：空名单待机 0.061% CPU / 12.0MB；单实例、名单预检、内存压力回收、电源计划随负载联动。
- **Android 双版本**：标准版 24.5KB（API 24+），轻量版 20.5KB（API 19+，手表可选），两版均零 `uses-permission`。

## 下载

| 平台 | 文件 | 大小 |
|---|---|---:|
| Windows 10/11 x64 | `XSE-Setup-1.0.0-Win10-11.exe` | 48.4 MB |
| Windows 7/8.x x64 | `XSE-Setup-1.0.0-Win7-8.exe` | 2.9 MB |
| Windows 10/11 便携 | `XSE-Portable-1.0.0-Win10-11.zip` | 67.5 MB |
| Windows 7/8 便携 | `XSE-Portable-1.0.0-Win7-8.zip` | 2.2 MB |
| Android 标准版 | `XSE-Full-1.0.0.apk` | 24.5 KB |
| Android 轻量版 | `XSE-Lite-1.0.0.apk` | 20.5 KB |

校验和：`SHA256SUMS-release.txt`（随 Release 附件提供）。
安装说明：`INSTALL-README.txt`（中文，随 Release 附件提供）。

## 实测口径

测试机：i5-12600KF（6P+4E / 16 线程）、16GB、Windows 11 x64。

| 项目 | 结果 |
|---|---:|
| 守护空名单待机 | 0.061% CPU / 12.0MB |
| Win10/11 界面 10 秒 | 7.2MB |
| Win7/8 net48 界面 10 秒 | 4.1MB |
| 工作集修剪 | 218.1MB → 0MB |
| 大文件预热 | 157MB / 13ms |
| Android Full | 25,067 B / 170 方法 |
| Android Lite | 20,971 B / 143 方法 |

## 安装提示

- Win10/11 安装包自带 .NET 8，默认装到 `%LOCALAPPDATA%\Programs\XGSystemEngine`，不需要管理员。
- Win7/8 版需要 .NET Framework 4.8 + UCRT（KB2999226）；安装程序检测缺失会提示。
- Android 标准版与轻量版包名不同，可并存；若装过旧的 `com.xg.xse` 调试包，请先卸载再装标准版。
- 安装包未做 EV 代码签名，SmartScreen 可能提示“未知发布者”。

## 已知限制

- Android 未连接真机/模拟器，PSS、冷启动、后台占用未实测；只发布 APK/dex 静态量化。
- Win7 未在真实老机器长测；CPU Sets 需 Win10 1709+，GPU 偏好需 Win10 1803+。
- Linux cgroup 优化未在可写 cgroup 环境验证。
- 不含内核驱动；全部用户态实现。

## 签名与源码

- Android release 证书 SHA-256：`9e58b539133ab7a9ea0db93311ccc743bc9e5bdbf46e51fba3077b6263884276`。
- **公开仓库与公开下载不包含 Android 签名私钥**；私钥仅保存在作者本地，用于后续升级。
- Windows 安装包未做代码签名；可从源码构建。
