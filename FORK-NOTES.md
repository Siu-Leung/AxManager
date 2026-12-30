# AxManager fork — Android 17 (SDK 37) fix

This is a personal fork of [fahrez182/AxManager](https://github.com/fahrez182/AxManager)
with one change: make activation work on Android 17 (SDK 37).

## Problem (upstream issue #322, #312)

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

## Fix

New helper `server/src/main/java/frb/axeron/server/util/PackageManagerCompat.kt`:
calls `IPackageManager.getInstalledPackages(long, int)` reflectively via
`ServiceManager`, then calls `getList()` on whatever comes back
(`ParceledListSlice` or `PackageInfoList` — both have it), and filters `PackageInfo`
instances. Same "never throw → empty list" contract as the rikka helper.

Replaced all 4 call sites of `PackageManagerApis.getInstalledPackagesNoThrow`:

- `AxeronService.kt` — `resolveRunningManager()`, `sendBinderToClient()`, `getApplications()`
- `AxeronConfigManager.kt` — permission refresh loop

Everything else (`getPackageInfoNoThrow`, `getApplicationInfoNoThrow`,
`getPackagesForUidNoThrow`) was tested on Android 17 and works, so it is untouched.

## Build

`.github/workflows/build-fork.yml` builds `:manager:assembleRelease` on ubuntu-latest
(JDK 21, platform 36, build-tools 36.0.0, NDK 29.0.14206865, cmake 3.22.1) with a throwaway
signing keystore, and uploads the arm64-v8a APK as a workflow artifact.

Note: the APK is signed with a throwaway key, so it cannot be installed over the official
app — uninstall the official one first.
