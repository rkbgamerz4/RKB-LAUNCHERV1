# ARVEX Launcher branding - what changed and what deliberately did not

## Changed
- App label: `launcher_app_name=ARVEX Launcher` (manifest label, splash text, About, guide, crash screens, task title).
- Short name: `launcher_short_name=ARVEX`; version name suffix `-arvex`; APK file name `ARVEX-Launcher-<debug>-<version>.apk`.
- Icon: the supplied ARVEX logo, with its original shapes and colours (no redraw, no recolouring, no text).
  - adaptive foreground (`drawable-nodpi/arvex_icon_foreground.png`, wrapped by `drawable/ic_launcher_foreground.xml`) on the existing black background colour,
  - themed-icon layer (`arvex_icon_monochrome.png`, wrapped by `ic_launcher_monochrome.xml`),
  - legacy launcher icons for all densities (square and round) and the store icon (512 px).
  The logo's black background was converted to transparency (alpha = brightest channel), so over black it is pixel-identical to the supplied image and on the dark UI it blends in.
- Splash: same logo on the black splash background (already set for light and dark mode).
- In-app logo (`drawable-nodpi/rkb_logo.png`, file name kept so no code changes were needed): top bar, About, game menu ball, control editor.
- Visible text: About card, accessibility labels, "ARVEX Blue" theme colour name, Discord presence line.

## Deliberately NOT changed
- `applicationId` / package name (`com.rkbgamerz.rkblauncher`) and all Kotlin package names.
- `launcher_name=RKB-LAUNCHER` (`BuildKeys.LAUNCHER_IDENTIFIER`): settings storage id (MMKV), guide-progress key, Pictures screenshot folder, offline-server name. Renaming it would reset existing users' settings and move their screenshots.
- Saved accounts keep the `clientToken` they were created with; only NEW logins use the new name for it.
- "RKB Studio" (team/creator line) and "RKB BOOST" (coming-soon feature name) are not the launcher's own name; tell me if they should change too.
- The Discord activity title comes from the Discord application behind the app ID (Developer Portal); it cannot be renamed from the app.
- Internal file/class names starting with `Rkb...`, and unrelated third-party text that contains the word "orbit" (a mod called "VS Orbit", Three.js `OrbitControls`).
