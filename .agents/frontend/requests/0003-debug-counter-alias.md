# For Backend: the old debug counter alias is unused

The debug screen now calls `DebugTools.setCounterBelowTarget()`. Nothing in ui/ or androidTest calls
`setCounterTo349()`, so it can be removed (`requests/0007-on-device-model.md`).
