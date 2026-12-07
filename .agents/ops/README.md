# architect-ops

Writer: architect-ops only. Infra, CI (other than the Trio stub), .env.example, E2E.

## Notes for the next run
- ops-0002 (feat/release-build): `assembleDebug assembleRelease` pass, including a rebuild without the build cache.
  It is big, so it lands after review.
- The Gradle daemon JDK comes from the user-level `org.gradle.java.home`; `gradlew.bat --version` shows it.
  A launcher `JAVA_HOME` of JDK 27 is fine while that is set.
- One `assembleDebug assembleRelease` run on 2026-12-07 failed after `minifyReleaseWithR8` started; the error text
  was not captured. The next release build and a forced full rebuild of both passed. Memory is a guess, not shown.
- Not done: the release APK has not run on a device. Smoke-test Hilt start, Room, workers, dataset export and the
  server connection check.
