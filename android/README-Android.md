# XG SYSTEM ENGINE · Android 双版本

两个独立 APK，包名不同，可同时安装：

| 版本 | 包名 | minSdk | 适用 |
|---|---|---|---|
| 标准版 | `com.xg.xse` | 24（Android 7.0+） | 主流手机 / 平板，完整状态、优化、预热、ADB 说明 |
| 轻量版 | `com.xg.xse.lite` | 19（Android 4.4+） | 老手机、低内存设备、手表、Android TV、电视盒子、车机、无触控设备 |

构建产物：`out/XSE-Full-1.1.0.apk`、`out/XSE-Lite-1.1.0.apk`，同一 release 密钥签名，可直接覆盖升级 1.0.0。

## 1.1.0 新增能力

- **厂商性能调度兼容**：只读探测品牌族、`getprop` 高性能属性、当前 governor、温度与热状态。识别到红魔“破坏神”、OPPO / 一加 X 模式、华为 / 荣耀性能模式等高性能迹象时，XSE 不写 governor，只做内存、fstrim 等补充，避免叠加后反被降频。
- **用户自定义温度上限**：两版都可 35–55°C 调节并持久化；靠近上限先撤掉 XSE 调频加成，系统热保护（Thermal Status 3+）优先，严重档直接不写。
- **轻量版多形态**：Manifest 声明 touchscreen / TV / watch / automotive / Leanback 全部可选，增加 `LEANBACK_LAUNCHER`；UI 识别手表、圆屏、TV/盒子、车机、无触控、低内存，遥控 D-pad 默认聚焦主按钮。
- **保守调度**：标准版不再强写 `performance`；厂商机型保持原调度，AOSP/未知机型最多走 `schedutil`。轻量版老设备走 `interactive` / `ondemand`。
- **兼容边界**：HarmonyOS 3/4 按 Android 兼容处理；HarmonyOS 5 / NEXT 不兼容 APK。Android 没有统一公开 API 读取所有厂商私有性能模式，XSE 不硬编码厂商组件，也不保证 100% 读到“破坏神 / X 模式”的开关状态。

## 构建（Linux + Android SDK）

需要 JDK 17、Android SDK Platform 33、Build-Tools 33.0.2。

```bash
export JAVA_HOME=/path/to/jdk17
export ANDROID_SDK_ROOT=/path/to/android-sdk
export XSE_KS_PASS=你的签名口令
./build_apk.sh
```

脚本会编译 Java、d8 生成 dex、aapt2 打包、zipalign、apksigner 签名，并打印签名证书。

## 设计口径

- 标准版：完整诊断 + 厂商/温控探针 + 保守 governor + fstrim + `am kill-all` + drop_caches，输出优化前后可用内存/进程数差值。
- 轻量版：单 Activity、无第三方库、无动画、关闭硬件加速；手表/圆屏收紧字号与内边距；TV/盒子放大按钮并支持遥控焦点；无电池温度时降级为热状态判断。
- 两版都只在检测到 root 后写入；无 root 保持只读，不注入、不修改系统分区，不声明任何 `uses-permission`。

## 签名

`keystore/xse-release.jks`，alias `xse`。签名口令通过 `XSE_KS_PASS` 环境变量传入；公开仓库不包含密钥与口令。升级必须使用同一密钥。

## 实测包体（1.1.0）

| APK | 包名 | minSdk | APK 大小 | classes.dex | 方法数 | 类数 |
|---|---|---:|---:|---:|---:|---:|
| XSE-Full-1.1.0.apk | `com.xg.xse` | 24 | 29,163 B | 32,544 B | 234 | 16 |
| XSE-Lite-1.1.0.apk | `com.xg.xse.lite` | 19 | 29,163 B | 30,148 B | 225 | 17 |

两版均无 `uses-permission`、无 native lib。轻量版新增多形态判断、温控与厂商兼容，体积从 20.5KB 增至约 29KB，仍是单 Activity 的极小包。
旧目录 `android/app` 为早期 A0/A2 单版本，已被 `android/full`、`android/lite` 取代，可保留作历史参考。
