# kotlinx.serialization — keep generated serializers for the sync payload DTOs.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class org.rolf.field.** {
    *** Companion;
}
-keepclasseswithmembers class org.rolf.field.** {
    kotlinx.serialization.KSerializer serializer(...);
}
