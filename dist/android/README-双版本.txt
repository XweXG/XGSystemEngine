XG SYSTEM ENGINE · Android 双版本（2.0.0 · 后台生态治理版）

1. XSE-Full-2.0.0.apk
   包名：com.xg.xse
   最低系统：Android 7.0（API 24）
   适用：主流手机、平板
   功能：设备状态、量化优化、performance 调频、fstrim、am kill-all、drop_caches、
         应用预热、无线 ADB 说明；新增“后台生态”卡片：
         后台统计、7 类保护识别、扫描 / 整理 / 自动 / 解冻
   root 冻结：am set-inactive <pkg> true + 可选 am set-standby-bucket <pkg> restricted；
             解冻用 false / active；不是 SIGSTOP，不会永久挂起应用
   大小：37,355 字节

2. XSE-Lite-2.0.0.apk
   包名：com.xg.xse.lite
   最低系统：Android 4.4（API 19）
   适用：老手机、低内存设备、手表、Android TV / 电视盒子 / 车机
   功能：单 Activity、无第三方库、无动画、关闭硬件加速；一键释放、interactive/
         ondemand 调频、fstrim、am kill-all、drop_caches；手表小屏自动收紧排版；
         新增“后台”按钮 + AlertDialog，提供扫描 / 整理 / 自动 / 解冻
   大小：33,259 字节

说明：
- 两个包名不同，可同时安装，不会互相覆盖。
- 两版使用同一 release 密钥签名，证书 SHA-256：
  9E58B539133AB7A9EA0DB93311CCC743BC9E5BD8F46E51FBA3077B6263884276
- 两版均无 uses-permission；无 root 只读扫描；有 root 才执行系统级冻结/整理。
- 前台、可见窗口、音频、系统/厂商组件、输入法、桌面、聊天支付、媒体、云同步默认保护。
- 自动冻结每 2 分钟扫描一次，仅在 XSE 进程存活期间托管；退出不自动解冻。
- 手表安装：adb install XSE-Lite-2.0.0.apk；Wear 桌面可能需要在手表端允许未知来源。
- 源码与构建脚本见 XSE-Android-Source-2.0.0.zip。
- 尚未真机 / 模拟器验证：am set-inactive 的 OEM 行为、应用再次启动是否恢复、
  自动冻结定时器、5–6 寸手机布局，均需真机确认。
