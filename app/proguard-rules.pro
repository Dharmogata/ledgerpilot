# kotlinx.serialization: keep generated serializers for @Serializable DTOs.
-keepattributes *Annotation*, InnerClasses
-keepclassmembers @kotlinx.serialization.Serializable class ** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class io.github.dharmogata.ledgerpilot.**$$serializer { *; }

# Retrofit service interfaces are used through reflection.
-keep,allowobfuscation interface io.github.dharmogata.ledgerpilot.data.remote.LedgerApi
-keepattributes Signature, Exceptions
-dontwarn org.tensorflow.lite.**
