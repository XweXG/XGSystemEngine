XG SYSTEM ENGINE · Android 双版本（1.0.0）

1. XSE-Full-1.0.0.apk
   包名：com.xg.xse
   最低系统：Android 7.0（API 24）
   适用：主流手机、平板
   功能：设备状态、量化优化（可用内存/进程数差值）、performance 调频、fstrim、
         am kill-all、drop_caches、应用预热、无线 ADB 说明
   大小：24.5 KB

2. XSE-Lite-1.0.0.apk
   包名：com.xg.xse.lite
   最低系统：Android 4.4（API 19）
   适用：老手机、低内存设备、手表（已声明 watch 可选特性，可独立安装）
   功能：单 Activity、无第三方库、无动画、关闭硬件加速；一键释放、interactive/
         ondemand 调频、fstrim、am kill-all、drop_caches；手表小屏自动收紧排版
   大小：20.5 KB

说明：
- 两个包名不同，可同时安装，不会互相覆盖。
- 两版使用同一 release 密钥签名，证书 SHA-256：
  9E58B539133AB7A9EA0DB93311CCC743BC9E5BD8F46E51FBA3077B6263884276
- 无 root 时只读；有 root 才写入，写入均为运行时状态，重启恢复。
- 手表安装：adb install XSE-Lite-1.0.0.apk；Wear 桌面可能需要在手表端允许未知来源。
- 源码与构建脚本见 XSE-Android-Source-1.0.0.zip。
