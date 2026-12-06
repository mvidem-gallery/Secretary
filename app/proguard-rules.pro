# Release minification is off for the prototype. Rules below are ready for when it is enabled.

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
