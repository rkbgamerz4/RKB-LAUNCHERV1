# RKB performance audit (static, source-based)

Method: read-only inspection of the source (renderer selection, swap/vsync handling, environment variables, thread handling,
JVM arguments, the profile code added earlier). **No device measurements exist yet**, so every impact below is a hypothesis to be
tested with `docs/BENCHMARK_PROCEDURE.md`. Nothing here claims a speed-up.

## Pipeline map
Minecraft (HotSpot JVM) -> LWJGL/GLFW bridge -> GL layer chosen in Settings > Renderer: GL4ES, NG-GL4ES (GL to GLES), Kopper/Zink (GL to Vulkan),
Panfrost, Freedreno, VirGL -> EGL surface -> Android compositor -> display.
Chunk loading and meshing, resource loading and the render-thread CPU work all happen inside the JVM (Minecraft's own threads).
The launcher controls: JVM arguments, native environment variables, renderer choice, resolution ratio, refresh-rate request, sustained mode.

## Findings
| # | Area | Finding (evidence) | Why it matters | Status |
|---|---|---|---|---|
| 1 | Measurement | The only FPS signal is a once-per-second swap counter that uses `time(NULL)` (`egl_bridge.c` `calculateFPS`). No frame-time data. | Averages hide stutter; 1% lows, hitches and frame pacing were invisible, so GC pauses, shader compiles and thermal drops could not be told apart. | **Implemented**: native per-frame recorder (see below) |
| 2 | What "FPS" means | The counter counts buffer swaps. Swap interval is forced to 0 unless "VSync in Zink" is on (`egl_bridge.c`, `swap_interval_no_egl.c`). VMActivity asks for the display's highest refresh-rate mode. | A swap rate above the panel's refresh rate is rendered but not displayed (wasted GPU, heat, battery). The 150-400 FPS targets are swap rates; visible smoothness is bounded by the panel and by 1% lows. | Documented; targets must be judged with 1% lows |
| 3 | Renderer | Six renderers, no per-device recommendation (`game/renderer/renderers/*`, `renderer` setting defaults to empty). The GL translation layer runs on the render thread and is usually the biggest CPU/GPU lever. | Likely the largest single factor on most phones. | Candidate: A/B per device. Not auto-switched (compatibility risk) |
| 4 | GPU fill rate | `resolutionRatio` (default 100%) exists. | Strong lever when GPU-bound (check: FPS rises when the ratio drops). | Candidate: measure; not forced (you asked not to force low settings) |
| 5 | Big-core pinning | `bigcore_set_affinity()` is compiled into libpojavexec but **never called** (dead code). It would pin ONE thread to the single fastest core. | Pinning to one core can starve other threads and fight the Android scheduler. | Not enabled. Only worth testing if frame stats show the render thread migrating |
| 6 | Thermal/clock stability | `sustainedPerformance` exists, default off (`VMActivity`). Peak thermal status is already recorded in sessions. | Sustained mode lowers peak clocks to stay steady: may help 1% lows over long sessions, may lower peak FPS. | Candidate: A/B over 10+ min |
| 7 | JVM | Only `-Xms=-Xmx`, `-XX:ActiveProcessorCount=<all cores>` plus LWJGL/awt flags (`Launcher.kt`). No GC flag, so ergonomics choose the collector. ActiveProcessorCount counts little cores too, so GC/JIT thread counts are sized for all cores. | GC pauses show up as hitches. Unproven which collector helps on which device. | Profiles exist (opt-in); judge them by hitches and 1% lows now that those are measured |
| 8 | Profiles (previous work) | Profiles change only heap start and collector. JVM flags rarely dominate FPS; their effect is mainly on hitches. | Expect small FPS change, possible hitch change. | Keep opt-in; validate with new frame stats |
| 9 | Chunk loading / meshing | Minecraft worker threads inside the JVM; the launcher cannot change them. Faster alternatives are mods (Sodium-family, C2ME, ModernFix...), and their GL4ES/Zink compatibility is unverified. | Often large on CPU-bound phones. | Recommendation only; never auto-installed |
| 10 | Game settings | Render/simulation distance, entity distance and "Max Framerate" live in the user's `options.txt` (`MCOptions`). Vanilla caps FPS below "Unlimited" in the Max Framerate option (verify in your game version). | A 120 FPS cap would make 250-400 FPS impossible regardless of the launcher. | Documented; options.txt is never rewritten |
| 12 | Startup pipeline | `TaskFlowExecutor` runs the tasks of a phase strictly one after another (`for (task in phase.tasks)`), and `GameLaunchFlow` put the network account check first, then the mod scan, then file verification, then launch. The account check does not feed the mod scan or the verification. | The waiting times were simply added together. | **Implemented**: the account check now runs in the background while mods are scanned and files verified; the launch step waits for it (`coroutine/OverlappedStep.kt`) |
| 11 | Startup | Launcher-side stages are traced (`RkbLaunchTrace`); in-game resource reload is Minecraft's. Dynamic CDS archives are unsafe here (no clean JVM exit). | - | Measured, not changed |

## Implemented in this step
- `jni/rkb_frame_stats.c/.h`: lock-free ring of the last 32,768 frame intervals, one `clock_gettime` per swap, hooked into `calculateFPS()`.
  Reports average FPS, **1% low** (FPS at the 99th-percentile frame time), **0.1% low**, median, worst frame, hitches over 50 ms and stalls over 1 s.
  Gaps over 1 s (loading screens) are excluded from the distribution so they cannot hide or fake results.
- `RkbFrameStats` (Kotlin) reads it every 5 s and when the game screen closes; it is stored with the session and shown in the existing Performance card ("not measured" when unavailable).
- Tests (host): 8 native test functions (percentile maths, ring wrap, stall exclusion, reset, minimum-frames rule, hitches, a writer/reader thread test); run with plain, ASan+UBSan and TSan builds.
  Measured cost of `rkb_fs_tick()` on this x86 host: ~25 ns per call. That is a host number, not a phone number.

## Not done, on purpose
- No renderer, JVM-flag or setting changes: there is no baseline yet, and the rule is to change only what a measurement supports.
- No claim about the 400 / 250-300 / 150-200 FPS targets. They are hypotheses; the procedure decides pass or fail per device.

## Suggested experiment order (one variable at a time)
1. Baseline on Balanced with the default renderer. 2. Renderer A/B. 3. Resolution ratio 100 / 75 / 50. 4. Sustained mode on/off.
5. Profiles (hitches/1% lows). 6. Mods (Sodium-family) on one version. Keep only changes that beat the run-to-run spread.

## Update: second round
- **Startup (finding 12)**: account check overlapped with mod scan and file verification. Expected saving per launch: the shorter of "account check" and "mod scan + verification"
  (nothing when the saved session is still valid and no check is needed). It is unmeasured on a device: compare PLAY-to-start times before/after with the session card.
  Failure behaviour is preserved: the original exception object is rethrown before launch, and later steps stop early if the login has already failed.
  One visible difference: the "Logging in" entry in the task list now appears just before the launch step instead of first.
- **Measurements added per session**: CPU cores kept busy, peak memory of the game process, display refresh rate (next to the per-frame numbers).
- **Device advisor**: GPU family from the SoC (certain for Qualcomm, "likely" for others), Vulkan version, display refresh rate, and a renderer TEST ORDER built from renderers that exist in this build.
  It is a starting list to benchmark, never applied automatically; Zink is only suggested with Vulkan 1.2+ (the launcher's own threshold).
- **Profiles** (current state): Balanced (default), High FPS, Maximum performance and Custom. The Custom choices (collector,
  G1 pause target, parallel reference processing) are stored independently and persist across restarts and versions.
  Targets are never promises; the measured session card is the source of truth. Suggested Minecraft video settings are advice only.
- **Checked and found NOT to be a bottleneck**: the in-game FPS poll (once per second), the log pipe (the listener is attached only while the log window is open).

## Update: world-loading round

Layer attribution for a ~60 s world load (the launcher only controls the parts marked *launcher*):
- *launcher* Play -> JVM start: account check, mod scan, file verification, classpath/argument building. Already overlapped and
  hash-cached; now measured separately (new `PLAY -> JVM start` column) so it cannot be confused with Minecraft work.
- Minecraft/Fabric JVM start -> main menu: class loading, resource index, sound engine. Not launcher code.
- Minecraft world start -> generated: chunk generation, lighting, entity load. Not launcher code.
- Renderer: **Zink/Mesa shader compilation on the first entry into a world**. Usually the largest single cost on mobile GPUs and
  entirely inside the renderer. The only launcher lever is caching.
- Client join -> playable: chunk meshes/textures. Not launcher code.

Implemented:
- **Persistent Mesa shader cache**: moved from `cacheDir` (evictable by Android and browsable/deletable in the built-in file manager)
  to `filesDir/shadercache`; both legacy and current Mesa cache variable names are set; 1 GB cap; `MESA_DISK_CACHE_SINGLE_FILE=1`
  where supported; existing plugin/per-version cache locations are respected via `putIfAbsent`. Does not speed the first load; it
  keeps later loads from recompiling every shader after an eviction.
- **`force_glsl_extensions_warn`** is now only set when shader logging is enabled (it otherwise writes a log line per shader
  directive during the first compile, in the middle of the world load).
- **Exact phase boundaries**: `markJvmStart()` is written immediately before the native JVM call; the session recorder stores
  PLAY -> JVM, JVM -> sound engine, world start -> generated (`[Server thread/INFO]: Done (`), generated -> local join,
  world start -> playable and PLAY -> playable. Stale timestamps are deleted at session start.

Checked and not changed:
- RAM allocation / `-Xmx`: owned by the user's setting; never touched by a profile or by this round.
- `-XX:ActiveProcessorCount`: the launcher already passes the real core count; changing it would change Minecraft's worker pools.
- `options.txt` / world data: never modified. Chunk-generation settings are the player's choice.
- Launcher-side IO: unchanged files are already not re-hashed (`rkbFastVerify` + `VerifiedHashCache`); no per-launch re-extraction
  of LWJGL/Java components was found (the natives directory is checked with one `isFile` and only re-unpacked when missing).
- Not claimed: any 60 s -> 20 s improvement. Shader compilation and chunk generation happen inside Minecraft/Zink; the new
  phase timings show which one dominates on the device.

## Update: startup round (Play -> first visible main-menu frame)

Audit result for a ~60 s Play -> title screen on the target device (MT6769, 5.6 GB RAM, Android 14):

| Phase | Owner | Finding |
|---|---|---|
| Play -> JVM start | launcher | Account check overlaps the mod scan and verification; unchanged files are already hash-cached. The remaining work is small. Newly measured separately. |
| JVM start -> Minecraft logging | JVM | Runtimes are extracted/checked by the existing component manager; no CDS archive exists in the repo and none is created (no clean JVM exit). |
| Bootstrap/resource reload | Minecraft | Class loading, resource index, pack reload. Not launcher code. |
| Renderer init | Zink/Mesa | GL context, shader compilation for the title screen. Persistent shader cache now survives Android cache eviction (previous round). |
| Sound engine -> title screen | Minecraft | Menu construction and first presented frame. |
| **Launcher log writer** | **launcher (fixed)** | `stdio_is.c` called `write()` + `fdatasync()` for every log line. Minecraft's stdout is a 64 KB pipe read by the logger thread; syncing each line on mobile storage slows that thread, the pipe fills and Minecraft's `System.out` blocks during startup. |
| **Hash-cache flush** | **launcher (moved)** | `RkbLaunchTrace.preLaunchDone()` rewrote the whole verified-file cache synchronously on the Play -> JVM path. Now a daemon thread. |

Implemented:
- `jni/stdio_is.c`: no per-line sync. Lines are written to the page cache (still survives a process crash); the logger
  thread syncs at most once per second, `LoggerBridge_start` syncs the previous file before closing it, `nominal_exit` syncs
  the final file. Power-loss durability only loses at most the last second of log text.
- `RkbLaunchTrace`: `VerifiedHashCache.flush()` runs on a daemon thread, so it cannot delay JVM start.
- `VerifiedHashCache`: the cache file is loaded with a double-checked lock instead of holding the object monitor for
  every one of the thousands of per-file checks during a launch (only the first load takes the lock).
- Render-verified startup boundary: `rkb_fs_frame_count()` (one atomic load) + JNI `nativeFrameCount()` +
  `RkbFrameStats.frameCount()`. The session recorder polls it every 250 ms until the sound engine and a frame are seen.
  "First menu frame" = first presented frame at/after the sound-engine milestone. This is an actual swap, not a log line.
- New session fields (TSV columns 31-33, append-only): `PLAY -> first frame`, `JVM start -> first frame`,
  `PLAY -> first menu frame`. The frame baseline is reset at session start so a stale count cannot fake a frame.
- Docs and card text updated; no layout change.

Checked and not changed:
- No JVM flags added: no CDS/AppCDS (no archive in the repo, no clean exit to dump one), no `-Xverify:none`, no
  `TieredStopAtLevel` overrides. Profiles, RAM setting and user JVM arguments untouched.
- No forced renderer/settings; account, instances, loaders, mods, controls, downloads, Discord RPC and crash handling untouched.
- Mod metadata is re-read once per launch (8 workers); caching it was rejected because a stale cache can misreport enabled
  mods, and the measured cost is small compared with JVM/Minecraft startup.

Not claimed: any 60 s -> 20 s result. The new boundaries are the instrument; only device runs can show where the seconds go.
