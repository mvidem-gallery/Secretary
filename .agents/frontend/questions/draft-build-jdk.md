# Build fails on JDK 27: Gradle needs JDK 17-21

Status: open

The only JDK on PATH/JAVA_HOME is JDK 27. `assembleDebug` fails at `:app:androidJdkImage`
(`JdkImageTransform` runs `jlink`, which reports "cannot find the build signature in the java.base",
a JDK 27 vs AGP 9.1 incompatibility). The wrapper note in `libs.versions.toml` says Gradle runs on
JDK 17..27, but the Android JDK-image transform does not work on 27.

The Frontend guard blocks naming a path outside the worktree, so I could not point `JAVA_HOME` at the
JBR bundled with Android Studio (which exists on this machine).

Needed from a human or architect-ops: a JDK 17 or 21 for Gradle (for example
`org.gradle.java.home` in a git-ignored user-level `gradle.properties`, or setting `JAVA_HOME` in the
worker environment), or a toolchain/compile fix in ops-owned build files.

Under each answer: once the build runs, I run `assembleDebug`, `testDebugUnitTest` and
`compileDebugAndroidTestKotlin`, fix any compile errors in the app shell, and land.

Note: `app/src/test/**` is owned by Backend in `trio.yaml`, so the nav-host test is a Compose test under
`app/src/androidTest/**` (Frontend-owned). It is not run by `testDebugUnitTest`; the brief asked for a
test under `src/test`, which I cannot write. Architect may want to rule on that.
