# QUESTION-0002: Give Gradle a JDK 17 or 21
Status: open
From: frontend (.agents/frontend/questions/draft-build-jdk.md on feat/app-shell)
Prompt: 0001

The only JDK on PATH is 27; AGP 9.1's `:app:androidJdkImage` (jlink) fails on it. Workers cannot name paths
outside the project, so the human points Gradle at a JDK 17/21, e.g. Android Studio's bundled JBR, in the
user-level `%USERPROFILE%\.gradle\gradle.properties` (not in the repo):
`org.gradle.java.home=C:\\Program Files\\Android\\Android Studio\\jbr`

Human (2026-12-06): use JDK 21. Path still needed in the user-level gradle.properties.

Under each answer:
- Done: frontend re-runs the build and lands the app shell; backend's pipeline builds the same way.
- Prefer another JDK: same line with that path.
