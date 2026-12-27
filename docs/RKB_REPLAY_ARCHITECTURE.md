# RKB Replay - architecture, compatibility matrix, file format, roadmap

Status: **foundation only.** The replay *file format, recording session, storage and crash recovery* exist and are tested.
**Nothing records a real game yet**, because capturing player/world state needs code running inside the game JVM and no such
adapter has been written or tested. The launcher must not show any "Record" control as working until it exists.

## 1. What was inspected
- `game/launch/Launcher.kt`, `LaunchArgs.kt`, `GameLauncher.kt`, `JvmLauncher.kt`: the game is started by `JvmLauncher`/`GameLauncher`
  inside the `:game` process (`VMActivity`); JVM arguments are assembled in `Launcher.progressFinalUserArgs`.
- `-javaagent` is already used for authlib-injector, nide8auth, MioLibPatcher and the Cacio agent (`LaunchArgs.kt`, `Launcher.kt`),
  and `LibPath` shows where launcher-managed jars live. **Launcher-injected, in-game code is therefore technically viable**
  without asking the user to install a mod.
- `LoggerBridge` (native log pipe), `CallbackBridge.getCurrentFps()` (the only game state the launcher already sees).
- `ui/screens/game/elements/GameBall.kt`: the only floating control is the in-game ball. There is no `SYSTEM_ALERT_WINDOW`
  permission, so a system-wide overlay does not exist; the "floating controller" must live in the game screen.
- `path/PathManager.kt` (storage roots), `setting/AllSettings.kt` (settings), `docs/PERFORMANCE.md`, `docs/RUST_UI_FEASIBILITY.md`.

## 2. The central constraint
Player position, entities and chunks live in the Minecraft client **inside the HotSpot JVM**. The launcher UI (Compose, ART) cannot
read them. Recording therefore needs a game-side component:

```
 Launcher (ART / Kotlin)                          Game JVM (HotSpot, in the :game process)
 -----------------------------                    ------------------------------------------
 Replay manager UI (list, rename, delete)         RKB replay agent  (-javaagent, launcher-managed jar)
 ReplayStorage: validate, recover, cleanup   <--> core: RecordingSession + RkbrecWriter   (this repo, pure Java)
 GameBall: start / stop / quick save / status      adapters: read client state per (loader, MC version)
 control channel (small file or local socket) ---> commands: start, stop, pause, quick-save, status
```
The core is plain Java with no Android imports so the same sources run in both places.

## 3. Adapters (planned) and honest unknowns
A common `GameAdapter` contract (read a client snapshot: player pose, dimension, flags; later entities/blocks/events) with one adapter per
ecosystem. **None is implemented.** Obstacles that must be solved per version and verified against real game jars:
- **Vanilla**: runtime class/field names are obfuscated (versions before the unobfuscated releases). The version JSON can point to the official
  mapping file, so names can be resolved at launch; this needs testing per Minecraft version.
- **Fabric / Quilt**: runtime uses intermediary names; an agent or a launcher-managed hook must target those per version.
- **Forge / NeoForge**: different runtime naming and event buses, differing between Minecraft generations.
- Replaying a world needs more than player pose (chunks, entities, block changes). The usual approach is recording the client-bound packet
  stream, which is protocol-version specific. That belongs to format v2 (see section 6) and is a large piece of work.

Only information the client legitimately receives may be recorded. Nothing hidden by the server, no permission bypass.

## 4. Compatibility matrix (what is claimed)
| Loader | Minecraft versions | Recorder adapter | Status |
|---|---|---|---|
| Vanilla | any | none | NOT_IMPLEMENTED |
| Fabric | any | none | NOT_IMPLEMENTED |
| Quilt | any | none | NOT_IMPLEMENTED |
| Forge | any | none | NOT_IMPLEMENTED |
| NeoForge | any | none | NOT_IMPLEMENTED |

