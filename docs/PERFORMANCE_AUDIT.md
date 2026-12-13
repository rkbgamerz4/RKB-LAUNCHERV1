# RKB performance audit (static, source-based)

Method: source inspection of renderer selection, swap/vsync handling, environment variables, thread handling, JVM arguments,
and the performance profiles, plus a narrow native clock-path microbenchmark on an MT6769 Android device. No Minecraft gameplay
sessions have been measured; the microbenchmark does not establish gameplay FPS or identify the game's rendering bottleneck.

## Pipeline map
Minecraft (HotSpot JVM) -> LWJGL/GLFW bridge -> GL layer chosen in Settings > Renderer: GL4ES, NG-GL4ES (GL to GLES), Kopper/Zink (GL to Vulkan),
Panfrost, Freedreno, VirGL -> EGL surface -> Android compositor -> display.
Chunk loading and meshing, resource loading and the render-thread CPU work all happen inside the JVM (Minecraft's own threads).
The launcher controls: JVM arguments, native environment variables, renderer choice, resolution ratio, refresh-rate request, sustained mode.

## Findings
| # | Area | Finding (evidence) | Why it matters | Status |
|---|---|---|---|---|
| 1 | Per-frame overhead | `calculateFPS()` previously called `time(NULL)` on every swap in addition to the frame recorder's monotonic clock read. It now derives the once-per-second counter from the recorder timestamp. | Removes one redundant clock read per swap. A device-native microbenchmark measured 243.8 ns versus 136.4 ns per recorder/counter iteration (five-run medians); at 200 swaps/s this is about 21 microseconds saved per second, not a meaningful gameplay-FPS claim. | **Implemented; gameplay impact unmeasured** |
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
| 13 | Legacy renderer selection | The previous Pojav source defaulted to `opengles2` (GL4ES); the current renderer manager previously accepted only UUIDs and otherwise fell back to the first renderer. Legacy GL4ES identifiers now resolve explicitly before that fallback. | A saved legacy renderer choice could silently start a different GL implementation after the source migration. | **Compatibility fix implemented; device's saved selection and gameplay impact unverified** |

## Implemented in this step
- `jni/rkb_frame_stats.c/.h`: lock-free ring of the last 32,768 frame intervals, one monotonic clock read per swap, hooked into `calculateFPS()`. The once-per-second counter reuses that timestamp instead of making a second clock call.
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
- **Profiles** renamed to match the plan: Low-end / Extreme performance, Balanced, Ultra quality (stored ids unchanged). Targets are labelled aspirational. Suggested Minecraft video settings are advice only.
- **Checked and found NOT to be a bottleneck**: the in-game FPS poll (once per second), the log pipe (the listener is attached only while the log window is open).
