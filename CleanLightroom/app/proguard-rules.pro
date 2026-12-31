# StudioRAW (CleanLightroom) Release R8 / ProGuard Rules

# Keep annotations, generic signatures, and Kotlin metadata
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod
-keep class kotlin.Metadata { *; }

# Kotlinx Serialization
-keepattributes RuntimeVisibleAnnotations, AnnotationDefault
-dontwarn kotlinx.serialization.json.**
-keep,includedescriptorclasses class com.cleanlr.**$$serializer { *; }
-keepclassmembers class com.cleanlr.** {
    *** Companion;
}
-keepclasseswithmembers class com.cleanlr.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers class * {
    @kotlinx.serialization.Serializable *;
}
-keep class com.cleanlr.model.** { *; }
-keep class com.cleanlr.preset.** { *; }
-keep class com.cleanlr.profile.** { *; }
-keep class com.cleanlr.storage.** { *; }
-keep class com.cleanlr.version.** { *; }

# ONNX Runtime Android (JNI native bindings — must not be stripped or renamed)
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**

# Media3 (ExoPlayer / Transformer / GLSL Effects)
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**

# WorkManager Workers
-keep class com.cleanlr.export.** extends androidx.work.ListenableWorker { *; }
-keep class * extends androidx.work.Worker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class * extends androidx.work.CoroutineWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Kotlin Coroutines
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-dontwarn kotlinx.coroutines.**

# Google Play Services Identity / AuthorizationClient (Optional Google Drive OAuth)
-keep class com.google.android.gms.auth.api.identity.** { *; }
-keep class com.google.android.gms.common.api.Scope { *; }
-dontwarn com.google.android.gms.auth.**

# Phase 5 Export Config & Engine Keep Rules
-keep class com.cleanlr.export.ExportConfig { *; }
-keep class com.cleanlr.export.ExportFormat { *; }
-keep class com.cleanlr.export.ExportBorderStyle { *; }
-keep class com.cleanlr.engine.** { *; }

# Native 16-bit C++ RAW Demosaic JNI Bridge (must not be obfuscated or stripped by R8)
-keep class com.cleanlr.raw.NativeRawDemosaic { *; }
-keepclasseswithmembernames,includedescriptorclasses class com.cleanlr.raw.NativeRawDemosaic {
    native <methods>;
}
