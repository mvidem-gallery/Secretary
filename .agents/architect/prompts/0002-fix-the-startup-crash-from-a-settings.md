# Prompt 0002: Fix the startup crash from a settings type clash
Status: open
Branch: fix/settings-type-clash
Opened: 2026-12-07

## Original prompt
When I try to open the app, it crushes

## Plan
Logcat: ClassCastException Float -> Double in ServerSettingsRepository.observe. `remove_threshold` is a float key in RulesRepository and a double key in ServerSettings. Backend unifies the key, reads defensively for existing installs, checks all keys for clashes, adds a test.

## Summary
