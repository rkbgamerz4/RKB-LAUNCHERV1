# Rust UI migration - feasibility study (goal kept, not started)

Status: **not implemented**. The goal stays open; this document records why a full rewrite is not
the right first step and what a safe, measurable path looks like.

## Facts about the current code
- The UI is Jetpack Compose + Material 3: ~300 UI source files, ~1,100 `@Composable` functions.
- Text input, soft keyboard/IME, accessibility, system insets, dropdowns, image/video loading,
  navigation back stack and the account/skin flows all come from Compose and the Android framework.
- Minecraft itself runs in a separate game surface (OpenGL via the native bridge). **Launcher UI
  rendering does not influence in-game FPS**, so a Rust UI would not raise FPS. The measurable
  levers for FPS are the JVM/heap settings, the renderer, the game's own settings and mods.

## Options evaluated
1. **Full Rust rendering of the UI** (egui, Slint, Makepad, iced... on `android-activity` + wgpu).
   - Needs a re-implementation of every screen, IME/text fields, accessibility and the Material look.
   - Pixel-identical output to the current design cannot be guaranteed without screenshot diffing per screen.
   - High regression risk for accounts, downloads, controls and Discord integration that are wired into Compose state.
   - Verdict: not recommended as a first step.
2. **Rust as a native logic library behind JNI** (UniFFI or hand-written JNI), UI stays Compose.
   - Good fit for CPU-bound, UI-independent work: mod/modpack metadata parsing, file hashing and the verification cache,
     layout converters, a device/performance monitor.
   - Needs `cargo-ndk` in CI and per-ABI builds (arm64-v8a first).
   - Benefit must be proven by benchmark: Kotlin/JVM is already adequate for most of these.
3. **Rust-rendered widgets inside Compose** (a `SurfaceView`/`AndroidView` hosting a Rust renderer) for a few
   special effects. Possible later, small blast radius.

## Proposed incremental path (each step has a go/no-go)
0. Baseline: screenshot tests of every screen in portrait and landscape (Paparazzi/Roborazzi or device screenshots).
1. CI: add `cargo-ndk` and a no-op JNI library; confirm the APK builds and loads it on a device.
2. Move one pure-logic component (e.g. file hashing) to Rust; benchmark against the Kotlin version on a real device.
   Keep it only if it is measurably faster.
3. Prototype one low-risk screen (About) in the chosen Rust UI framework inside an `AndroidView`; compare against
   the Compose screenshot (pixel diff within an agreed tolerance), and check IME, accessibility and rotation.
4. Only if steps 2-3 pass: migrate further screens one at a time, behind a setting that can switch back to Compose.

## Risks to track
Binary size growth per ABI, build time, crash reporting for native code, text rendering differences, accessibility loss,
and maintenance cost of two UI stacks during migration.
