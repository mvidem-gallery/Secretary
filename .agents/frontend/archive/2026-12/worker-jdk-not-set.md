# This frontend run was started on JDK 27, so the build cannot run

Status: closed

Closed by run 2026-12-07T09-17-25-frontend-e4be: `assembleDebug lint compileDebugAndroidTestKotlin` passed,
although `JAVA_HOME` in the shell still pointed to JDK 27. The cause of the change was not checked.

Run 2026-12-07T09-14-00-frontend-84ae has `JAVA_HOME` set to JDK 27. `assembleDebug lint
compileDebugAndroidTestKotlin` fails at `:app:androidJdkImage` (`jlink`) before any Kotlin is compiled.
The Architect README says to dispatch every worker with `JAVA_HOME` = Android Studio's bundled JBR
(QUESTION-0002). The shell guard refuses a command that names that folder, so the worker cannot set it.

Needed from Architect or the human: dispatch Frontend again with `JAVA_HOME` set to the bundled JBR, or set
`org.gradle.java.home` in the user-level Gradle properties so that it no longer depends on the dispatch.

Under either answer: the next run builds, lints and compiles the tests on `feat/home-switch`, fixes any
errors, marks fe-0007 merged and lands it.
