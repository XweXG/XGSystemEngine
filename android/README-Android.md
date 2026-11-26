# XG SYSTEM ENGINE · Android 双版本

两个独立 APK，包名不同，可同时安装：

| 版本 | 包名 | minSdk | 适用 |
|---|---|---|---|
| 标准版 | com.xg.xse | 24 (Android 7.0+) | 主流手机，完整状态/优化/预热/ADB 说明 |
| 轻量版 | com.xg.xse.lite | 19 (Android 4.4+) | 老手机、低内存设备、手表（Wear 独立安装） |

构建产物：`out/XSE-Full-1.0.0.apk`、`out/XSE-Lite-1.0.0.apk`，同一 release 密钥签名。

## 构建（Linux + Android SDK）

需要 JDK 17、Android SDK Platform 33、Build-Tools 33.0.2。

```bash
export JAVA_HOME=/path/to/jdk17
export ANDROID_SDK_ROOT=/path/to/android-sdk
./build_apk.sh
```

脚本会编译 Java、d8 生成 dex、aapt2 打包、zipalign、apksigner 签名，并打印签名证书。

## 设计口径

- 标准版：完整诊断 + `performance` 调频 + fstrim + `am kill-all` + drop_caches，输出优化前后可用内存/进程数差值。
- 轻量版：单 Activity、无第三方库、无动画、关闭硬件加速；手表/小屏自动收紧字号与内边距；老设备用 `interactive/ondemand`，避免长期高温降频。
- 两版都只在检测到 root 后写入；无 root 保持只读，不注入、不修改系统分区。

## 签名

`keystore/xse-release.jks`，alias `xse`。签名口令通过 `XSE_KS_PASS` 环境变量传入；公开仓库不包含密钥与口令。升级必须使用同一密钥。

## 实测包体（1.0.0）

| APK | 包名 | minSdk | APK 大小 | classes.dex | 方法数 |
|---|---|---:|---:|---:|---:|
| XSE-Full-1.0.0.apk | com.xg.xse | 24 | 25,067 B | 21,260 B | 170 |
| XSE-Lite-1.0.0.apk | com.xg.xse.lite | 19 | 20,971 B | 16,348 B | 143 |

轻量版比标准版 APK 小 16.3%，dex 小 23.1%。两版均无 uses-permission、无 native lib。
旧目录 `android/app` 为早期 A0/A2 单版本，已被 `android/full`、`android/lite` 取代，可保留作历史参考。
