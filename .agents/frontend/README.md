# Frontend

Writer: frontend only.

## Module map
- ui/labeling: swipe card labeling over LabelingSource. ui/dataset: stats, records, export (SAF + share via FileProvider).
- ui/settings: remove action, daily summary, retention via RulesSource + SettingsSource.
- ui/state/UiState.kt: DatasetBrowseSource (DAO-backed; delete/clear via Backend's DatasetAdmin).
- ui/settings: DebugScreen (debug only), DeviceHint card, ServerBlock (+ServerViewModel over ServerSettingsSource/ServerRepository; debug fake toggle only when BuildConfig.DEBUG), AiSeesScreen ("Що бачить ШІ"). Home mode card and dataset sync block read ServerSettings.

- ui/model: ModelSettingsScreen (Settings > Модель), ModelUiState, ModelController / RepositoryModelController over Backend's ModelRepository (singleton; import and delete run in its own scope). Home model card reads the same controller. `threshold` is p(important) (0.02..0.30): removed when p <= threshold.
- ui/common/FeatureFlags.kt `SHOW_SERVER_UI = false`: server settings, sync block and Home mode card are kept but not shown.
- ui/state `DATASET_TARGET` aliases `AppSettingsRepository.DATASET_TARGET` (1000).
- The debug fake-model switch is behind `SHOW_SERVER_UI` too.

## Decisions
- Home «Лишено» shows `DayCounts.kept` (spec 8.2 lists it beside «Прибрано» and «Відкладено»); see corrections C-0001.

## Notes for the next run
- androidTest runs with `connectedDebugAndroidTest` on the local AVD (boot it `-read-only -no-window -no-snapshot`; a snapshot boot can leave adb "unauthorized"). All 63 passed on 2026-12-14 before the model wiring. Tests added or changed by fe-0011 (ModelControllerTest among them) compile but have not run: the machine ran out of memory. Build with `--no-parallel --max-workers=2` and a 2g heap.
- EmojiCompat's startup initializer is removed in the manifest (spec 15: no startup network request); do not add it back.
- Rules screen asks `ProtectedNotifications.guard` which packages are never removed; do not copy its lists into ui/.
- Not yet checked on a device (fe-0009): RulesScreenTest, emoji rendering, and that a restored notification opens its app and shows the app name.
- Cleartext http is allowed only under ts.net (QUESTION-0003): res/xml/network_security_config.xml and ui/settings/ServerUrlHint.kt must stay in step.
