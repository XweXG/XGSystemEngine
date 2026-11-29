XG SYSTEM ENGINE 2.0.0 · 后台生态治理版 · 安装说明

一、Windows
  Win10/11 安装包：XSE-Setup-2.0.0-Win10-11.exe
    - 自带 .NET 8 运行时，无需额外安装 .NET
    - 默认装到 %LOCALAPPDATA%\Programs\XGSystemEngine，当前用户权限，不需要管理员
    - 安装后从开始菜单或桌面快捷方式启动
    - 建议以管理员身份运行，后台冻结与恢复需要 PROCESS_SUSPEND_RESUME 权限

  Win7/8 安装包：XSE-Setup-2.0.0-Win7-8.exe
    - 基于 .NET Framework 4.8，系统需已安装 .NET Framework 4.8
    - 需要 Windows 7 SP1 及 Universal CRT（KB2999226，通常随 Windows Update 安装）
    - 仅支持 64 位系统（核心引擎为 x64）

  便携版 ZIP：解压即用，不写安装目录；配置与冻结状态保存在 %LOCALAPPDATA%\XGSystemEngine

二、Windows 后台生态页
  - 分类：前台 / 可见窗口 / 音频 / I-O / 深度后台 / 受保护 / 已冻结
  - 冻结：NtSuspendProcess 可逆挂起，不结束进程；系统目录、前台、可见窗口、音频、
    I-O 活跃、浏览器、聊天支付、输入法、云同步、开发工具等默认不冻结
  - 自动冻结：默认开启，5 分钟空闲阈值、均衡策略；仅 XSE 运行期间托管
  - 退出/下次启动：按 pid + 创建时间核对后自动恢复之前的冻结，避免误恢复复用 PID
  - 一键整理：EcoQoS、低内存优先级、Working Set 修剪、移出 P 核 / CPU Sets，不结束进程
  - 结束选中：仍需二次确认，可能丢失未保存数据；优先使用“冻结/恢复”

三、Android 2.0.0（两个独立 APK，可同时安装）
  XSE-Full-2.0.0.apk   包名 com.xg.xse       Android 7.0+（API 24），标准版
  XSE-Lite-2.0.0.apk   包名 com.xg.xse.lite  Android 4.4+（API 19），轻量版
  轻量版适用：老手机 / 低内存设备 / 手表 / Android TV / 电视盒子 / 车机 / 无触控设备

  两版使用同一 release 密钥，签名证书 SHA-256：
  9E58B539133AB7A9EA0DB93311CCC743BC9E5BD8F46E51FBA3077B6263884276

四、Android 后台治理
  - 无 root：只读扫描，不申请任何 uses-permission；可通过 PC 无线 ADB 下发优化
  - 有 root：标准版/轻量版使用 am set-inactive + standby-bucket 做系统级冻结，
    不是 SIGSTOP，不会把进程永久挂起；用户再次启动应用时由系统恢复
  - 前台、可见窗口、正在播放音频、系统/厂商组件、输入法、聊天支付、浏览器等默认保护
  - 自动冻结：每 2 分钟扫描一次；XSE 进程存活期间生效；可随时“解冻”
  - 一键整理：am kill-all + drop_caches；所有写入均为运行时状态，重启恢复
  - 温控：两版都可设置 35–55°C 上限；系统热保护优先，超温自动撤掉 XSE 加成

五、守护进程
  设置页「引擎守护」可启用开机自启（HKCU Run），命令含
  --auto --boost --power-auto --auto-profile --trim-mem 85 --status
  UI 每 15 秒读取心跳，显示 CPU、工作集、系统内存、加速次数、电源计划。

六、升级提示
  - Windows 2.0 可直接覆盖 1.0 安装目录；配置会保留并新增 bgauto/bgtidy/bgidle/bgpreset
  - Android 2.0 与 1.x 使用同一签名，可直接覆盖安装；Full/Lite 包名不同可并存
  - 安装包未做 EV 代码签名，SmartScreen 可能提示“未知发布者”
