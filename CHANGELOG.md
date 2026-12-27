# Changelog

All changes are against the originally uploaded project ZIP, so they include the earlier preset work.

## About
- Reference layout: header with version, identity card, owner card, base-project attributions, footer. Stacks on narrow screens.
- Version and Debug badge come from the installed app.
- The reference's Pojav text was corrected: no Zero Launcher mention, and PojavLauncher is LGPLv3, not GPLv3.
- Added Zalith Launcher 2 (the actual base). Existing acknowledgements, libraries and plugins stay below.
- The Discord button is hidden until `OWNER_DISCORD_URL` in `ArvexAbout.kt` is set.
- Owner avatar is cropped from the reference image. Pixel background and glow are not reproduced. No separate back button (existing Settings navigation is used).

## Presets
- Own card at the top of Settings > Game, in the reference card layout with theme colours.
- Shows only settings ARVEX applies; no renderer, FSR or mode claims.
- Apply, Restore, RAM checks and launch priority as before. The old in-game optimizer is removed.

## Discord Rich Presence
- Activity name set to "ARVEX Launcher".
- Starts at Minecraft's first rendered frame (was: when Play was tapped).
- `GamePresenceService` runs in the launcher; the game process binds to it. Unbinding (exit, crash, kill) clears the activity. No process polling.
- The "In the launcher" status was removed: presence now exists only while Minecraft runs.
- While playing, the binding also keeps the launcher process at a higher priority, so it uses some memory alongside the game.

## Modified files
- `RKB_NOTICE.md`
- `ZalithLauncher/src/main/AndroidManifest.xml`
- `ZalithLauncher/src/main/java/com/movtery/zalithlauncher/game/launch/GameLaunchFlow.kt`
- `ZalithLauncher/src/main/java/com/movtery/zalithlauncher/game/launch/GameLauncher.kt`
- `ZalithLauncher/src/main/java/com/movtery/zalithlauncher/game/perf/RkbSessionStats.kt`
- `ZalithLauncher/src/main/java/com/movtery/zalithlauncher/setting/AllSettings.kt`
- `ZalithLauncher/src/main/java/com/movtery/zalithlauncher/ui/activities/MainActivity.kt`
- `ZalithLauncher/src/main/java/com/movtery/zalithlauncher/ui/activities/VMActivity.kt`
- `ZalithLauncher/src/main/java/com/movtery/zalithlauncher/ui/screens/NormalNavKey.kt`
- `ZalithLauncher/src/main/java/com/movtery/zalithlauncher/ui/screens/content/SettingsScreen.kt`
- `ZalithLauncher/src/main/java/com/movtery/zalithlauncher/ui/screens/content/settings/AboutInfoScreen.kt`
- `ZalithLauncher/src/main/java/com/movtery/zalithlauncher/ui/screens/content/settings/GameSettingsScreen.kt`
- `ZalithLauncher/src/main/java/com/movtery/zalithlauncher/ui/screens/content/settings/RkbPerformanceCard.kt`
- `ZalithLauncher/src/main/java/com/movtery/zalithlauncher/ui/screens/content/versions/VersionConfigScreen.kt`
- `ZalithLauncher/src/main/java/com/movtery/zalithlauncher/ui/screens/game/elements/GameMenuSubscreen.kt`
- `ZalithLauncher/src/main/java/com/movtery/zalithlauncher/ui/screens/game/elements/QuickSettingsPanel.kt`
- `ZalithLauncher/src/main/java/com/movtery/zalithlauncher/ui/screens/main/MainScreen.kt`
- `ZalithLauncher/src/main/java/com/movtery/zalithlauncher/utils/GameResolution.kt`
- `ZalithLauncher/src/main/java/com/movtery/zalithlauncher/utils/RkbDiscord.kt`
- `ZalithLauncher/src/main/jni/rkb_discord/rkb_discord.cpp`
- `ZalithLauncher/src/main/res/values/strings.xml`

## New files
- `ZalithLauncher/src/main/java/com/movtery/zalithlauncher/game/perf/DevicePreset.kt`
- `ZalithLauncher/src/main/java/com/movtery/zalithlauncher/game/perf/DevicePresetStore.kt`
- `ZalithLauncher/src/main/java/com/movtery/zalithlauncher/ui/screens/content/settings/ArvexAbout.kt`
- `ZalithLauncher/src/main/java/com/movtery/zalithlauncher/ui/screens/content/settings/DevicePresetSection.kt`
- `ZalithLauncher/src/main/java/com/movtery/zalithlauncher/utils/GamePresenceLink.kt`
- `ZalithLauncher/src/main/java/com/movtery/zalithlauncher/utils/GamePresenceService.kt`
- `ZalithLauncher/src/main/res/drawable-nodpi/img_owner_rkb.png`
- `ZalithLauncher/src/test/java/com/movtery/zalithlauncher/game/perf/DevicePresetTest.kt`

## Deleted files (remove these by hand if you copy files instead of applying the patch)
- `ZalithLauncher/src/main/java/com/movtery/zalithlauncher/game/perf/ArvexOptimizer.kt`
- `ZalithLauncher/src/main/java/com/movtery/zalithlauncher/game/perf/ArvexPlan.kt`
- `ZalithLauncher/src/main/java/com/movtery/zalithlauncher/game/perf/ArvexPreset.kt`
- `ZalithLauncher/src/main/java/com/movtery/zalithlauncher/game/perf/ArvexStore.kt`
- `ZalithLauncher/src/main/java/com/movtery/zalithlauncher/ui/screens/content/settings/ArvexOptimizerSection.kt`
- `ZalithLauncher/src/main/java/com/movtery/zalithlauncher/ui/screens/content/settings/QuickDeviceOptimizerScreen.kt`
- `ZalithLauncher/src/test/java/com/movtery/zalithlauncher/game/perf/ArvexPlanTest.kt`
