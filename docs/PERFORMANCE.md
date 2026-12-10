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
- PLAY -> "Minecraft started" and PLAY -> "sound engine started" (a startup proxy), detected from Minecraft's log text.
  The PLAY timestamp is read once and deleted, and is ignored if older than 10 minutes, so stale values cannot leak into a run.
- Singleplayer world load: from "Starting integrated minecraft server version" to the player's local login line
  (`...[local:...] logged in with entity id`). Shown as "not detected" when either line is missing.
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

## Deliberately NOT implemented (no safe, verified benefit yet)
- Extra JVM flags such as `-XX:TieredStopAtLevel=1`, verification-off flags or huge-page flags (unsafe or slower at steady state).
- Dynamic class-data-sharing archives: they need a clean JVM exit to write the archive, which this launcher does not guarantee.
- Network flags: Java already prefers IPv4 addresses by default (`java.net.preferIPv6Addresses=false`), so there is no safe
  flag to add. The launcher cannot measure or change server or ISP latency.
- Rewriting the player's `options.txt` (render distance etc.): that is the user's data and is only recommended, never changed.
- Any change to world data or the Minecraft runtime.
