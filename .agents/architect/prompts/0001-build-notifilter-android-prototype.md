# Prompt 0001: Build the NotiFilter Android prototype
Status: done
Branch: feat/notifilter-android-prototype
Opened: 2026-12-06

## Original prompt
existing .md files have to be gitignored. Now, read the 01 file, and implement the idea inside it

## Plan
See `notes/plan.md`, steps 1-8. Human approved the plan and the removal of `Secretary.iml`, `src/Main.kt`
and non-code-style `.idea/` files (2026-12-06).

## Summary
NotiFilter Android prototype (spec 01, steps 1-8): a Compose/Hilt/Room app whose notification listener filters
promotions by rules, keywords, app modes and quiet hours, and never removes calls, codes or messengers. Removed
notifications go to a journal with a reason and can be restored. An anonymized, deduplicated dataset with weak labels
triggers a notification at 350 records that opens a resumable labeling screen; the result exports as JSONL in the
shared contract. The server client is written but off by default (fake model in debug), keeps its token encrypted
and allows plain http only for Tailscale MagicDNS hosts. Debug tools included. The release build is minified,
debug-signed and makes no network request until a server is configured. 244 unit tests, assembleDebug,
assembleRelease and lint pass. Not yet verified on a device.
