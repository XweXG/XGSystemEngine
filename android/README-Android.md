# XG SYSTEM ENGINE · Android 双版本 2.1.0

两个独立 APK，包名不同，可同时安装：

| 版本 | 包名 | minSdk | 适用 |
|---|---|---|---|
| 标准版 Full | com.xg.xse | 24 (Android 7.0+) | 主流手机，完整状态/优化/后台/存储/保活 |
| 轻量版 Lite | com.xg.xse.lite | 19 (Android 4.4+) | 老手机、低内存设备、手表（Wear 独立安装） |

构建产物：`out/XSE-Full-2.1.0.apk`、`out/XSE-Lite-2.1.0.apk`，同一 release 密钥签名，可直接覆盖升级 2.0。

## 2.1.0 新增

- **存储与保活卡片**：内部存储总/可用、本应用缓存扫描与清理；不碰其他应用数据，不申请 MANAGE_EXTERNAL_STORAGE。
- **无 ROOT 扫描回退**：后台页不再直接返回，标准版/轻量版都可用 `sh` 读取第三方后台、前台、可见窗口、音频占用；仅冻结动作需要 root。
- **常用应用保活**：`UsageStatsManager` 读取最近 7 天、前台累计 ≥5 分钟的应用，最多 12 个，加入保护名单，避免被 inactive 冻结。需用户手动授予“使用情况访问”。
- **前台保活服务**：`XseKeepAliveService`，低优先级通知 + `START_STICKY`，只保 XSE 自身，不做互相唤醒、不做链式保活。
- **老 CPU 路径**：解码工具按目标尺寸采样，低内存设备降低并发；Lite 仍保持单 Activity、无第三方库。

## 权限口径

2.1 打破旧版“0 uses-permission”：
- `FOREGROUND_SERVICE`：前台保活服务必需。
- `POST_NOTIFICATIONS`：Android 13+ 显示保活通知；拒绝后服务仍在任务管理器可见。
- `PACKAGE_USAGE_STATS`：常用应用识别；属于特殊访问，需在系统设置手动授权，未授权时自动跳过。

不申请存储全盘权限、不申请无障碍、不申请设备管理员。若上架 Google Play，需在隐私政策说明 Usage Access 用途；当前按直接 APK 分发。

## 构建（Linux + Android SDK）

需要 JDK 17、Android SDK Platform 33、Build-Tools 33.0.2。

```bash
export JAVA_HOME=/path/to/jdk17
export ANDROID_SDK_ROOT=/path/to/android-sdk
export XSE_KS_PASS='签名口令'
./build_apk.sh
```

脚本会编译 Java、d8 生成 dex、aapt2 打包、zipalign、apksigner 签名，并打印签名证书。

## 设计口径

- 标准版：完整诊断 + `performance` 调频 + fstrim + `am kill-all` + drop_caches，输出优化前后可用内存/进程数差值；有存储治理卡片和后台生态页。
- 轻量版：单 Activity、无第三方库、无动画、关闭硬件加速；手表/小屏自动收紧字号与内边距；老设备用 `interactive/ondemand`，避免长期高温降频。
- 两版都只在检测到 root 后写入；无 root 保持只读扫描，不注入、不修改系统分区。
- 保活对象仅限用户常用应用 + XSE 自身 + 必要系统组件；不保活全部后台。

## 签名

`keystore/xse-release.jks`，alias `xse`。签名口令通过 `XSE_KS_PASS` 环境变量传入；公开仓库不包含密钥与口令。升级必须使用同一密钥。

2.1 签名证书 SHA-256 与 2.0 一致：`9e58b539133ab7a9ea0db93311ccc743bc9e5bdbf46e51fba3077b6263884276`。

## 实测包体（2.1.0）

| APK | 包名 | versionCode | minSdk | APK 大小 | classes.dex |
|---|---|---:|---:|---:|---:|
| XSE-Full-2.1.0.apk | com.xg.xse | 21 | 24 | 41 KB | 60,176 B |
| XSE-Lite-2.1.0.apk | com.xg.xse.lite | 4 | 19 | 41 KB | 54,812 B |

轻量版保持更小 dex；两版均无 native lib。旧目录 `android/app` 为早期单版本，已被 `android/full`、`android/lite` 取代，可保留作历史参考。
