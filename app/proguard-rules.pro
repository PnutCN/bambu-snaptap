# Bambu SnapTap R8 / ProGuard Rules

# Keep kotlinx.serialization serializers & @Serializable data models
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

-keep class com.bambusnaptap.data.DumpEntrySerializer { *; }
-keep,includedescriptorclasses class com.bambusnaptap.data.**$$serializer { *; }
-keepclassmembers class com.bambusnaptap.data.** {
    *** Companion;
}
-keepclasseswithmembers class com.bambusnaptap.data.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep Room database generated implementations, constructors & entities
-keep class * extends androidx.room.RoomDatabase {
    <init>();
}
-keep @androidx.room.Entity class *
-dontwarn androidx.room.paging.**

# Keep ML Kit bundled Chinese OCR native & JNI entrypoints
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.libraries.vision.** { *; }
-dontwarn com.google.android.gms.**
-dontwarn com.google.firebase.**
-dontwarn org.slf4j.**
