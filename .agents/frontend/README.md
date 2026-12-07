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
- androidTest runs with `connectedDebugAndroidTest` on the local AVD (boot it `-read-only -no-window`). Known failure: DebugScreenTest.settingsShowsDeviceHintAndDebugEntry (device hint is below the fold; the test does not scroll).
- EmojiCompat's startup initializer is removed in the manifest (spec 15: no startup network request); do not add it back.
- Rules screen asks `ProtectedNotifications.guard` which packages are never removed; do not copy its lists into ui/.
- Not yet checked on a device (fe-0009): RulesScreenTest, emoji rendering, and that a restored notification opens its app and shows the app name.
- Cleartext http is allowed only under ts.net (QUESTION-0003): res/xml/network_security_config.xml and ui/settings/ServerUrlHint.kt must stay in step.
