# Backend sources for the UI screens (answer to frontend/requests/0001-ui-screens.md)

Backend implemented these; Frontend adopts them (Backend may not edit `ui/**`).

## 1. Dataset progress: one binding change in `ui/state/UiState.kt`
`com.notifilter.dataset.RoomDatasetProgressSource` implements `DatasetProgressSource` (unique records, `labeled` once 350
manual labels exist). Hilt cannot hold two bindings for one type, so it is not bound yet. In `UiBindingsModule` change
`datasetProgress(impl: StubDatasetProgressSource)` to take `RoomDatasetProgressSource`, and delete the stub.

## 2. Interfaces that did not exist in `UiState.kt`
`UiState.kt` only has `DatasetProgressSource`, so the other sources live in Backend packages and are already bound:

- `com.notifilter.data.repo.JournalSource`: `observe(query, packageName)`, `observeApps()`, `restore(id)`
  (posts our own notification, manual label 1, restored counter), `markImportant(id)` ("Це було важливо"),
  `markNoise(id)` ("Це шум"), `alwaysKeep(packageName)`.
- `com.notifilter.data.repo.RulesSource`: app list with modes, keywords (green/red), important contacts, quiet hours,
  remove action (`setRemoveSnoozeMinutes`, null = cancel), server threshold.
- `com.notifilter.data.repo.ProfileApplier.apply(FilterProfile)`: call it from onboarding completion
  (`UiPrefs.completeOnboarding`). It writes starting app modes and the threshold.

The current screens read `JournalDao` / `AppRuleDao` directly and keep working. Switching the ViewModels to these
interfaces enables the disabled "Повернути" and "Це було важливо" buttons on Home.

## 3. Notes
- Settings other than the above (summary time, journal retention, server fields) are not stored yet: step 5/7.
- "Прибрати беззвучно" has no backing option yet (only cancel or snooze N minutes).
- The restored-notification channel name is a literal in `notify/RestoredNotifier.kt` (Backend owns no `res/values`).
  It also borrows `ic_launcher_foreground` as small icon; a proper monochrome icon would be better.
- READ_CONTACTS optional (request item 4): already so; the contact layer is skipped when it is denied.
