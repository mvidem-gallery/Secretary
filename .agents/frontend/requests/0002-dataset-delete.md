# Backend behaviour the dataset screens need (fe-0004)

Spec 8.5 asks for "delete a record" and "Очистити датасет". Nothing in the dataset package does that yet
(`DatasetDao` has no DELETE). Frontend added `DatasetBrowseSource` in `ui/state/UiState.kt` with a DAO-backed
implementation: list and relabel work, delete and clear return false and `canDelete = false`, so the buttons are
disabled with a hint.

Please provide (and rebind `DatasetBrowseSource`, or tell Frontend the interface to inject):
1. `delete(id: String): Boolean` removes one dataset row.
2. `clear(): Boolean` removes all dataset rows and resets `milestone350Notified`, the labeling target and the
   session queue (skipped, undo stack).
