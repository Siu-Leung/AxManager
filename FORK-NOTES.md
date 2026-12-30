# AxManager fork: Android 17 package-list compatibility

This fork tracks [AxManager](https://github.com/fahrez182/AxManager). The change
addresses a startup failure reported in [upstream issue #322](https://github.com/fahrez182/AxManager/issues/322).

## Change and scope

On the tested Android 17 (SDK 37) device, `IPackageManager.getInstalledPackages`
returns `PackageInfoList`. `dev.rikka.hidden:compat:4.4.0` references the old
`ParceledListSlice` return descriptor. The resulting `NoSuchMethodError` is
converted to an empty list by the legacy wrapper, which prevents the server from
finding the installed manager. A standalone device probe verified the old call
fails and the platform method can list packages. That probe does not establish
end-to-end startup of this fork.

`PackageManagerCompat` keeps the original path below SDK 37. On SDK 37 and later
it resolves the method by its parameter types, then reads the returned list.
Flags, Android user IDs, manager APK path matching, certificate checks, caller
UID checks, and permission handling are unchanged. Query failure still returns
an empty list and now logs the exception type on the new path. No Android
visibility policy is overridden.

## Files and build

- `server/src/main/java/frb/axeron/server/util/PackageManagerCompat.kt`: SDK-specific query.
- `server/src/main/java/frb/axeron/server/`: server and configuration call sites.
- `.github/workflows/build-fork.yml`: build, verify and archive a debug APK.

Required toolchain: Oracle JDK 21, Android SDK 36, Build Tools 36.0.0,
NDK 29.0.14206865, CMake 3.22.1, and the repository Gradle wrapper. No environment variables or secrets are required for standard debug signing.

```sh
git submodule update --init --recursive
sdkmanager --install 'platforms;android-36' 'build-tools;36.0.0' \
  'ndk;29.0.14206865' 'cmake;3.22.1'
bash ./gradlew :manager:assembleDebug
```

GitHub Actions verifies the APK signature, archive and arm64 starter, then
uploads `axmanager-android17-debug` with `SHA256SUMS.txt`. The APK contains arm64
support, but it is not an arm64-only split. The debug key on each clean runner is
not a stable distribution key; this APK cannot update the upstream APK in place.

## Device acceptance

Use a test device with standard Android debugging authorization, not the existing
installation. On SDK 37, confirm the manager connects after starting the service,
its application list populates, and denied clients remain denied. Repeat basic
activation and package enumeration on SDK 36. These are device checks; a green
build alone does not establish them. Preserve the production app and its data.
