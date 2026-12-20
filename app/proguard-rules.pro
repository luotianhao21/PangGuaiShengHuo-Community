# ---------------------------------------------------------------------------
# PangGuaiShengHuo-Community release rules
# ---------------------------------------------------------------------------

# kotlinx.serialization: keep generated serializers for models used on the wire.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class io.github.luotianhao21.pangguai.community.data.remote.dto.**$$serializer { *; }
-keepclassmembers class io.github.luotianhao21.pangguai.community.data.remote.dto.** {
    *** Companion;
}
-keepclasseswithmembers class io.github.luotianhao21.pangguai.community.data.remote.dto.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Room generated implementations.
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-dontwarn androidx.room.paging.**

# OkHttp / Okio optional platform pieces.
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Keep line numbers so crash reports stay useful.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
