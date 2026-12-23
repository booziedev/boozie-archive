# JNA and the UniFFI-generated bindings are reached by reflection and from
# native code; R8 can't see those uses, so keep them whole.
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class dev.boozie.core.** { *; }
-dontwarn java.awt.**
-dontwarn com.sun.jna.**

# Our serializable models (kotlinx.serialization ships its own rules for the
# generated serializers; this keeps the companions they hang off).
-keepclassmembers @kotlinx.serialization.Serializable class dev.boozie.archive.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class dev.boozie.archive.**$$serializer { *; }
