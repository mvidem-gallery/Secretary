# Frontend

Writer: frontend only.

## Module map
- ui/labeling: swipe card labeling over LabelingSource. ui/dataset: stats, records, export (SAF + share via FileProvider).
- ui/settings: remove action, daily summary, retention via RulesSource + SettingsSource.
- ui/state/UiState.kt: DatasetBrowseSource (DAO-backed; delete/clear disabled until Backend, requests/0002).

## Decisions

## Notes for the next run
- Compose tests (androidTest) compile only; never run on a device.
- When Backend adds delete/clear, rebind DatasetBrowseSource and enable the buttons.
