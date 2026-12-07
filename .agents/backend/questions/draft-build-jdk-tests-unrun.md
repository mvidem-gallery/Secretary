# Backend unit tests could not be run: Gradle build fails on JDK 27

Status: resolved (the build runs with JAVA_HOME at Android Studio's JBR; `assembleDebug testDebugUnitTest lint` pass)

Same root cause as `.agents/frontend/questions/draft-build-jdk.md`. The only JDK is 27, and AGP 9.1's
`JdkImageTransform` (`jlink`) fails in `:app:compileDebugJavaWithJavac`, so `testDebugUnitTest` and
`assembleDebug` cannot finish. The Hilt aggregation task fails for the same reason.

What did work: `compileDebugKotlin` (including KSP for Room and Hilt) passed for all backend sources, and the
Room schema `app/schemas/com.notifilter.data.NotiFilterDatabase/1.json` was generated. The unit tests
(`RuleClassifierTest`, `CompositeClassifierTest`, `FilterPipelineTest`) were written but never executed.

Needed: a JDK 17 or 21 for Gradle (`org.gradle.java.home` or `JAVA_HOME` in the worker environment).

Under each answer: once the build runs I run `testDebugUnitTest` and `assembleDebug`, fix failures in my code, and land.