`ReplayCompatibility.supportFor()` is the single source of truth and is unit-tested to never report support without an adapter.
A row changes only after the adapter exists AND was run against that real Minecraft version.

## 5. What exists and is tested (`com.movtery.zalithlauncher.replay`)
| Piece | Behaviour |
|---|---|
| `RkbrecWriter` | writes `.rkbrec.part`, per-chunk CRC32, END footer, fsync, atomic rename; rejects NaN, backwards time, unknown dimension |
| `RkbrecReader` | streaming scan + full read; stops at the first bad chunk and reports the valid prefix; skips unknown chunk types |
| `ReplayStorage` | unique safe names, list, rename, delete (inside the folder only), recovery of interrupted recordings, `.corrupt` quarantine |
| `RecordingSession` | background writer thread, capture interval, bounded queue (memory limit, drops are counted), pause/resume, quick-save marker, max duration/size auto-stop |
| `ReplayCompatibility` | honest support gate |
Tests: `RkbrecTest` (18 cases). The frames in the tests are synthetic **test data**; the product never creates replay data by itself.

## 6. `.rkbrec` format, version 1 (big-endian)
```
MAGIC "RKBREC\r\n" (8) | u16 formatVersion | u16 flags(0) | u32 metadataLength | metadata | u32 crc32(metadata)
metadata := u16 count, count x (UTF key, UTF value)         required keys: mc_version, loader, adapter, world_kind,
                                                            player_name, created_epoch_ms (others allowed)
chunk    := u8 type | u32 payloadLength | payload | u32 crc32(type, length, payload)     payload <= 1 MiB
 0x01 PLAYER_STATE : u32 tMs, f64 x, f64 y, f64 z, f32 yaw, f32 pitch, u8 flags, u16 dimensionIndex
 0x02 DIMENSION    : u16 index (0,1,2... in order), UTF name
 0x03 EVENT        : u32 tMs, UTF kind, UTF data
 0x04 MARKER       : u32 tMs, UTF label
 0xFE END          : u64 durationMs, u32 stateCount, u32 chunkCountBeforeEnd, u8 recovered
```
- A file without a matching END chunk is **incomplete**; recovery keeps the valid prefix, appends END with `recovered=1` and renames it.
- Readers must skip unknown chunk types after verifying their CRC (forward compatibility); unsupported `formatVersion` is rejected.
- Planned v2 chunks (not implemented): packet stream, chunk/section data, entity tracks, camera keyframes.

## 7. Performance design (unmeasured)
Game thread does a bounded non-blocking queue insert; one daemon thread serializes; a minimum capture interval limits the frame rate;
the queue size is the memory ceiling; duration and file-size limits stop runaway recordings; interrupted `.part` files are repaired or
quarantined at startup. **No FPS/RAM/IO claim is made until it is benchmarked on a device.**

## 8. Roadmap (each step has a go/no-go)
1. Agent skeleton: launcher-managed jar added via `-javaagent` only when replay is enabled; control channel; no-op when no adapter matches. Verify it cannot affect normal launches.
2. First adapter on ONE (loader, version), run on a real device, record real pose, verify the file with `RkbrecReader` / `ReplayStorage.validate`.
3. Floating controller in `GameBall` (start, stop, quick save, status) wired to step 1; hidden when the matrix says NOT_IMPLEMENTED.
4. Replay manager screen (list/rename/delete/recover) using `ReplayStorage` - this part needs no game-side code and can ship earlier.
5. Format v2 (world and entity data) and playback/editor (timeline, free camera, keyframes, speed). Playback needs a replay viewer that reconstructs a client world; scope and feasibility to be studied before committing.
6. Additional versions and loaders one by one, each added to the matrix only after on-device verification.

## 9. Known limitations
No in-game recorder, no playback, no editor, no UI. Player-pose-only data cannot reconstruct a world. Tests ran on a desktop JDK, not on an Android device.
