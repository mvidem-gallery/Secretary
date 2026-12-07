# Rules for the minified release build. Hilt, Room, WorkManager, Retrofit and OkHttp are expected to bring
# their own consumer rules, so only app-specific keeps are listed here.

# kotlinx.serialization: keep generated serializers of the shared-contract DTOs.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class com.notifilter.** {
    *** Companion;
}
-keepclasseswithmembers class com.notifilter.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Retrofit service interfaces
-keepattributes Signature, Exceptions
-keep,allowobfuscation interface com.notifilter.data.remote.**
