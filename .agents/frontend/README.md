# Frontend

Writer: frontend only.

## Module map
- ui/labeling: swipe card labeling over LabelingSource. ui/dataset: stats, records, export (SAF + share via FileProvider).
- ui/settings: remove action, daily summary, retention via RulesSource + SettingsSource.
- ui/state/UiState.kt: DatasetBrowseSource (DAO-backed; delete/clear via Backend's DatasetAdmin).
- ui/settings: DebugScreen (debug only), DeviceHint card, ServerBlock (+ServerViewModel over ServerSettingsSource/ServerRepository; debug fake toggle only when BuildConfig.DEBUG), AiSeesScreen ("Що бачить ШІ"). Home mode card and dataset sync block read ServerSettings.

## Decisions
- Home «Лишено» shows `DayCounts.kept` (spec 8.2 lists it beside «Прибрано» and «Відкладено»); see corrections C-0001.

## Notes for the next run
- fe-0007 (feat/home-switch) is committed but never built or linted. With a working JAVA_HOME (questions/draft-worker-jdk-not-set.md): run `assembleDebug lint compileDebugAndroidTestKotlin`, set it merged, land.
- Compose tests (androidTest) compile only; never run on a device.
- Open question: cleartext http:// for local servers (questions/draft-cleartext-http.md); manifest untouched.
