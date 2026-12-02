# XG SYSTEM ENGINE · Android 双版本 2.3.0

两个独立 APK，包名不同，可同时安装：

| 版本 | 包名 | minSdk | 适用 |
|---|---|---|---|
| 标准版 Full | com.xg.xse | 24 (Android 7.0+) | 主流手机，完整状态/优化/后台/存储/保活 |
| 轻量版 Lite | com.xg.xse.lite | 19 (Android 4.4+) | 老手机、低内存设备、手表、TV 盒子、车机 |

构建产物：`out/XSE-Full-2.3.0.apk`、`out/XSE-Lite-2.3.0.apk`，同一 release 密钥签名，可直接覆盖升级 2.2.0。

## 2.3.0：厂商调度适配，而不是屏蔽

这版不关闭潮汐引擎、风驰游戏内核或任何厂商调度。XSE 先识别“厂商已经接管了哪一层”，再决定自己只做哪一层，避免两套优化叠在一起反而更卡。

- **ColorOS 15+ / 潮汐 + 极光**：识别 `oplusrom/opporom/coloros` 版本；潮汐负责芯片级缓存与算力调度时，XSE 不写 governor、不执行 `drop_caches`，只做 `am kill-all` 与本应用缓存清理。
- **一加 ColorOS 15+ / 风驰游戏内核族**：保留厂商 CPU/GPU/触控调度，不覆盖频率和渲染策略；高级页会标记“游戏内核适配”。
- **非 OPPO 硬件刷 ColorOS**：同时看 OPPO ROM 属性与 `ro.product.vendor.brand`、`ro.product.odm.brand`、`ro.product.original.brand`；识别为跨品牌移植后不盲写 `/sys`，调频写入直接跳过。
- **HyperOS / MIUI、OriginOS / Funtouch、MagicOS / EMUI、Flyme、One UI、红魔 / 努比亚、ROG、Pixel**：统一视为厂商已接管调度，保留原策略，XSE 只做框架层后台整理。
- **Android Go / 低内存 / 手表 / TV 盒子**：`isLowRamDevice()`、`ro.config.low_ram`、`ro.config.go`、总内存 ≤1536MB、手表、≤2GB TV 盒子任一命中即进入轻量策略；跳过深扫描、`fstrim`、`drop_caches`，不启动常驻保活，自动冻结扫描也不会每 2 分钟跑。
- **原生 AOSP 非低端设备**：才允许写保守 governor（优先 `schedutil`），仍不使用 `performance`。

所有识别都是只读属性/API 探测，不修改系统分区、不注入、不硬编码厂商组件。

## 权限口径

- `FOREGROUND_SERVICE`：前台保活服务必需。
- `POST_NOTIFICATIONS`：Android 13+ 显示保活通知；拒绝后服务仍在任务管理器可见。
- `PACKAGE_USAGE_STATS`：常用应用识别；属于特殊访问，需手动授权，未授权自动跳过。低内存设备不会读取 UsageStats。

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

- 标准版：完整诊断 + 厂商画像 + 后台治理 + 存储治理 + 保活；厂商/低端设备只做框架层和缓存层，不覆盖厂商调度。
- 轻量版：单 Activity、无第三方库、无动画、关闭硬件加速；手表/小屏收紧字号与内边距；老设备用 `interactive/ondemand`。
- 无 root 只读扫描，不注入、不修改系统分区；root 后才执行冻结、`am kill-all` 等动作。
- 保活对象仅限用户常用应用 + XSE 自身 + 必要系统组件；低内存设备不启动常驻保活。

## 签名

`keystore/xse-release.jks`，alias `xse`。签名口令通过 `XSE_KS_PASS` 环境变量传入；公开仓库不包含密钥与口令。升级必须使用同一密钥。

签名证书 SHA-256：`9e58b539133ab7a9ea0db93311ccc743bc9e5bdbf46e51fba3077b6263884276`。

## 包体（2.3.0）

| APK | 包名 | versionCode | minSdk | APK 大小 | classes.dex |
|---|---|---:|---:|---:|---:|
| XSE-Full-2.3.0.apk | com.xg.xse | 23 | 24 | 49 KB | 76,264 B |
| XSE-Lite-2.3.0.apk | com.xg.xse.lite | 6 | 19 | 45 KB | 67,880 B |

两版均无 native lib。`android/app` 为早期单版本，已被 `android/full`、`android/lite` 取代，保留作历史参考。

## 验证边界

已完成：Java 编译、d8、aapt2 打包、zipalign、apksigner 签名、`aapt2 dump badging` 版本校验、dex 类存在性检查。

未完成：没有 Android 真机/模拟器，ColorOS 潮汐/风驰、跨品牌 ColorOS 移植、TV 盒子/手表/Android Go 的实际运行与按钮反馈尚未实测；厂商画像目前是编译级验证。
