# ORBIT Launcher branding - what changed and what deliberately did not

## Changed
- App label: `launcher_app_name=ORBIT Launcher` (manifest label, splash text, About, guide, crash screens, task title).
- Short name: `launcher_short_name=ORBIT` (used in acknowledgement texts and the offline-server implementation name).
- Version name suffix `-rkb` -> `-orbit`; APK file name now `ORBIT-Launcher-<debug>-<version>.apk`.
- Icon: adaptive vector foreground + monochrome (themed icon) layer, black background, legacy mipmaps and the store icon, all generated from the ORBIT mark.
  The mark was traced from the supplied artwork into flat shapes (black / electric blue / white), without the blur/glow of the source image.
- Splash: same mark, on the same black background in light and dark mode (otherwise the white parts vanish on a white splash).
- In-app logo (`drawable-nodpi/rkb_logo.png`, file name kept so no code changes were needed) is the ORBIT mark (top bar, About, game menu ball, control editor).
- Visible text: About card, accessibility labels, "ORBIT Blue" theme colour name, Discord presence line.
- Launcher activities (splash + main) open in `sensorLandscape`.

## Deliberately NOT changed
- `applicationId` / package name (`com.rkbgamerz.rkblauncher`) and all Kotlin package names.
- `launcher_name=RKB-LAUNCHER` (`BuildKeys.LAUNCHER_IDENTIFIER`): it is the settings storage id (MMKV), the guide-progress key, the Pictures screenshot folder and the offline-server name.
  Renaming it would reset existing users' settings and move their screenshots folder.
- Saved accounts: each account keeps the `clientToken` it was created with; only NEW logins use the new name for that token.
- "RKB Studio" (team/creator line) and "RKB BOOST" (coming-soon feature name) are not launcher branding; tell me if they should change too.
- The Discord activity title comes from the Discord application behind the app ID (Developer Portal), which cannot be renamed from the app.
- File/class names starting with `Rkb...` are internal.
