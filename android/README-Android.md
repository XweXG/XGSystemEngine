# XG SYSTEM ENGINE · Android 双版本 2.2.0

两个独立 APK，包名不同，可同时安装：

| 版本 | 包名 | minSdk | 适用 |
|---|---|---|---|
| 标准版 Full | com.xg.xse | 24 (Android 7.0+) | 主流手机，完整状态/优化/后台/存储/保活 |
| 轻量版 Lite | com.xg.xse.lite | 19 (Android 4.4+) | 老手机、低内存设备、手表（Wear 独立安装） |

构建产物：`out/XSE-Full-2.2.0.apk`、`out/XSE-Lite-2.2.0.apk`，同一 release 密钥签名，可直接覆盖升级 2.1.0。

## 2.2.0 改了什么

这一版不改底层策略，重点是把“工程师面板”变成普通人能直接点的简洁首页：

- **标准版**：标题改为「XG 手机助手」。顶部是友好状态卡（可用内存 / 剩余存储），下面三张纵向大卡片：一键加速 / 清理空间 / 保持常用软件。后台、存储、温控、兼容检测、无线 ADB、日志全部收进默认折叠的「高级工具（后台、存储、温控）」。
- **轻量版**：标题改为「XG 轻量助手」。手机 / 平板保留「一键释放」大按钮并新增「清理空间」大按钮；手表 / TV 只保留原大按钮，避免小屏挤爆。温控、刷新 / 兼容 / 说明 / 后台 / 存储与日志收进默认折叠的「高级工具」。
- **无 root 也有可见结果**：标准版一键加速会清本应用缓存并明确说明“其他 App 由系统管理，不会硬关”；轻量版「一键释放」同样不再只写隐藏日志，会在首屏显示清理结果。只有 root 才执行 `am kill-all` 与 drop caches。
- **回到人话**：首屏不再显示 root / API 技术串；技术细节留在高级工具和日志里。

## 权限口径

- `FOREGROUND_SERVICE`：前台保活服务必需。
- `POST_NOTIFICATIONS`：Android 13+ 显示保活通知；拒绝后服务仍在任务管理器可见。
- `PACKAGE_USAGE_STATS`：常用应用识别；属于特殊访问，需在系统设置手动授权，未授权时自动跳过。

不申请存储全盘权限、不申请无障碍、不申请设备管理员。没有 root 时只清理本应用私有缓存，不写系统分区、不注入、不硬关其他 App。若上架 Google Play，需在隐私政策说明 Usage Access 用途；当前按直接 APK 分发。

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
- 有 root 才做系统级写入；无 root 只清本应用缓存并只读扫描，不注入、不修改系统分区。
- 保活对象仅限用户常用应用 + XSE 自身 + 必要系统组件；不保活全部后台。

## 签名

`keystore/xse-release.jks`，alias `xse`。签名口令通过 `XSE_KS_PASS` 环境变量传入；公开仓库不包含密钥与口令。升级必须使用同一密钥。

2.2.0 签名证书 SHA-256 与 2.1.0 一致：`9e58b539133ab7a9ea0db93311ccc743bc9e5bdbf46e51fba3077b6263884276`。

## 实测包体（2.2.0）

| APK | 包名 | versionCode | minSdk | APK 大小 | SHA-256 |
|---|---|---:|---:|---:|---|
| XSE-Full-2.2.0.apk | com.xg.xse | 22 | 24 | 45,547 B | `64814224d7b617e43d0ef47761f30ab78f3aa74b9de80ea9923051cecda601cf` |
| XSE-Lite-2.2.0.apk | com.xg.xse.lite | 5 | 19 | 41,451 B | `725e9b55bb2c146b92bda08a652a733d957911a3a86c5f66325702458ecb5493` |

两版均无 native lib。本轮环境没有真机 / 模拟器，启动、点击、权限弹窗与折叠面板仍需真机验收。旧目录 `android/app` 为早期单版本，已被 `android/full`、`android/lite` 取代，可保留作历史参考。
