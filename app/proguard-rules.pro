# Keep kotlinx.serialization classes
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.SerializationKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class app.flacora.android.**$$serializer { *; }
-keepclassmembers class app.flacora.android.** {
    *** Companion;
}
-keepclasseswithmembers class app.flacora.android.** {
    kotlinx.serialization.KSerializer serializer(...);
}
