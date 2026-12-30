# AxManager fork — Android 17 (SDK 37) + Root activation + persistent signing

This is a personal fork of [fahrez182/AxManager](https://github.com/fahrez182/AxManager)
containing three targeted fixes so builds run reliably on Android 17 (SDK 37) with KernelSU
and can be updated in place (`覆盖安装`).

## 1. Android 17 (SDK 37) `PackageInfoList` fix (upstream issue #322, #312)

On Android 17, `IPackageManager.getInstalledPackages(long, int)` returns
`android.content.pm.PackageInfoList` instead of `ParceledListSlice`.
`rikka.hidden:compat:4.4.0`'s `PackageManagerApis.getInstalledPackagesNoThrow` still
declares the old return type, so the interface call throws:

```
java.lang.NoSuchMethodError: No interface method getInstalledPackages(JI)Landroid/content/pm/ParceledListSlice;
```

…which the `NoThrow` wrapper swallows and returns an empty list. In
`AxeronService.resolveRunningManager()` the lookup by `sourceDir` therefore never matches,
`runningManager` stays null, and `axeron_server` loops on
`can't tell the manager yet, retrying in 1s` until the manager gives up with
`No connection from the AxManager server after 10 s`.

**Fix**: `server/src/main/java/frb/axeron/server/util/PackageManagerCompat.kt` keeps the
direct `PackageManagerApis` path below SDK 37, and on SDK 37+ calls
`IPackageManager.getInstalledPackages(long, int)` reflectively via `ServiceManager`, reads
`getList()` on whatever comes back (`ParceledListSlice` or `PackageInfoList`), filters
`PackageInfo` instances, and logs failure exception types via `Log.w("AxPackageManagerCompat", ...)`.

All 5 call sites are routed through `PackageManagerCompat`:

- `AxeronService.kt` — `resolveRunningManager()`, `sendBinderToClient()`, `getPackages()`, `getApplications()`
- `AxeronConfigManager.kt` — permission refresh loop

Everything else (`getPackageInfoNoThrow`, `getApplicationInfoNoThrow`,
`getPackagesForUidNoThrow`) was tested on Android 17 and works, so it is untouched.

## 2. Root activation shell acquisition fix

`AxeronApplication` sets `libsu`'s default builder to `sh -c "'.../libaxsh.so' || su"`.
When the server is not yet running, tapping Direct Activate (Root) or running boot-time root
activation waited 3 seconds for `AxBroker` inside `libaxsh.so` to time out, then ran `su`
inside `sh -c` — bypassing `libsu`'s built-in fallback. Whenever `su` exited without opening
an interactive shell (e.g. missing `/system/bin/su` when SuCompat is disabled, or a stale
KernelSU grant), `libsu` threw `NoShellException` / `IOException: Created process is not a shell`.

**Fix**: `createRootShell()` in `manager/src/main/java/frb/axeron/manager/ui/util/AxeronCli.kt`
acquires a dedicated `su` shell directly (bypassing `libaxsh.so`) and falls back through
common `su` binary paths (`/data/adb/ksu/bin/su`, `/data/adb/ap/bin/su`, `/sbin/su`,
`/system/xbin/su`, `/system/bin/su`). Both `ActivateViewModel.startRootInternal()` (capturing
stdout/stderr explicitly with `.to(ArrayList(), ArrayList())`) and
`BootCompleteReceiver.startRoot()` now use `createRootShell()`.

## 3. Persistent fork signing for in-place updates (`覆盖安装`)

Earlier CI runs generated a throwaway keystore (or ephemeral runner `debug.keystore`) on every
build, changing the signing certificate and Android UID on every reinstall and breaking
KernelSU's allowlist entry.

This fork now ships a dedicated persistent keystore at `gradle/fork-signing.keystore`
(alias `axmanager-fork`, DN `CN=AxManager Fork, O=Siu-Leung, C=CN`, SHA-256 fingerprint
`24:11:5E:EC:E7:9A:14:03:41:21:E0:99:AF:6A:26:E7:F0:6C:A5:B4:7B:E1:DF:2A:99:16:A0:D4:73:8F:61:5D`).
`build.gradle.kts` defaults `signingConfigs["frb-project"]` (used by both `debug` and
`release` in `manager/build.gradle.kts`) to this keystore unless overridden via
`local.properties` (or `SIGNING_KEYSTORE_BASE64` and related repository secrets in CI).

> **One-time migration**: Uninstall any older official or ephemeral-key CI build (such as the
> earlier `r516` debug build) **once**, install a build signed with this keystore, and grant
> Root in KernelSU once. Every subsequent local or CI build from this fork shares the exact
> same certificate and can be updated directly in place (`adb install -r` or tap-to-install).

## 4. Audit fixes, slimming, and UI cleanup

- **Privilege grants reverting to Ask (upstream #303)**: `AxeronConfigManager.updateLocked()` now backfills `entry.packages` via `PackageManagerApis.getPackagesForUidNoThrow(uid)` when `packages == null` and the entry list is empty, and populates `entry.signature` if missing.
- **Plugin WebUI `moduleDir` serialization (upstream #297)**: `KsuWebInterface.moduleInfo()` now returns `modDir.absolutePath` instead of a Gson-serialized `java.io.File`.
- **Plugin WebUI localhost & CORS (upstream #302)**: `WebUIActivity` enables `WebSettings.MIXED_CONTENT_ALWAYS_ALLOW` and adds `Access-Control-Allow-Origin: *` headers on bundled JS, `AxPathHandler`, and icon responses.
- **Plugin uninstall Snackbar**: `PluginList.onModuleUninstall()` now displays the uninstall result Snackbar with a working Re-ignite action instead of discarding unused expressions.
- **Stability hardening**: `PackageManagerCompat` caches the binder/proxy/`Method` together with `isBinderAlive` checks; `Downloader.kt` closes `DownloadManager` cursors safely; `AppsViewModel.AppInfo.uid` guards null `applicationInfo`.
- **Slimming & dependency cleanup**: Removes unreachable legacy screens (`Apps.kt`, `AddApps.kt`), removes the duplicate startup package scan in `AxActivity.kt`, replaces `sdp` dimens in `ic_exec.xml` with `dp`, removes 5 unused dependencies from `manager/build.gradle.kts` (`libsu-io`, `sdp-android`, `sheets-compose-dialogs`), and cleans unused catalog entries.
- **Update check & author promo removal**: Removes the upstream app update checker (`UpdateCard`, `checkNewVersion`, `LatestVersionInfo`, `ReleaseApkSelector`), home `LinksCard`, settings `DeveloperInfo` sheet, and upstream doc URLs/drawables (root `LICENSE` and `NOTICE` are retained for Apache 2.0 compliance).

## 5. Stop wireless debugging prompts on every Wi-Fi switch

On Android 16/17 (including vivo OriginOS 7), leaving `Settings.Global["adb_wifi_enabled"] == 1` active causes `AdbDebuggingManager` to prompt `"要在此网络上允许无线调试吗？"` whenever the phone switches Wi-Fi networks.

- **Auto-disable after wireless/pairing activation**: `AdbStarter.startAdbWireless()` and `AdbPairingService.starter` now reset `adb_wifi_enabled` to `0` once `axeron_server` has started (before notifying callers so timeout cancellation cannot skip it), or immediately if wireless start fails/cancels after turning it on. First-time activation without `WRITE_SECURE_SETTINGS` defers shutdown until `Axeron.addBinderReceivedListenerSticky` fires via `AdbStarter.onManagerReady()`.
- **One-time stale state cleanup**: On startup / binder attach, `AdbStarter.onManagerReady()` clears any `adb_wifi_enabled == 1` left behind by an earlier build once (`cleaned_stale_adb_wifi_v1`).
- **TCP fast-path restored**: Restores `AdbEnvironment.isWifiRequired()` in `AdbStarter`, `ActivateViewModel`, and `BootWatchdogService` so TCP mode does not wait for Wi-Fi or turn on wireless debugging when `adbd` is already listening on a TCP port.
- **Gate cancellation hardening**: `WifiReadyGate` and `AdbWifiGate` now use `AtomicBoolean` guards and expose `stop()`, invoked from `AdbStarter`'s `callbackFlow` `awaitClose`, and `WifiReadyGate` also checks `AdbEnvironment.isWifiConnected()` for Android 12+ where `WifiManager.connectionInfo` is redacted.

## Build

`.github/workflows/build-fork.yml` runs `:manager:testDebugUnitTest :manager:assembleRelease`
on `ubuntu-latest` (Oracle JDK 21, platform 36, build-tools 36.0.0, NDK 29.0.14206865,
CMake 3.22.1), verifies the APK signature and native starter with `apksigner` and `unzip`,
and uploads the `arm64-v8a` release APK with `SHA256SUMS.txt` as `axmanager-fork-arm64`.
