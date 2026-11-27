XG SYSTEM ENGINE 1.1.0 · 安装说明

一、Windows（继续提供 1.0.0 构建，功能未变）
  Win10/11 安装包：XSE-Setup-1.0.0-Win10-11.exe
    - 自带 .NET 8 运行时，无需额外安装 .NET
    - 默认装到 %LOCALAPPDATA%\Programs\XGSystemEngine，当前用户权限，不需要管理员
    - 安装后从开始菜单或桌面快捷方式启动

  Win7/8 安装包：XSE-Setup-1.0.0-Win7-8.exe
    - 基于 .NET Framework 4.8，系统需已安装 .NET Framework 4.8
    - 需要 Windows 7 SP1 及 Universal CRT（KB2999226，通常随 Windows Update 安装）
    - 仅支持 64 位系统（核心引擎为 x64）

  便携版 ZIP：解压即用，不写安装目录；配置仍保存在 %LOCALAPPDATA%\XGSystemEngine

二、Android 1.1.0（两个独立 APK，可同时安装）
  XSE-Full-1.1.0.apk   包名 com.xg.xse       Android 7.0+（API 24），标准版
  XSE-Lite-1.1.0.apk   包名 com.xg.xse.lite  Android 4.4+（API 19），轻量版
  轻量版适用：老手机 / 低内存设备 / 手表 / Android TV / 电视盒子 / 车机 / 无触控设备

  两版使用同一 release 密钥，签名证书 SHA-256：
  9E58B539133AB7A9EA0DB93311CCC743BC9E5BD8F46E51FBA3077B6263884276

三、Android 使用
  - 无 root：只读状态，不写系统；可通过 PC 无线 ADB 下发优化
  - 有 root：标准版执行保守 governor / fstrim / am kill-all / drop_caches；
    轻量版执行 am kill-all / drop_caches / fstrim / interactive 或 ondemand
  - 厂商兼容：识别到红魔破坏神、OPPO / 一加 X 模式、华为 / 荣耀性能模式等
    高性能迹象时，保持原调度，不叠加、不硬切
  - 温控：两版都可设置 35–55°C 上限；系统热保护优先，超温自动撤掉 XSE 加成
  - 所有写入均为运行时状态，重启恢复；不改系统分区
  - 两版都没有 uses-permission，不联网、不读存储

四、守护进程
  设置页「引擎守护」可启用开机自启（HKCU Run），命令含
  --auto --boost --power-auto --auto-profile --trim-mem 85 --status
  UI 每 15 秒读取心跳，显示 CPU、工作集、系统内存、加速次数、电源计划。
