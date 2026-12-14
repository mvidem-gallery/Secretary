# For Frontend: on-device model and target 1000

## Model screen (Settings > Модель)
Inject `data/model/ModelRepository` (bound in `di/DataModule.kt`):

- `status: Flow<ModelStatus>`: `ModelStatus.None`, or `Installed(info, useModel, threshold)`.
  `info`: `version`, `trainedAt` (ISO-8601 UTC), `recallImportant`, `precisionNoise`, `noiseRemovedShare`
  (nullable), `modelThreshold`. Home "Модель активна" = `Installed && useModel`.
- `suspend importModel(uri): ImportResult`: `Imported(info)` or `Failed(error)`. Takes a few seconds (show progress);
  pick the file with `ACTION_OPEN_DOCUMENT`, type `application/zip`. Errors: `UNREADABLE` (not a readable zip),
  `INCOMPLETE` (files missing), `UNSUPPORTED` (another model format), `ENCODER_FAILED` (does not run on this phone),
  `MISMATCH` (the phone computes something else than the laptop), `STORAGE` (no space). The old model stays.
- `suspend deleteModel(): Boolean`, `suspend setUseModel(Boolean)` (default on).
- `suspend setThreshold(Double?)`: a `p_important` value, `ModelRepository.MIN_THRESHOLD` (0.02) to
  `MAX_THRESHOLD` (0.30); removed when `p <= threshold`, so higher removes more. `null` = the model's. An import
  resets it. This is not the server's `removeThreshold` (0.70-0.95).

## Server settings
The classifier no longer uses the server or the fake model: the "use fake model" debug switch and `serverEnabled`
change no decisions. Hide them and label sync (prompt plan); `home` should stop reading `serverEnabled` for "AI on".

## Target 1000
- `ui/state/UiState.kt`: `DATASET_TARGET` is still 350; set it to 1000 or use
  `data/repo/AppSettingsRepository.DATASET_TARGET`. Screen strings and instrumented tests that say 350 too.
- `DebugTools.setCounterTo349()` is now `setCounterBelowTarget()` (999). The old name still works; after the debug
  screen uses the new one, Backend removes it.
- The labeling "Done" screen should explain the laptop step: export the JSONL, train, `export-mobile`, import the zip.
