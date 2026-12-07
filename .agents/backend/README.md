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

## Notes for the next run
- Step 7: LabelSyncWorker, ModelStatusWorker, RemoteClassifier. `DatasetRecord.synced` and `DatasetDao.getAll` are the starting points.
