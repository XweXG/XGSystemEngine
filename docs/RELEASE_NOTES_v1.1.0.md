# XSE v1.1.0 · Android 厂商调度兼容 / 自定义温控 / 全形态轻量版

> Windows 端继续沿用 1.0.0 的安装包；这次重点在 Android。
> 不跟厂商性能模式抢方向盘，也不拿老设备当试验田。

## 这次更新解决什么问题

很多“性能优化”工具会在红魔“破坏神”、OPPO / 一加 X 模式、华为 / 荣耀性能模式已经开启时，再把 governor 强行写成 `performance`。结果不是更快，而是和厂商调度叠加、触发更早的降频。

XSE 1.1.0 改成**先探测、再让路**：

- 读取品牌族、系统版本、SoC、当前 governor、公开 `getprop` 高性能属性、电池温度与 Thermal Status。
- 识别到厂商高性能迹象：**保持原调度**，只做内存回收、fstrim 等补充，不写 governor。
- 识别不到：AOSP / 未知机型最多走 `schedutil`；轻量版老设备走 `interactive` / `ondemand`。
- 不做硬编码私有组件、不强切厂商模式、不改系统分区。

## 温控：上限你定，系统热保护优先

- 标准版与轻量版都加入 **35–55°C** 用户自定义上限，设置持久化。
- 接近上限：先撤掉 XSE 自己的调频加成，恢复原 governor。
- Thermal Status 进入 SEVERE / CRITICAL：直接不写；严重档连 fstrim 都跳过。
- 温度采样只在状态查询和优化动作时做，不常驻轮询，避免监控本身发热。

## 轻量版：不只手表

`XSE-Lite-1.1.0.apk` 的 Manifest 已声明：

- `android.hardware.touchscreen` 可选
- `android.hardware.type.watch` / `television` / `automotive` 可选
- `android.software.leanback` 可选
- `LEANBACK_LAUNCHER` 入口

UI 会自动识别：

- 手表 / 圆屏：收紧字号、内边距，触控优先
- Android TV / 电视盒子：放大按钮，D-pad 默认聚焦“一键释放”
- 车机 / 无触控设备：遥控 OK 键执行
- 低内存设备：单 Activity、无动画、关闭硬件加速
- 无电池温度 / 无传感器：降级为 Thermal Status 判断

标准版仍专注手机 / 平板，不铺开多形态。

## 包体量化（静态）

| APK | 包名 | minSdk | APK | classes.dex | 方法数 | 类数 |
|---|---|---:|---:|---:|---:|---:|
| XSE-Full-1.1.0.apk | `com.xg.xse` | 24 | 29,163 B | 32,544 B | 234 | 16 |
| XSE-Lite-1.1.0.apk | `com.xg.xse.lite` | 19 | 29,163 B | 30,148 B | 225 | 17 |

两版都没有 `uses-permission`、没有 native lib、没有第三方依赖。轻量版因为新增多形态判断与温控，体积从 20.5KB 增至约 29KB，仍是极小包。

## 兼容边界

| 项目 | 状态 |
|---|---|
| 红魔 / 努比亚、OPPO / 一加 / realme、华为 / 荣耀、小米 / 红米 / 黑鲨、vivo / iQOO、三星、ROG 等 | 只读识别品牌族与高性能迹象；无法保证 100% 读到私有模式开关 |
| HarmonyOS 3 / 4 | 按 Android 兼容处理 |
| HarmonyOS 5 / NEXT | 不兼容 APK，不提供假支持 |
| Android 4.4–6.0 | 轻量版可安装；部分 `/sys` 节点可能不可读，自动降级 |
| Android TV / 盒子 | 轻量版支持遥控焦点；不依赖 Google 服务 |
| 真机 PSS / 冷启动 | 仍未实测；只发布可验证的 APK / dex 静态数据 |

## 下载

- Android 标准版：`XSE-Full-1.1.0.apk`
- Android 轻量版：`XSE-Lite-1.1.0.apk`
- Windows 安装包 / 便携版：继续提供 1.0.0 构建，功能未变

校验和见 `SHA256SUMS-release.txt`。Android 证书 SHA-256：

`9e58b539133ab7a9ea0db93311ccc743bc9e5bdbf46e51fba3077b6263884276`

### 蓝奏云镜像

Android 1.1.0（本次新增）：

- 标准版 APK：`https://wwayi.lanzoum.com/iV6Z74hhokeh`，密码 `6gj5`
- 轻量版 APK：`https://wwayi.lanzoum.com/ikOhS4hhokib`，密码 `9d9b`

Windows 1.0.0（未升级，继续提供）：

- Win7/8 安装：`https://wwayi.lanzoum.com/ie1be4hdvsva`，密码 `b60r`
- Win10/11 安装：`https://wwayi.lanzoum.com/iR8qO4hdvt5a`，密码 `7bbc`
- Win7/8 便携：`https://wwayi.lanzoum.com/iJs094hdvt8d`，密码 `9tbt`
- Win10/11 便携：`https://wwayi.lanzoum.com/i3tfj4hdvv0h`，密码 `5w68`
- SHA256 校验：`https://wwayi.lanzoum.com/iIr044hdvv1i`，密码 `arhd`
- 安装说明：`https://wwayi.lanzoum.com/iv1Tv4hdvv2j`，密码 `f83v`

### 发布会材料

- Keynote PPT：`https://github.com/XweXG/XGSystemEngine/releases/download/v1.1.0/XSE-v1.1.0-Keynote.pptx`
- 成片 MP4：`https://github.com/XweXG/XGSystemEngine/releases/download/v1.1.0/XSE-v1.1.0-Keynote.mp4`

## 安装

```bash
adb install -r XSE-Full-1.1.0.apk
adb install -r XSE-Lite-1.1.0.apk
```

两版包名不同，可同时安装；同一 release 密钥签名，可直接覆盖 1.0.0 升级。无 root 只读，有 root 才写运行时状态，重启即恢复。

## 一句话

**不是把 governor 写成 performance，而是让 XSE 知道什么时候不该写。**
