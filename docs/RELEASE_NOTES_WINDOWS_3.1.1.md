# XSE 3.1.1 · Windows 发布说明

发布日：2026-12-08　|　Win10/11 x64（自带 .NET 8）　Win7 SP1/8 x64（需 .NET 4.8）

## 这版是什么

3.1.1 不新增功能，专门加固 3.1.0 的「暴力模式」还原路径：关闭或切换强度时只唤醒本会话真正挂起的进程，频率按 AC/DC 和实际锁过的项目逐项还原，不再“一刀切”。

## 修了什么

1. **只唤醒自己挂起的进程**：新增 `brute-suspended.tsv`，`NtSuspendProcess` 成功后记 PID；`--brute off`、切回标准压制、游戏退出、守护进程清理都只对这些 PID 调 `NtResumeProcess`，不再遍历全表唤醒。进程已退出自动丢弃记录；权限不足保留记录下次重试。
2. **AC/DC 分开快照**：电源方案快照由 `power.<项>=值` 改为 `power.<项>.ac` / `power.<项>.dc`，还原时分别写回，不再拿 AC 原值覆盖 DC。旧 3.1.0 快照仍兼容。
3. **GPU 只还原实际锁过的项**：`nvidia-smi -lgc/-lmc/-pl/-pm` 成功后写 `nv.lgc` / `nv.lmc` / `nv.pl_applied` / `nv.pmode_applied` 标记；关闭时只解自己真正锁过的核心频率、显存频率、功耗墙、持久模式。查询失败或驱动拒绝的项不再盲目 `-rgc/-rmc`。
4. **切强度不再遗留冻结**：从深度挂起切回标准压制时，下一轮先精确解冻上次挂起的进程；游戏退出待机时同样解冻，避免后台一直停着。
5. **守护进程清理条件**：配置被手工关闭或异常退出时，只要还留有频率快照或挂起记录就清理一次，不再只看频率快照。
6. **失败保留快照**：频率还原有任何一项失败就不删快照，下一次关闭继续重试。

## 规则（与 3.1.0 一致）

- 每 30 秒扫一次进程表；游戏本体、子进程、反作弊、系统关键进程、前台窗口进程不压制。
- 非游戏进程：`IDLE_PRIORITY_CLASS` + 绑 E 核 + EcoQoS + 内存优先级 2 + 无窗口 `EmptyWorkingSet`；深度挂起再 `NtSuspendProcess`。
- 游戏进程：`HIGH_PRIORITY_CLASS` + P 核 + 内存优先级 5。
- 频率：处理器最低/最高 100%、性能提升模式 2、核心停放下限/上限 100%（AC/DC 双写）；NVIDIA 持久模式、功耗墙、`-lgc` 核心、`-lmc` 显存按硬件上限。
- 无 NVIDIA 或驱动拒绝时标 `[SKIP]`，不谎报。

## 安装包

| 文件 | 适用 | 大小 | SHA-256 |
| --- | --- | ---: | --- |
| `XSE-Setup-3.1.1-Win10-11.exe` | Win10/11 x64，自带 .NET 8 | 3,423,938 B | `b6c255f92b26f76a10d35170d454b3f5e06a5a85827dd8a34b9c91b1f499d560` |
| `XSE-Setup-3.1.1-Win7-8.exe` | Win7 SP1/8 x64，需 .NET 4.8 | 3,255,209 B | `dcc4922e2b5bb48c8c51d4bff6a7448b3579ce1a1ed02050fb42c443f058bfd0` |

源码包与完整校验和见 Release 资产 `XSE-Windows-Source-3.1.1.zip`、`SHA256SUMS-Windows-3.1.1.txt`。

## 验证边界

已完成：MinGW 编译 `xse_core.dll` / `xse_cli.exe` / `xse_daemon.exe`（RC=0）、两个安装包 Inno Setup 打包、VersionInfo 3.1.1.0、DLL 导出表核对、安装包与内置文件哈希核对。

未完成：未在用户主机安装，也未运行 `--brute on/suspend/off`、未锁频、未杀进程、未压测；运行时行为（进程挂起/唤醒、电源方案写入、nvidia-smi 锁频）仍需在目标机验收。安装包未做代码签名，首次运行可能触发 SmartScreen。
