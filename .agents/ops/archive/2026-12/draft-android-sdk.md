# Android SDK is not installed

Status: open

## What I need
No Android SDK was found: `ANDROID_HOME` and `ANDROID_SDK_ROOT` are unset, there is no `local.properties`, and
`%LOCALAPPDATA%\Android\Sdk` does not exist. `gradlew.bat help` and dependency resolution work without it, but
`assembleDebug`, `lint` and `testDebugUnitTest` need it.

Please install (SDK Manager in IntelliJ: Tools -> Android -> SDK Manager, or `sdkmanager`):
- Android SDK Platform 37 (compileSdk/targetSdk = 37; AGP 9.1.1 supports API 37)
- Android SDK Build-Tools 36.0.0 (the AGP 9.1 minimum)
- Android SDK Platform-Tools (for `adb`)

Then create the untracked file `local.properties` in the project root with `sdk.dir=<path to the SDK>`, or set
`ANDROID_HOME` to that path. Each worktree needs it (ANDROID_HOME covers all of them at once).

Also note: the only JDK found is 27. Gradle 9.9.3 runs on it and the code compiles to JVM 17 bytecode
(`compileOptions`), so no extra JDK is required; JDK 17 is fine too.

## Under each answer
- SDK installed: I will run `gradlew.bat assembleDebug` as soon as frontend/backend land a manifest and sources.
- Different API level preferred: I change `compileSdk`/`targetSdk` in `app/build.gradle.kts`.
