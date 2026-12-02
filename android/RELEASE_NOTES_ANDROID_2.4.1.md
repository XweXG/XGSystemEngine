# XSE Android 2.4.1 · 繁星编译器识别

这是 2.4.0 的补丁版。Windows 端仍是 2.2.0，不随本标签重发。

## 新增

- 识别 ColorOS 16 的“繁星编译器”：`ro.build.version.oplusrom` 主版本 >=16 时标记 `fanxingCompiler`。
- 状态页画像追加“繁星编译器”，兼容检测页显示专项说明。
- 不执行 `dexopt`、`pm compile`、ART 编译缓存清理或任何编译产物读写，不打断 Java 到硬件的跨级融合编译链。
- 继续对 ColorOS 16 不写 governor、不执行 `drop_caches` / `fstrim`，只做 `am kill-all` 和本应用缓存清理。

2.4.0 的折叠屏/卷轴屏/LG Wing/双屏、自定义 ROM/GSI/已解锁 BL 适配，以及 2.3.0 的 ColorOS 潮汐/极光、一加风驰、跨品牌 ColorOS、HyperOS / OriginOS / MagicOS、Android Go / TV 盒子 / 手表策略全部保留。

## 产物

- `XSE-Full-2.4.1.apk`，versionCode 25，minSdk 24，53,739 B
- `XSE-Lite-2.4.1.apk`，versionCode 8，minSdk 19，49,643 B
- `XSE-Android-Source-2.4.1.zip`

签名证书 SHA-256 与 2.4.0 一致，可直接覆盖升级：

`9e58b539133ab7a9ea0db93311ccc743bc9e5bdbf46e51fba3077b6263884276`

## 验证边界

已完成 Java 编译、d8、aapt2、zipalign、apksigner、`aapt2 dump badging` 版本校验和 dex 类存在性检查。

没有 Android 真机/模拟器，ColorOS 16 繁星编译器的实际共存行为、折叠/卷轴/滑盖/双屏、自定义 ROM/GSI、TV 盒子/手表尚未实测。
