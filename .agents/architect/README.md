# Architect: project view

Writer: Architect only.

## Product
(one paragraph, filled from the approved plan)

## Stack

## Folder structure

## Shared facts
- Build JDK: the machine's default JDK 27 breaks AGP 9.1 (`androidJdkImage`/jlink). Dispatch every worker with
  `JAVA_HOME` = Android Studio's bundled JBR 25 and `ANDROID_HOME` = `%LOCALAPPDATA%\Android\Sdk` (QUESTION-0002).

## Precedents
(ownership rulings and other decisions later prompts must follow)

## Human overrides
(human commits reconciled at session start)
- 633a283 (main): IntelliJ Kotlin skeleton (`src/Main.kt`, `.idea/`, `Secretary.iml`). No product decisions yet; untracked planning docs `01-android-app.md`, `02-training.md`, `03-server.md` sit in the root checkout.
- f92c59e (dev): Project marked public in `trio.yaml`; commits and merges are scanned for secrets and personal data.
- 0a40039, 3546473 (dev): `trio.yaml` test commands set to `.\gradlew.bat ...`; `ops_test` lowered to `.\gradlew.bat help` until the Android SDK is installed.
- 4d959f3 (dev): `.gitignore` covers secret and credential files.
- 9633485 (dev): `ops_test` raised to `.\gradlew.bat assembleDebug` (Android SDK now installed).
- 9d661f3 (dev): `git.remote` set to `origin`; releases go through a pull request from `dev` to `main`.
- 158209f (dev): Backend owns `server/**` (Python training package); its tests also run `python -m pytest server/tests -q`.
