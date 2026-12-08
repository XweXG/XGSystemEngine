# XSE Brute Mode (Windows 3.1.1)

Brute Mode treats the PC as a game console: the running game gets the CPU and GPU, everything else yields.

## What it does

- Scans the process table every **30 seconds**.
- Game process, child processes, launchers, anti-cheat and Windows-critical processes are left alone; the game is raised to High priority and P-cores.
- All other processes are dropped to Idle, bound to E-cores, put in Efficiency Mode, given Low memory priority, and their working set is trimmed when they have no visible window.
- CPU,GPU core and GPU memory clocks are raised to the hardware maximum.
- On exit, only the processes suspended by this session are resumed and each changed setting is restored from its own snapshot.

## Intensities

| Mode | Behavior | Use |
| --- | --- | --- |
| Standard / throttle | Priority, core binding, Efficiency Mode, working-set trim; no freeze | Normal gaming, background downloads and chat keep running |
| Deep / suspend | Additionally freezes non-game processes | Maximum frame rate, nothing in the background to preserve |

Deep suspend freezes browsers, downloaders and chat clients. **Save unsaved work first.**

## Controls

GUI: Advanced Tools -> Kernel panel -> red "Brute Mode" card.

- Enable throttle / Enable deep suspend: confirmation and administrator rights required.
- Run one round: applies once without changing the config.
- Disable and restore: resumes this session's suspended processes and restores clocks.

CLI:

```text
xse_cli --brute on
xse_cli --brute suspend
xse_cli --brute off
xse_cli --brute status
```

## Files

`%LOCALAPPDATA%\XGSystemEngine\`:

- `brute.conf` - enabled, mode (`throttle` / `suspend`), interval, require_game.
- `brute-games.txt` - one process name per line for unrecognized games.
- `brute-status.txt` - last scan/game/throttled/failed counts.
- `brute-freq.tsv` - per-item AC/DC power snapshot restored on exit.
- `brute-suspended.tsv` - PIDs actually suspended by this session.

## 3.1.1 hardening

- Resume only PIDs recorded by this session; never wake every process in the table.
- Restore AC and DC power values separately; never overwrite DC with the AC original.
- Restore only GPU items actually locked (`-lgc`, `-lmc`, `-pl`, `-pm`); skipped items stay untouched.
- Thaw before switching back to throttle mode or when the game exits.
- Keep the frequency snapshot when any restore step fails, so the next disable retries.

## Risks and rollback

- If the game crashes while deep suspend is active, disable Brute Mode to resume everything; sign-out or reboot also clears the freeze.
- If clock restore fails, run `xse_cli --brute restore` again or reset the Windows power plan.
- Laptops: Brute Mode does not lower clocks automatically. Insufficient cooling will hit the thermal limit.
