# Reproducible benchmark procedure

Goal: compare two settings fairly on the SAME device. The launcher records everything automatically
(Settings > Launcher > Performance > "Measured game sessions").

## Fixed conditions (write them down)
- Device model, Android version, battery level (use the same, ideally plugged in or the same %), screen brightness, no other apps running, same room temperature.
- Minecraft version, loader, mods, resource packs, renderer, resolution ratio, RAM setting, in-game video settings (render distance, graphics, **Max Framerate = Unlimited**), same world and seed.
- Change exactly ONE thing between A and B.

## One run (about 3 minutes)
1. Cool phone: wait 5 minutes after the previous run. Start the game from the launcher.
2. Load the same world at the same spawn point. Wait 20 s for chunks to finish loading (not measured).
3. **Static phase (30 s):** stand still, look at the same landmark (GPU-bound baseline).
4. **Movement phase (60 s):** hold forward in a straight line over unexplored terrain in the same direction (chunk generation/meshing stress). Use the same world and start position every time.
5. Optional **long phase (10 min)** for thermal behaviour: keep moving or stand in a busy area.
6. Quit to the title screen and close the game. Open the Performance card and note the newest session.

## What to record per run
Average FPS, **1% low**, **0.1% low**, median and worst frame time, hitches over 50 ms, stalls over 1 s, peak thermal status,
PLAY-to-start times, profile name and heap size. (Fields come from the session card.)

## Decision rule
- Do at least 3 runs per setting; compare the **medians**.
- The change is an improvement only if the median beats the other setting by MORE than the run-to-run spread (max minus min of the repeats).
- Prefer 1% low and hitch count over average FPS: they describe smoothness; the average can hide stutter.
- A swap rate above the panel's refresh rate is not visible; do not chase it at the cost of 1% lows or heat.

## Result table (copy this)
| Setting | Run | Avg FPS | 1% low | 0.1% low | Worst ms | Hitches >50 ms | Peak thermal |
|---|---|---|---|---|---|---|---|
| A: baseline | 1 | | | | | | |
| A: baseline | 2 | | | | | | |
| A: baseline | 3 | | | | | | |
| B: change | 1 | | | | | | |
| B: change | 2 | | | | | | |
| B: change | 3 | | | | | | |

## Tests of the measuring code itself
```sh
gcc -std=c11 -Wall -Wextra -O2 -DRKB_FS_TEST_HOOKS -pthread -I ZalithLauncher/src/main/jni \
  ZalithLauncher/src/test/native/rkb_frame_stats_test.c ZalithLauncher/src/main/jni/rkb_frame_stats.c -o fs_test
./fs_test
gcc -std=c11 -Wall -Wextra -O2 -I ZalithLauncher/src/main/jni \
  ZalithLauncher/src/test/native/rkb_log_buffer_test.c -o log_buffer_test
./log_buffer_test
```

The test hooks force reset/publication and reset/snapshot interleavings deterministically; they are not enabled in the Android build. Both tests also run in CI by `rkb-tests.yml`.

## Comparing ARVEX with another launcher (for example MJ Launcher)
Only claim a result you measured the same way for both launchers.

Make equal: same phone (same battery %, brightness, temperature, no other apps), same Minecraft version and loader, no extra mods,
same world and spawn, same video settings (render distance, graphics, Max Framerate = Unlimited), same renderer family where the
launchers offer it, same RAM setting, same test duration. Change nothing else between launchers. Do at least 3 runs each.

| Metric | How to measure it identically in both launchers | Needs a PC? |
|---|---|---|
| Launch time | Screen-record the tap on Play until the Minecraft main menu appears; read the time from the video. | No |
| Average FPS | Minecraft's own F3 FPS read at the same moments (or an external overlay that works on both). | No |
| Memory use | Android's per-app memory view during the same phase (or `dumpsys meminfo`). | Optional |
| Battery | Battery % lost over a fixed 15-minute run from the same starting %, screen brightness fixed. | No |
| 1% low / 0.1% low / frame-time stability | ARVEX reports them itself. Another launcher exposes nothing comparable, so a fair comparison needs an external tool that watches both the same way (for example SurfaceFlinger frame latency or Perfetto captured over `adb`). | Yes |

Without the external tool, compare only launch time, F3 average FPS, memory and battery, and say so. Do not compare ARVEX's own
1% low with a number from another tool: the methods differ.

## Measuring the startup change (account check overlapped with mod scan and verification)
Compare "PLAY to Minecraft start" in the session card on the same instance, 3 runs before and 3 runs after, with a launch that actually performs an account check
(first launch after the saved session expired, or after an account refresh). A launch where no check is needed is expected to be unchanged.
