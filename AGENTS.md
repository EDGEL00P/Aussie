# AUSSIE - agent notes

Android TV launcher for the Shield TV (Android 11 / API 30) at `192.168.8.242:5555`.
Kotlin + Compose, minSdk 30, compileSdk 37.1, AGP 9.5.3, Gradle 9.6, media3 1.11.1,
NewPipeExtractor.

## Build

Never rely on the ambient Java (it is JDK 11). Use the wrapper with the bundled JDK 21:

```powershell
.\scripts\build.ps1            # debug
.\scripts\build.ps1 -Install   # build + install + set as home
```

Manual: `$env:JAVA_HOME="C:\dev\ShieldTV\CartelTV\.android-sdk\jdk-21.0.9+10"` then
`.\gradlew.bat :app:assembleDebug`. SDK lives at `C:\dev\ShieldTV\CartelTV\.android-sdk`
(`local.properties` already points there).

If Gradle fails with `Unable to delete directory ...\.gradle\caches\9.6.0\transforms`,
kill stray `java` processes first, clear `%USERPROFILE%\.gradle\caches\9.6.0\transforms`,
and rebuild with `--no-daemon`.

## Device

- `adb connect 192.168.8.242:5555`, `adb install -r app/build/outputs/apk/debug/app-debug.apk`
- Home role is held by `com.aussie.tv`. Google's launcher is `disabled-user`.
  Restore with `adb shell pm enable com.google.android.tvlauncher`.
- If home ever blanks: `adb shell pm enable com.google.android.tvlauncher` then relaunch.

## Rules

- Keep `HOME` + `HOME_MAIN` + `LEANBACK_LAUNCHER` on `MainActivity`, `singleTask`,
  `stateNotNeeded`, `excludeFromRecents`. Don't drop `BootReceiver` - it re-asserts home
  after boot/update.
- API 30 device: no splash-screen API, no predictive back.
- Debrid/IPTV keys are user-supplied and stay in private prefs; never hardcode them.
- Cleartext HTTP stays enabled - many panels are HTTP only.
- `versionCode` bumps before every install you intend to keep.
