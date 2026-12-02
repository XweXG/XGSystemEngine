# XSE Android 2.3.0 · 厂商调度适配

这是一次 Android 专项更新。Windows 端仍是 2.2.0，不随本标签重发。

## 这次改了什么

2.2.0 之前，XSE 的“一键优化”会在部分厂商机上直接写 governor、`drop_caches`、`fstrim`。在 ColorOS 潮汐/极光、一加风驰游戏内核、HyperOS 狂暴引擎这类“厂商已经接管调度”的设备上，两套策略叠加可能反而更卡。

2.3.0 改成先识别、再适配：

- **ColorOS 15+ / 潮汐 + 极光**：不写 governor、不清系统页缓存，只做 `am kill-all` 与本应用缓存清理。
- **一加 ColorOS 15+ / 风驰游戏内核族**：保留厂商 CPU/GPU/触控调度，只做框架层后台整理。
- **非 OPPO 硬件刷 ColorOS**：结合 ROM 属性与 vendor/ODM/original brand 判断跨品牌移植；不盲写 `/sys`，调频写入跳过。
- **HyperOS / MIUI、OriginOS / Funtouch、MagicOS / EMUI、Flyme、One UI、红魔 / 努比亚、ROG、Pixel**：一律保留厂商调度，XSE 不覆盖。
- **Android Go / 低内存 / 手表 / TV 盒子**：跳过深扫描、`fstrim`、`drop_caches`，不启动常驻保活，自动冻结不按 2 分钟跑。
- **原生 AOSP 非低端设备**：才允许保守 governor（优先 `schedutil`），仍不使用 `performance`。

另外补了 Lite 的两个缺口：root 一键释放成功后首屏现在会显示“可用内存 before → after”；root 路径的 `drop_caches`、`fstrim` 也按厂商画像决定是否执行。

## 产物

- `XSE-Full-2.3.0.apk`，versionCode 23，minSdk 24，49,643 B
- `XSE-Lite-2.3.0.apk`，versionCode 6，minSdk 19，45,547 B
- `XSE-Android-Source-2.3.0.zip`

签名证书 SHA-256 与 2.2.0 一致，可直接覆盖升级：

`9e58b539133ab7a9ea0db93311ccc743bc9e5bdbf46e51fba3077b6263884276`

## 验证边界

已完成 Java 编译、d8、aapt2、zipalign、apksigner、`aapt2 dump badging` 版本校验和 dex 类存在性检查。

没有 Android 真机/模拟器，ColorOS 潮汐/风驰、跨品牌 ColorOS 移植、TV 盒子/手表/Android Go 的实际运行、权限弹窗和按钮反馈尚未实测。这版只能确认“编译级、签名级、包结构级”通过，不能把厂商机上的实际流畅度当成已验证。
