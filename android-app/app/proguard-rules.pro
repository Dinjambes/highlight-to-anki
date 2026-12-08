# Keep Kotlinx Serialization generated serializers
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.koboanki.sync.data.**$$serializer { *; }
-keepclassmembers class com.koboanki.sync.data.** {
    *** Companion;
}
-keepclasseswithmembers class com.koboanki.sync.data.** {
    kotlinx.serialization.KSerializer serializer(...);
}
