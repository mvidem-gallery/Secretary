# Backend

Writer: backend only.

## Module map
- `service/NotiFilterListenerService`: thin; extracts the notification, calls `FilterPipeline`, rebinds on disconnect.
- `pipeline/FilterPipeline`: pre-filter, anonymize, classify, journal, act. Takes a `NotificationActuator` so tests need no Android.
- `classify/`: `RuleClassifier` (spec 5.2 order), `HeuristicScorer` (5.3), `KeywordMatcher`, `CompositeClassifier`
  (rules only until step 7), `RuleSettingsSource` (default impl: keywords from `res/raw/default_keywords.json` + `app_rules`).
- `data/`: Room DB v1 with `journal`, `app_rules`, `app_stats`. Dataset table arrives in step 4 (needs a migration to v2).
- `anonymize/`: `Anonymizer` interface; `LayeredAnonymizer` (regex layer, contact names via `ContactNameSource`, sensitive-app list from `res/raw/sensitive_apps.json`). Contact layer is skipped when READ_CONTACTS is not granted.
- `di/DataModule.kt`: Hilt modules (database, DAOs, clock, classifier, bindings).

## Decisions
- `Decision` gained `snoozeMs` (quiet hours need a duration); `NotificationInput` gained ongoing/foreground/group-summary flags so the pre-filter is pure.
- The journal row is written before the notification is cancelled, so a DB failure can never lose a notification.
- `app_stats.windowCount` is a tumbling 24 h window, not a rolling one.
- Settings other than app modes (quiet hours, remove action, important contacts) have defaults only; step 5 supplies a DataStore-backed `RuleSettingsSource`.

## Notes for the next run
- Build and tests now run (assembleDebug, testDebugUnitTest, lint pass).
- Step 4 must update `app_stats` clicked/swiped/restored from `onNotificationRemoved` (not wired yet).
