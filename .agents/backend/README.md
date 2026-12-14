# Backend

Writer: backend only.

## Module map
- `service/NotiFilterListenerService`: thin; extracts the notification, calls `FilterPipeline`, forwards `onNotificationRemoved` to `RemovalHandler`, rebinds on disconnect.
- `pipeline/FilterPipeline`: pre-filter, anonymize, classify, dataset, journal, act. Takes a `NotificationActuator` so tests need no Android.
- `classify/`: `RuleClassifier` (spec 5.2 order), `HeuristicScorer` (5.3), `KeywordMatcher`, `CompositeClassifier`
  (rules only until step 7), `RuleSettingsSource` (implemented by `RulesRepository`).
- `data/`: Room DB v2 (`journal`, `app_rules`, `app_stats`, `dataset`); `Migrations.kt` has MIGRATION_1_2.
- `data/repo/`: `RulesRepository` (DataStore + `app_rules`; also the classifier's `RuleSettingsSource`), `JournalRepository` (`JournalSource`), `RulesProfileApplier` (onboarding profiles; package lists in `res/raw/profile_apps.json`).
- `dataset/`: `DatasetRepository` (sha256 dedup, rule weak labels, sensitive flag), `RemovalHandler` (onNotificationRemoved: reason, shown seconds, behaviour labels, app_stats), `LabelResolver` (manual > rule > behavior; weights 1.0 / 0.6 / 0.4), `RoomDatasetProgressSource`.
- `notify/RestoredNotifier`: re-posts a removed notification in the `restored` channel.
- `anonymize/`: `Anonymizer` interface; `LayeredAnonymizer` (regex layer, contact names via `ContactNameSource`, sensitive-app list from `res/raw/sensitive_apps.json`). Contact layer is skipped when READ_CONTACTS is not granted.
- `di/DataModule.kt`: Hilt modules (database, DataStore, DAOs, clock, classifier, bindings).

- `server/`: Python package `notifilter_ml` (training, spec 02); `features.build_text` is the only copy and part 3's
  server imports it. See `notes/training-package.md`.

## Decisions
- `Decision` gained `snoozeMs` (quiet hours need a duration); `NotificationInput` gained ongoing/foreground/group-summary flags so the pre-filter is pure.
- Pipeline order: classify, load settings, app_stats "shown", dataset record, journal (with `datasetId`), act. Journal is written before cancel; dataset and stats failures never change the decision.
- `app_stats.windowCount` is a tumbling 24 h window, not a rolling one.
- Behaviour labels never replace a rule label; a later behaviour label replaces an earlier one. Click = label 1; swipe under 10 s = label 0; any single swipe also counts in `app_stats.swiped`. Own removals, timeouts and "clear all" store only the reason.
- The dedup hash puts a NUL between package, title and text (the spec shows plain concatenation).
- Dataset rows carry local-only `notificationKey` and `lastPostedAt` to match `onNotificationRemoved` to a record; they are not exported.
- Step 6: `dataset/` has `DatasetProgressTracker`, `LabelingRepository` (+`LabelingQueue` order), `DatasetExporter` (+`DatasetRow`), `MilestoneChecker` (flag set only after the notification was shown). `data/repo/AppSettings.kt` is `SettingsSource` (DataStore). `work/` has the three workers, `BackgroundScheduler`, `NotiFilterInitializer`; workers reach Hilt through an entry point, so no `HiltWorkerFactory`. `notify/` has `NotificationChannels`, own notifiers and `LabelingActionReceiver`.
- "Прибрати беззвучно" is stored only (no listener API to mute a posted notification).
- Frontend actions for step 6 are in `requests/0002-step6.md` (initializer call, deep link, receiver in the manifest).

- Step 7: `data/remote/` has `ServerApi` + DTOs (contract), `ServerSettingsSource` (DataStore; token encrypted by
  `SecretCipher`, Keystore AES-GCM), `ServerClientFactory` (`ServerApiSource`: builds Retrofit/OkHttp lazily, never while
  the server is off except `requireEnabled = false` for the connection check), `ServerRepository` (`checkConnection`,
  `refreshModelStatus`), `LabelSync`. `classify/RemoteClassifier.kt` has `RemoteClassifier` (800 ms, any error ->
  KEEP/FALLBACK, sensitive/unsafe never sent), `FakeRemoteClassifier` (main, only with the debug setting) and
  `ConfiguredRemoteClassifier`. `data/log/AppLog` is the only logger (content dropped in release).
- `Decision.ruleAction/ruleReason` keep what the rules said when the model answered; only `source == RULE` and confident
  decisions give a weak label. `setManualLabel` resets `synced`.
- `dataset/DatasetAdmin` (delete, clear). Frontend has to bind it into `DatasetBrowseSource` (`requests/0003-step7.md`).
- No MockWebServer in the version catalog: API tests run Retrofit over a fake OkHttp interceptor (`ServerApiTest`).

- Step 8: `dataset/debug/DebugTools` (test notifications, counter 349; no-ops unless `@DebugBuild` is true),
  `DebugIdentity` (listener swaps a `debug.*` identity only for own notifications on channel `debug` in debug builds;
  the pipeline pre-filter is unchanged), `notify/DebugNotifier`, `service/reliability/` (`NotificationAccessChecker`,
  `DeviceHints`). Synthetic rows have ids `debug-N`. Frontend actions: `requests/0004-step8.md`.

- Acceptance (be-0010): tests in `app/src/test/.../acceptance/`. `classify/ProtectedNotifications` runs in the pipeline
  after every classifier: calls and codes are never touched, messengers are never removed (quiet-hours snooze still
  applies). Its messenger list must include `res/raw/profile_apps.json` messengers. `safeChannel` drops channel ids with
  more than 3 digits or an `@`; contact names inside channel ids are not detected.

## Notes for the next run
- Step 8 is debug tools and polish. The server is still unreachable in tests; a real server run is for `03-server.md`.
- Messengers are never removed, even in "Прибирати" mode (accepted, spec 15). `requests/0006-acceptance.md` is for Frontend.
- Not covered by unit tests, check on a device: the listener reads `EXTRA_TEXT` before `EXTRA_BIG_TEXT`, so a code that
  is only in the big text is not seen; restore opens the app, not the original `contentIntent`.

- Home (be-0009): `RuleSettings.filterEnabled` + `RulesSource.setFilterEnabled` (off = classify and record the dataset, never act, no journal); `data/repo/DailyCounters` (DataStore, kept/removed/snoozed since local midnight) is updated by the pipeline. See `requests/0005-home.md`.
- Settings (be-0011): every repository shares the one `settings` DataStore, which matches keys by name only. A setting
  used by two classes gets one owner like `data/repo/RemoveThresholdPreference`; never declare its key twice.

## On-device model (be-0013)
- `data/model/`: `ModelRepository` (Frontend interface, `requests/0007-on-device-model.md`), `LocalModelRepository`
  (zip into `files/model-staging`, checked, renamed to `files/model`), `ClassifierSpec` (score formula),
  `TextEncoder` interface. Settings keys are `local_model_*` (`model_*` belongs to the server settings).
- `classify/OnDeviceClassifier` sits in the second slot of `CompositeClassifier`; `NoModelException` = rules decide.
  `OrtTextEncoder` is the only file that imports ONNX Runtime. `TextBuilder` mirrors `features.build_text`, checked
  by `server/tests/fixtures/build_text_cases.json`; `score_cases.json` checks the score formula on both sides.
- `server/notifilter_ml/mobile.py` is `export-mobile`: standard ONNX operators only, ids in (no
  onnxruntime-extensions anywhere). Its real-builder test needs the `mobile` extra (`onnx`); the system Python lacks it,
  so it runs only from a venv that has it.
- `classify/XlmRobertaTokenizer` must give the ids of Python `tokenizers`. `server/scripts/tokenizer_cases.py`
  writes the expected ids; rerun it after changing golden items or the shared build_text cases. The committed
  `tests/fixtures/tokenizer/tokenizer.json` has a 104-piece vocabulary and a real-size precompiled charsmap.
- Not verified: the real e5-small and its tokenizer (not downloaded; network is blocked for this role), and ONNX
  Runtime on a device. On import the phone checks golden ids exactly and embedding cosine (at least 0.98).
