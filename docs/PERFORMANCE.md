# RKB performance profiles and measurements

Nothing here is claimed to be faster until you measure it on your own device.

## Profiles (Settings > Launcher > Performance)
| Profile | Extra Java options | Notes |
|---|---|---|
| Balanced (default, id `balanced`) | none | Exactly the launcher's previous behaviour. |
| High FPS (id `high_fps`) | `-XX:+UseG1GC -XX:MaxGCPauseMillis=50` | G1 with a 50 ms pause target; the heap is unchanged. |
| Maximum performance (id `maximum`) | `-XX:+UseG1GC -XX:MaxGCPauseMillis=30 -XX:+ParallelRefProcEnabled` | G1 with a tighter pause target plus parallel reference processing; the heap is unchanged. |
| Custom (id `custom`) | only the options chosen in the card | Collector (`JVM default` / G1 / Serial / Parallel), G1 pause target and parallel reference processing, stored as independent settings. |

Safety rules (enforced in code and unit-tested):
- `-Xmx` (the RAM setting) is never changed by a profile. Memory allocation remains the existing RAM setting; the Custom profile
  does not duplicate it.
- Collector options are added only on a "server" JVM, and only if no collector or GC tuning
  (`-XX:+Use...GC`, `-XX:MaxGCPauseMillis`, `-XX:[+-]ParallelRefProcEnabled`) is already present in the user's JVM arguments
  (two collectors make the JVM refuse to start, and explicit user choices are never overridden).
- The profile is opt-in; an unknown/missing value falls back to Balanced. Legacy ids `max_fps` and `low_end` are mapped to
  High FPS and Balanced so an upgrade does not lose the user's choice.
- The launcher suggests a profile from RAM and core count but never switches automatically.
- Startup safety net: before a non-Balanced launch a marker file is written and removed as soon as Minecraft writes its first
  log line. If it is still there at the next launch (the JVM rejected an option, or the game was closed before logging anything),
  the launcher returns to Balanced and logs a warning.
- Balanced adds nothing to the Java arguments (the code path returns before any profile logic runs).
- Custom choices are persisted independently, so switching to another profile and back keeps them.

## What is measured (automatically, on the device)
- Phase boundaries, deliberately kept apart so launcher work is never mistaken for Minecraft work:
  | Boundary | Written by | Meaning |
  |---|---|---|
  | PLAY | launcher UI button | start of the whole run |
  | JVM start | right before the native JVM call in `Launcher` | end of all launcher pre-launch work (account, mod scan, verification, argument building) |
  | "Setting user:" / "Sound engine started" | Minecraft log | main-menu proxies |
  | World start | "Starting integrated minecraft server version" | the world save is opened |
  | World generated | "[Server thread/INFO]: Done (" | integrated server finished generating/loading |
  | Playable (proxy) | local login line (`...[local:...] logged in with entity id`) | integrated server accepted the local player; the client still loads terrain after this |
- From these, six numbers are stored per session: PLAY -> JVM start (launcher work), JVM start -> sound engine
  (Minecraft startup), world start -> generated, generated -> local join, plus world start -> playable and PLAY -> playable.
  Every value that was not observed is stored empty and shown as "not detected".
- The in-game world-select click is not visible to the launcher, so "world start" is the integrated server line, not the click.
  The PLAY and JVM timestamps are each read once and deleted, and are ignored if older than 10 minutes, so stale values cannot
  leak into a run.
- **Remote server joins are not measured**: the client log has no reliable marker for them. "Loaded N recipes" and
  "Connecting to" are deliberately not used as proof of a join.
- FPS from the game's own counter, once per second (average, 5th-percentile "low", max), plus the peak thermal status.
- Launcher-side time before the game process starts (pre-existing), and the file-verification cache statistics.
- Statistics are saved every 5 s and synchronously when the game screen closes, using an atomic write (temp file + rename),
  so a crash or kill cannot leave a half-written file.

Limitations: log text differs between Minecraft versions; time resolution is ~0.25-1 s; the "low" value is not a true 1% low
(that needs per-frame timing); the thermal status exists on Android 10+ only. The recorder only reads the log and the FPS counter;
it does not change any game setting.

## How to compare two profiles fairly
Same instance, same world/server, same time of day; let the phone cool down between runs; at least 3 runs per profile;
compare the medians. Switch back to Balanced if a profile does not help.

## World loading: where the time actually goes

A slow world load is not one operation. The launcher can only change the parts below the "renderer" line:

1. Launcher pre-launch (Play -> JVM start): account check, mod scan, file verification, argument building. The account check
   already overlaps the mod scan and verification, and unchanged files are not re-hashed (`rkbFastVerify`). Measured per session.
2. JVM / Minecraft startup (JVM start -> main menu): class loading, resource-index reading, sound engine. Inside Minecraft.
3. World generation/load (world start -> generated): chunk generation, lighting, entity loading. Inside Minecraft/Fabric.
4. Join and client terrain load (generated -> playable): chunk meshes and textures reaching the screen. Inside Minecraft/its renderer.
5. **Shader compilation (Zink/Mesa)**: the first time a world is entered, Mesa compiles the shaders Minecraft uses. On mobile
   GPUs this is often the biggest single cost of the first load, and it is entirely inside the renderer.

What the launcher does about (5): the Mesa shader cache is now kept in `filesDir/shadercache` instead of `cacheDir`, because
Android can evict `cacheDir` under storage pressure (and the built-in file manager can browse it). An evicted cache means every
shader is recompiled on the next world load. The launcher sets both the old (`MESA_GLSL_CACHE_*`) and new (`MESA_SHADER_CACHE_*`)
variable names, a 1 GB cap, and `MESA_DISK_CACHE_SINGLE_FILE=1` where the bundled Mesa supports it; files that already define a
cache location (renderer plugin / per-version config) are left untouched. This cannot speed up the *first* load, and it cannot
remove shader compilation from the renderer; it makes later loads reuse the cache instead of recompiling. Because the cache
location changes once with this update, the first world load after installing it compiles the shaders one more time.

Because `force_glsl_extensions_warn` makes Mesa log a line per shader directive during that first compile, it is now only set
when shader logging is enabled in settings.

The shader cache is a renderer cache, not a JVM profile: it applies to every profile (Balanced included) and does not change any
JVM argument, the RAM setting or the Custom options. The four profiles keep working exactly as described above.

Honest expectation: a 60 s first world load dominated by shader compilation and chunk generation **cannot be turned into 20 s by
launcher code alone**. The session card now shows which of the phases above is actually responsible, so effort goes to the real one.
In-game steps that genuinely help (render distance, Sodium/Embeddium, shader packs) are the player's choice and are never applied
by the launcher.

## Deliberately NOT implemented (no safe, verified benefit yet)
- Extra JVM flags such as `-XX:TieredStopAtLevel=1`, verification-off flags or huge-page flags (unsafe or slower at steady state).
- Dynamic class-data-sharing archives: they need a clean JVM exit to write the archive, which this launcher does not guarantee.
- Network flags: Java already prefers IPv4 addresses by default (`java.net.preferIPv6Addresses=false`), so there is no safe
  flag to add. The launcher cannot measure or change server or ISP latency.
- Rewriting the player's `options.txt` (render distance etc.): that is the user's data and is only recommended, never changed.
- Any change to world data or the Minecraft runtime.
