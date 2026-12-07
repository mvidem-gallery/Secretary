# Prompt 0002: Fix the startup crash from a settings type clash
Status: done
Branch: fix/settings-type-clash
Opened: 2026-12-07

## Original prompt
When I try to open the app, it crushes

## Plan
Logcat: ClassCastException Float -> Double in ServerSettingsRepository.observe. `remove_threshold` is a float key in RulesRepository and a double key in ServerSettings. Backend unifies the key, reads defensively for existing installs, checks all keys for clashes, adds a test.

## Summary
The app crashed on start with a ClassCastException: the rules and server settings stored the removal threshold under
one key as Float and Double. One owner now stores it as a Double and still reads an older Float. A new test covers
writing through one repository and reading through the other; no other key clashes. 248 unit tests pass.
