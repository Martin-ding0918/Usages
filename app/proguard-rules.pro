# Kotlinx Serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.usages.app.core.model.**$$serializer { *; }
-keepclassmembers class com.usages.app.core.model.** {
    *** Companion;
}
-keepclasseswithmembers class com.usages.app.core.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.usages.app.core.backup.**$$serializer { *; }
-keepclassmembers class com.usages.app.core.backup.** {
    *** Companion;
}
-keepclasseswithmembers class com.usages.app.core.backup.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.usages.app.worker.**$$serializer { *; }
-keepclassmembers class com.usages.app.worker.** {
    *** Companion;
}
-keepclasseswithmembers class com.usages.app.worker.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# sing-box libbox JNI
-keep class io.nekohasekai.libbox.** { *; }
-keep interface io.nekohasekai.libbox.** { *; }
-dontwarn io.nekohasekai.libbox.**

# Room
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-dontwarn androidx.room.paging.**
