# Android, Compose, media3 and Tooling Platform Behaviours

## 1. Compose `produceState(initialValue, key1)` on Key Change

### Takeaway
**CORRECT.** Changing `key1` cancels and restarts the producer coroutine, but the returned `State` retains its previous value rather than resetting to `initialValue`. For a fresh initial value per key, wrap in `key(key1) { ... }` or pair `remember(key1) { mutableStateOf(initialValue) }` with `LaunchedEffect(key1)` (or assign `value = initialValue` at producer start if one stale frame is acceptable).

### Cited Findings
- `produceState(initialValue, key1, producer)` allocates `val result = remember { mutableStateOf(initialValue) }` without keys, passing `key1` only to `LaunchedEffect(key1)` — [ProduceState.kt](https://raw.githubusercontent.com/androidx/androidx/androidx-main/compose/runtime/runtime/src/commonMain/kotlin/androidx/compose/runtime/ProduceState.kt).
- Its KDoc states: "Changes to the `mutationPolicy` and `initialValue` are ignored" — [ProduceState.kt](https://raw.githubusercontent.com/androidx/androidx/androidx-main/compose/runtime/runtime/src/commonMain/kotlin/androidx/compose/runtime/ProduceState.kt).

### Inferences
- Assigning `value = initialValue` inside the producer resets after the effect launches (one frame lag); keying `remember(key1)` or wrapping in `key(key1)` resets synchronously during composition.

### Gaps
- Official side-effects docs show `produceState` cancelling/relaunching on key change but do not prescribe a specific reset idiom — [Compose Side-effects](https://developer.android.com/develop/ui/compose/side-effects).

## 2. Compose TV Key Events Without Focus & Focus-Recovery Safety Net

### Takeaway
**WRONG** (if relying on `onPreviewKeyEvent`/`onKeyEvent` when nothing is focused). Compose delivers those modifiers only when the node or a descendant holds focus; if focus is lost completely, D-pad events never reach user-tree key modifiers. **Correct approach:** intercept at `Activity.dispatchKeyEvent` / `KeyEvent.Callback`, or observe loss on a root `Modifier.onFocusChanged { if (!it.hasFocus) ... }` and restore focus via `FocusRequester.requestFocus()` or `FocusManager.moveFocus(...)`.

### Cited Findings
- `onKeyEvent` and `onPreviewKeyEvent` intercept hardware key events only "when it (or one of its children) is focused" — [KeyInputModifier.kt](https://raw.githubusercontent.com/androidx/androidx/androidx-main/compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/input/key/KeyInputModifier.kt).
- `FocusOwnerImpl.dispatchKeyEvent` queries `findFocusTargetNode()`, falling back only to `rootFocusNode.nearestAncestor(Nodes.KeyInput)` above user composables (`AndroidComposeView` installs `focusOwner.modifier` on the root `LayoutNode`), so unfocused user trees receive no key events — [FocusOwnerImpl.kt](https://raw.githubusercontent.com/androidx/androidx/androidx-main/compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/focus/FocusOwnerImpl.kt); [AndroidComposeView](https://raw.githubusercontent.com/androidx/androidx/androidx-main/compose/ui/ui/src/androidMain/kotlin/androidx/compose/ui/platform/AndroidComposeView.android.kt).
- Compose keyboard docs recommend `KeyEvent.Callback` on `Activity` for activity-level key handling, and `onFocusChanged` (`FocusState.hasFocus`) for observing subtree focus loss — [Compose Keyboard Commands](https://developer.android.com/develop/ui/compose/touch-input/keyboard-input/commands); [React to Focus](https://developer.android.com/develop/ui/compose/touch-input/focus/react-to-focus).
- Official `JetStreamCompose` tracks focus with `onFocusChanged { it.hasFocus }` and recovers focus via `FocusRequester.requestFocus()` — [JetStream DashboardScreen](https://raw.githubusercontent.com/android/tv-samples/main/JetStreamCompose/jetstream/src/main/java/com/google/jetstream/presentation/screens/dashboard/DashboardScreen.kt); [JetStream HomeScreen](https://raw.githubusercontent.com/android/tv-samples/main/JetStreamCompose/jetstream/src/main/java/com/google/jetstream/presentation/screens/home/HomeScreen.kt).

### Inferences
- `Activity.dispatchKeyEvent` is the only reliable key-triggered fallback once Compose focus is completely null, since Compose key modifiers cannot fire without an active target.

### Gaps
- Official `android/tv-samples` do not demonstrate an Activity-level focus-lost recovery safety net.

## 3. Android TV Launchers Consuming Back on Home

### Takeaway
**CORRECT.** Launchers consume Back on the root home screen instead of finishing. If a `HOME`-role activity calls `finish()`, WindowManager detects an empty home root task and immediately restarts/resumes the HOME activity, flashing and losing transient UI state.

### Cited Findings
- AOSP `Launcher3` routes `onBackPressed()` to `LauncherState.onBackInvoked()`, which is a no-op when `this == NORMAL` — [Launcher.java](https://android.googlesource.com/platform/packages/apps/Launcher3/+/refs/heads/main/src/com/android/launcher3/Launcher.java); [LauncherState.java](https://android.googlesource.com/platform/packages/apps/Launcher3/+/refs/heads/main/src/com/android/launcher3/LauncherState.java).
- TV navigation guidelines state Back must ultimately land on the Home/Launcher — [Navigation on TV](https://developer.android.com/design/ui/tv/guides/foundations/navigation-on-tv).
- When the home root task empties after `finish()`, AOSP `Task.resumeNextFocusableActivityWhenRootTaskIsEmpty()` immediately invokes `resumeHomeActivity()` so the display is never empty — [Task.java](https://raw.githubusercontent.com/aosp-mirror/platform_frameworks_base/master/services/core/java/com/android/server/wm/Task.java).

### Inferences
- None.

### Gaps
- None.

## 4. Exact Alarms, `POST_NOTIFICATIONS`, and `minSdk = 30`

### Takeaway
**CORRECT** (note exact constant is singular `SCHEDULE_EXACT_ALARM`, not `SCHEDULE_EXACT_ALARMS`, and `canScheduleExactAlarms()` is API 31+ so requires an `SDK_INT >= 31` guard). Declaring both in the manifest is required when targeting API 31+/33+ regardless of `minSdk = 30`, and Android 11 safely ignores unknown newer permissions.

### Cited Findings
- `SCHEDULE_EXACT_ALARM` (API 31+, special access) was pre-granted on Android 12–13 but is denied by default on Android 14+ for fresh installs targeting API 33+; `USE_EXACT_ALARM` (API 33+, normal) is auto-granted and non-revocable, restricted by Play policy to calendar/alarm-clock apps — [Android 14 Exact Alarms](https://developer.android.com/about/versions/14/changes/schedule-exact-alarms); [Schedule Alarms](https://developer.android.com/develop/background-work/services/alarms/schedule).
- Calling PendingIntent `setExact()`/`setExactAndAllowWhileIdle()`/`setAlarmClock()` without grant throws `SecurityException`; check with `AlarmManager.canScheduleExactAlarms()` (API 31+) — [Android 14 Exact Alarms](https://developer.android.com/about/versions/14/changes/schedule-exact-alarms); [AlarmManager](https://developer.android.com/reference/android/app/AlarmManager).
- `POST_NOTIFICATIONS` (API 33+, dangerous runtime permission) is off by default for new installs on Android 13+ and must be declared in the manifest — [Notification Permission](https://developer.android.com/develop/ui/views/notifications/notification-permission); [Manifest.permission](https://developer.android.com/reference/android/Manifest.permission).
- AOSP `PermissionManagerServiceImpl` skips unknown permissions declared in manifests on older OS versions (`continue`) — [PermissionManagerServiceImpl.java](https://raw.githubusercontent.com/aosp-mirror/platform_frameworks_base/master/services/core/java/com/android/server/pm/permission/PermissionManagerServiceImpl.java).

### Inferences
- Because AGP 9 defaults `targetSdk` to `compileSdk` if unset, declaring these permissions is mandatory even with `minSdk = 30`.

### Gaps
- None.

## 5. Kotlin `Float.coerceIn(min, max)` When `min > max`

### Takeaway
**CORRECT.** `Float.coerceIn(minimumValue, maximumValue)` throws `IllegalArgumentException` when `minimumValue > maximumValue`.

### Cited Findings
- Kotlin stdlib implements `if (minimumValue > maximumValue) throw IllegalArgumentException(...)` — [_Ranges.kt](https://raw.githubusercontent.com/JetBrains/kotlin/master/libraries/stdlib/common/src/generated/_Ranges.kt); [Kotlin coerceIn docs](https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.ranges/coerce-in.html).

### Inferences
- None.

### Gaps
- None.

## 6. `android.util.LruCache` Units and Default `sizeOf`

### Takeaway
**CORRECT.** `sizeOf(K, V)` uses any user-defined unit matching `maxSize`, and defaults to `1` per entry (counting entries).

### Cited Findings
- `LruCache` docs state: "By default, the cache size is measured in the number of entries. Override `sizeOf(K, V)` to size the cache in different units", with `maxSize` equal to the maximum sum of entry sizes (an entry's size must not change while cached) — [LruCache](https://developer.android.com/reference/android/util/LruCache).

### Inferences
- None.

### Gaps
- None.

## 7. media3 1.11.x Track Selection and Playback APIs

### Takeaway
**CORRECT.** All six APIs exist in media3 `1.11.1` with the exact semantics implied by their names.

### Cited Findings
- `DefaultTrackSelector.Parameters.Builder` (extending `TrackSelectionParameters.Builder`) overrides `setTrackTypeDisabled(int, boolean)` (disables selection of that track type), `setOverrideForType(TrackSelectionOverride)` (replaces all overrides of that type), and `setIgnoredTextSelectionFlags(int)` (ignores specified `C.SelectionFlags` for text tracks) — [DefaultTrackSelector.java (1.11.1)](https://raw.githubusercontent.com/androidx/media/1.11.1/libraries/exoplayer/src/main/java/androidx/media3/exoplayer/trackselection/DefaultTrackSelector.java); [TrackSelectionParameters.java (1.11.1)](https://raw.githubusercontent.com/androidx/media/1.11.1/libraries/common/src/main/java/androidx/media3/common/TrackSelectionParameters.java).
- `Tracks.Group.isTrackSelected(int)` returns whether the track at `trackIndex` is selected — [Tracks.java (1.11.1)](https://raw.githubusercontent.com/androidx/media/1.11.1/libraries/common/src/main/java/androidx/media3/common/Tracks.java).
- `ExoPlayer` extends `Player`, inheriting `setMediaItem(MediaItem, long startPositionMs)` and `setTrackSelectionParameters(TrackSelectionParameters)` — [ExoPlayer.java (1.11.1)](https://raw.githubusercontent.com/androidx/media/1.11.1/libraries/exoplayer/src/main/java/androidx/media3/exoplayer/ExoPlayer.java); [Player.java (1.11.1)](https://raw.githubusercontent.com/androidx/media/1.11.1/libraries/common/src/main/java/androidx/media3/common/Player.java).

### Inferences
- None.

### Gaps
- None.

## 8. AGP 9.x `signingConfigs.getByName("debug")` on Release Builds

### Takeaway
**CORRECT.** `signingConfig = signingConfigs.getByName("debug")` is valid in AGP 9.x Kotlin DSL, produces a release APK installable over an existing debug build (matching `applicationId` and certificate), and is not rejected by AGP or Lint (only Play Store / app stores reject debug-signed uploads).

### Cited Findings
- AGP 9.0 DSL exposes `CommonExtension.signingConfigs` and `ApplicationBuildType.signingConfig`, and official docs use `signingConfig = signingConfigs.getByName("debug")` on release-derived build types — [ApplicationBuildType (AGP 9.0)](https://developer.android.com/reference/tools/gradle-api/9.0/com/android/build/api/dsl/ApplicationBuildType); [Macrobenchmark Overview](https://developer.android.com/topic/performance/benchmarking/macrobenchmark-overview).
- Android allows in-place updates whenever signing certificates match; Google Play rejects debug-certificate uploads — [App Signing](https://developer.android.com/studio/publish/app-signing).
- Built-in Android Lint has no check rejecting debug-signed release builds (`HardcodedDebugMode` checks only `android:debuggable` in the manifest) — [Android Lint Checks](https://googlesamples.github.io/android-custom-lint-rules/checks/index.md.html).

### Inferences
- None.

### Gaps
- AGP 9.5.3 patch-specific release notes were not individually fetched, though AGP 9.0 DSL contracts apply across 9.x.

## 9. `adb` Unauthorized on Android 11 TV

### Takeaway
**CORRECT.** On stock unrooted Android 11 TV there is no legitimate way to authorise without confirming the on-screen dialog (wireless `adb pair` requires Android 13+ on TV, and key pre-provisioning needs root or a system image). Previously trusted PCs become unauthorized if "Always allow" was unticked, after 7 days of inactivity, upon revocation, or if host `~/.android/adbkey` changes.

### Cited Findings
- Android 4.2.2+ requires acknowledging the on-screen RSA dialog; wireless debugging (`adb pair`) requires Android 13+ for Android TV (and still needs an on-screen pairing code) — [ADB Docs](https://developer.android.com/tools/adb).
- AOSP `AdbDebuggingManager` checks `/adb_keys` (`SYSTEM_KEY_FILE`, OS image) and `/data/misc/adb/adb_keys` (system/root-owned), persists keys only when `alwaysAllow == true`, and expires unused grants after `DEFAULT_ADB_ALLOWED_CONNECTION_TIME = 604800000` ms (7 days) — [AdbDebuggingManager.java](https://raw.githubusercontent.com/aosp-mirror/platform_frameworks_base/master/services/core/java/com/android/server/adb/AdbDebuggingManager.java); [Settings.java](https://raw.githubusercontent.com/aosp-mirror/platform_frameworks_base/master/core/java/android/provider/Settings.java).

### Inferences
- Without ticking "Always allow", reconnecting after reboot re-triggers authorization because the key was never written to `mAdbKeyStore`.

### Gaps
- None.

## 10. Android Emulator `10.0.2.2` and `adb forward`

### Takeaway
**CORRECT.** Inside the emulator, `10.0.2.2` aliases the host loopback (`127.0.0.1`), and `adb forward tcp:PORT tcp:PORT` forwards host TCP connections on `PORT` to `PORT` inside the emulator.

### Cited Findings
- Emulator network address docs define `10.0.2.2` as the "Special alias to your host loopback interface (`127.0.0.1` on your development machine)" — [Emulator Network Address Space](https://developer.android.com/studio/run/emulator-networking-address).
- Official `adb` docs confirm `adb forward tcp:<host> tcp:<device>` forwards requests from a host port to a device/emulator port — [ADB Docs](https://developer.android.com/tools/adb).

### Inferences
- None.

### Gaps
- None.
