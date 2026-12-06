# QUESTION-0001: Install the Android SDK
Status: answered
From: architect-ops (.agents/ops/questions/draft-android-sdk.md)
Prompt: 0001

No Android SDK on this machine (ANDROID_HOME unset, no default SDK folder, no sdkmanager/adb on PATH).
Needed: SDK Platform 37, Build-Tools 36.0.0, Platform-Tools; then ANDROID_HOME set (covers all worktrees).
JDK 27 is present and sufficient.

Under each answer:
- Installed: architect-ops restores ops_test to assembleDebug and builds once manifest and sources land.
- Different API level: architect-ops changes compileSdk/targetSdk.

Answer (2026-12-06): installed in the default folder, ANDROID_HOME set at user level. Packages: platforms/android-37.0, build-tools/36.0.0. Build check pending after restart.
