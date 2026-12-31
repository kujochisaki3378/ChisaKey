# ChisaKey Release R8 / ProGuard Rules

# Preserve Android entry points (Application, Activity, IME Service, Accessibility Service)
-keep public class com.padkeyext.PadKeyExtApp { *; }
-keep public class com.padkeyext.ui.MainActivity { *; }
-keep public class com.padkeyext.ime.PadKeyImeService { *; }
-keep public class com.padkeyext.service.KeyInterceptAccessibilityService { *; }

# Preserve Room database, entities, and DAOs
-keep class com.padkeyext.data.db.** { *; }
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-dontwarn androidx.room.paging.**

# Preserve Compose & Kotlin Coroutines runtime essentials
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keepclassmembers class * {
    @androidx.annotation.Keep <fields>;
    @androidx.annotation.Keep <methods>;
}

# Preserve enums used in preferences and UI
-keepclassmembers enum com.padkeyext.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Keep clean stack traces with source file and line numbers for crash diagnosis
-keepattributes SourceFile,LineNumberTable

# OkHttp / Okio (used by WebDAV cloud sync)
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
