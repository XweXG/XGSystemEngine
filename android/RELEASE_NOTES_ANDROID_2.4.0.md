# XSE Android 2.4.0 · 异形屏与刷机兼容

这是一次 Android 功能升级。Windows 端仍是 2.2.0，不随本标签重发。

## 异形屏

新增 `FormFactorProfile`，覆盖：

- 折叠屏：展开 / 合起 / 小折叠，结合 `smallestScreenWidthDp`、近方形宽高比、铰链角度传感器和机型名。
- 卷轴屏：rollable / roll / OPPO X 2021 / Fold n Roll，宽度变化时按新 Configuration 重建界面。
- LG Wing 这类滑盖/旋转屏：识别 Wing / LM-F100 / swivel；普通 LG V60 不再误判为滑盖，检测到第二块显示才标双屏。
- 双屏/多屏：`DisplayManager.getDisplays()` 数量 ≥2 时标记，不写死单屏尺寸。
- 大屏/平板：自动增加左右留白和字号，卡片不横跨整块展开屏。

Full/Lite 都监听 `onConfigurationChanged`；折叠、展开、旋转、卷轴伸展导致形态/宽高变化时重建界面。普通手机横竖切换不会无意义重建。

## 刷机 ROM

- 识别 Lineage / crDroid / Evolution / Arrow / DotOS / Pixel Experience / Havoc / AICP / PHH 等自定义 ROM。
- 识别 GSI / Treble（`gsi`、`treble`、`phh`、`generic` 指纹）。
- 识别已解锁 Bootloader：`ro.boot.verifiedbootstate=orange/yellow`、`ro.boot.flash.locked=0`、`ro.boot.vbmeta.device_state=unlocked`。
- `userdebug + test-keys` 也按自定义系统处理。

这些设备保留系统自带调度，不写 governor、不执行 `drop_caches` / `fstrim`、不盲写 `/sys`；只做 `am kill-all` 和本应用缓存清理。

2.3.0 的 ColorOS 潮汐/极光、一加风驰、跨品牌 ColorOS、HyperOS / OriginOS / MagicOS、Android Go / TV 盒子 / 手表适配继续保留。

## 产物

- `XSE-Full-2.4.0.apk`，versionCode 24，minSdk 24，53,739 B
- `XSE-Lite-2.4.0.apk`，versionCode 7，minSdk 19，49,643 B
- `XSE-Android-Source-2.4.0.zip`

签名证书 SHA-256 与 2.3.0 一致，可直接覆盖升级：

`9e58b539133ab7a9ea0db93311ccc743bc9e5bdbf46e51fba3077b6263884276`

## 验证边界

已完成 Java 编译、d8、aapt2、zipalign、apksigner、`aapt2 dump badging` 版本校验和 dex 类存在性检查。

没有 Android 真机/模拟器，折叠屏、卷轴屏、LG Wing 旋转、双屏、自定义 ROM/GSI、TV 盒子/手表的实际运行和按钮反馈尚未实测。这版只能确认编译级、签名级、包结构级通过，不能把异形屏和刷机机上的实际流畅度当成已验证。
