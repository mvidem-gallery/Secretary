# architect-ops

Writer: architect-ops only. Infra, CI (other than the Trio stub), .env.example, E2E.

## Notes for the next run
- ops-0002 (feat/release-build): `assembleDebug assembleRelease` pass, including a rebuild without the build cache.
  Reviewed and landed.
- `merge.py land` cannot land a branch that merges `dev` into the prompt branch: its rebase replays the `dev`
  commits (and its ownership gate would refuse human-owned files). Architect advances the prompt branch itself.
- The Gradle daemon JDK comes from the user-level `org.gradle.java.home`; `gradlew.bat --version` shows it.
  A launcher `JAVA_HOME` of JDK 27 is fine while that is set.
- One `assembleDebug assembleRelease` run on 2026-12-07 failed after `minifyReleaseWithR8` started; the error text
  was not captured. The next release build and a forced full rebuild of both passed. Memory is a guess, not shown.
- Not done: the release APK has not run on a device. Smoke-test Hilt start, Room, workers, dataset export and the
  server connection check.
- ops-0005 (feat/onnx-runtime-without-extensions, replaces ops-0004): `onnxruntime-android` only, no extensions; the
  tokenizer is Kotlin (Backend), so the model graph must not use custom tokenizer ops. ABIs are arm64-v8a + x86_64.
  Release APK 2.7 MB -> 84.2 MB, debug 105.8 MB; native libs are 16 KB aligned. No ONNX code has run on a device.
- ops-0006 (perf/smaller-release-apk): release is arm64-v8a only with compressed native libs
  (`useLegacyPackaging`, set per variant because the `packaging` block is global); debug keeps arm64-v8a + x86_64
  uncompressed. Release APK 84.2 MB -> 16.4 MB, debug unchanged at 105.8 MB. Cost: Android extracts the libs on
  install, so the installed app is larger. `zipalign -c -P 16` passes and ELF LOAD alignment is 16 KB.
  A release APK will not install on the x86_64 emulator unless it translates ARM; use debug there.
