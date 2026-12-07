# Plan: NotiFilter Android prototype

Current step: 8 (1-7 landed; cleartext HTTP for Tailscale waits on QUESTION-0003; run one worker at a time: memory)
Source spec: `01-android-app.md` (local, git-ignored). Contract section 10 is shared with `02-training.md` and `03-server.md`.

## Stack
Kotlin 2.x, Jetpack Compose + Material 3, Navigation Compose, Hilt, Room (exportSchema), DataStore,
WorkManager, Retrofit + OkHttp + kotlinx.serialization (client written, disabled by `serverEnabled = false`),
Coroutines/Flow. Tests: JUnit, Turbine, Robolectric, Compose UI tests. minSdk 26. Gradle wrapper, Kotlin DSL,
version catalog; AGP = newest supported by the installed IntelliJ IDEA Android plugin. JDK 17+.

## Folder structure and owners
- architect-ops: `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradle/**`, `gradlew*`,
  `app/build.gradle.kts`, `app/proguard-rules.pro`, `.gitignore`, `.idea/**`, removal of `Secretary.iml` and `src/`.
- backend: `app/src/main/java/com/notifilter/{service,pipeline,classify,anonymize,data,dataset,notify,work,di}/**`,
  `app/src/main/res/raw/**`, `app/schemas/**`, unit tests `app/src/test/**`, contract `.agents/contracts/openapi.yaml`.
- frontend: `app/src/main/java/com/notifilter/ui/**`, top-level `MainActivity.kt` / `NotiFilterApp.kt`,
  `AndroidManifest.xml`, `app/src/main/res/**` (except raw), `app/src/androidTest/**`, `app/src/debug/**`.

## Steps (spec section 14)
1. Gradle Android project and skeleton; `.gitignore` gains root `/0*.md` specs, `local.properties`, `.idea/` (except code style) and secret-file lines. (ops, then frontend app shell)
2. Contract `openapi.yaml`; NotificationListenerService, FilterPipeline, RuleClassifier, journal. (backend)
3. Anonymizer with >= 30 tests. (backend)
4. Dataset, weak labels, dedup, app_stats. (backend)
5. UI: onboarding, home, journal, rules, settings. (frontend, in parallel with 3-4)
6. Progress and "350" notification, labeling, dataset screen, JSONL export. (backend + frontend)
7. ServerApi, DTOs, RemoteClassifier, FakeRemoteClassifier, disabled workers, server settings. (backend + frontend)
8. Debug tools, tests, polish; acceptance criteria of spec section 15. (all)

## Verification
Command line only: `gradlew assembleDebug`, `testDebugUnitTest`, `lint`. On-device checks are manual by the human.
