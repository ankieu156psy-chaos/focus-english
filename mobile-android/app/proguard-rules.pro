# UniFFI & JNA keep rules
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class uniffi.core.** { *; }
-keep class com.thanhan.focusenglish.generated.** { *; }

# Kotlinx Serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.thanhan.focusenglish.**$$serializer { *; }
-keepclassmembers class com.thanhan.focusenglish.** { *** Companion; }
-keepclasseswithmembers class com.thanhan.focusenglish.** { kotlinx.serialization.KSerializer serializer(...); }
