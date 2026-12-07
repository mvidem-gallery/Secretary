# architect-ops

Writer: architect-ops only. Infra, CI (other than the Trio stub), .env.example, E2E.

## Notes for the next run
- ops-0002 (feat/release-build) is committed but not verified or landed. Run `assembleDebug assembleRelease` with
  `JAVA_HOME` set by the dispatcher (QUESTION-0002); JDK 27 fails in `jlink`.
- After R8 runs, check for missing-class errors (Tink through security-crypto is a likely source) and smoke-test the
  release APK on a device: Hilt start, Room, workers, dataset export, server connection check.
