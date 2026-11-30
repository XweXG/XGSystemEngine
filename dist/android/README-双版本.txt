XG SYSTEM ENGINE · Android 双版本（2.1.0 · 存储与后台治理版）

1. XSE-Full-2.1.0.apk
   包名：com.xg.xse
   版本：2.1.0 / versionCode 21
   最低系统：Android 7.0（API 24）
   适用：主流手机、平板
   功能：设备状态、量化优化、performance 调频、fstrim、am kill-all、drop_caches、
         应用预热、无线 ADB 说明；后台生态卡片；新增“存储与保活”卡片：
         内部存储总/可用、本应用缓存扫描与清理、保活服务、授权常用
   后台：无 root 也执行只读扫描（第三方后台/前台/可见/音频）；有 root 才冻结；
         常用应用按 UsageStats 最近 7 天、前台 ≥5 分钟识别，最多 12 个
   保活：XseKeepAliveService 前台服务 + 低优先级通知 + START_STICKY，只保 XSE 自身
   大小：41,451 字节

2. XSE-Lite-2.1.0.apk
   包名：com.xg.xse.lite
   版本：2.1.0-lite / versionCode 4
   最低系统：Android 4.4（API 19）
   适用：老手机、低内存设备、手表、Android TV / 电视盒子 / 车机
   功能：单 Activity、无第三方库、无动画、关闭硬件加速；一键释放、interactive/
         ondemand 调频、fstrim、am kill-all、drop_caches；手表小屏自动收紧排版；
         新增“存储”弹窗：扫描 / 清本应用缓存 / 保活 / 授权；
         后台按钮无 root 也执行只读扫描
   大小：41,451 字节

说明：
- 两个包名不同，可同时安装，不会互相覆盖。
- 两版使用同一 release 密钥签名，证书 SHA-256：
  9E58B539133AB7A9EA0DB93311CCC743BC9E5BD8F46E51FBA3077B6263884276
- 2.1 新增权限：FOREGROUND_SERVICE、POST_NOTIFICATIONS、PACKAGE_USAGE_STATS；
  不申请全盘存储、无障碍、设备管理员。未授予 Usage Access 时常用识别自动跳过。
- 无 root 只读扫描；有 root 才执行系统级冻结/整理。
- 前台、可见窗口、音频、系统/厂商组件、输入法、桌面、聊天支付、媒体、云同步默认保护。
- 自动冻结每 2 分钟扫描一次，仅在 XSE 进程存活期间托管；退出不自动解冻。
- 保活服务受系统内存极紧策略约束，仍可能被回收；不做互相唤醒/链式保活。
- 手表安装：adb install XSE-Lite-2.1.0.apk；Wear 桌面可能需要在手表端允许未知来源。
- 源码与构建脚本见 XSE-Android-Source-2.1.0.zip。
- 尚未真机 / 模拟器验证：am set-inactive 的 OEM 行为、应用再次启动是否恢复、
  自动冻结定时器、5–6 寸手机布局，均需真机确认。
- 若上架 Google Play，需在隐私政策说明 Usage Access 用途；当前按直接 APK 分发。
