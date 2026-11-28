# ==============================================================================
# Hyperresearch Android — Production R8 / ProGuard Keep Rules
# ==============================================================================

# Preserve source line numbers and file names for readable crash stack traces
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Preserve Kotlin annotations, metadata, and generic signatures
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keep class kotlin.Metadata { *; }

# ------------------------------------------------------------------------------
# kotlinx.serialization (@Serializable, $serializer, Companion, KSerializer)
# ------------------------------------------------------------------------------
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.hyperresearch.android.**$$serializer { *; }
-keepclassmembers class com.hyperresearch.android.** {
    *** Companion;
}
-keepclasseswithmembers class com.hyperresearch.android.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1> {
    static <1>$Companion Companion;
}
-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1>$Companion {
    kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class **
-keep class <1>$$serializer { *; }

# Keep all MCP JSON-RPC models (McpModels.kt) and 16-step Pipeline DTOs (PipelineModels.kt)
-keep class com.hyperresearch.android.mcp.** { *; }
-keep class com.hyperresearch.android.engine.PipelineTier { *; }
-keep class com.hyperresearch.android.engine.PipelineTier$* { *; }
-keep class com.hyperresearch.android.engine.PipelineStep { *; }
-keep class com.hyperresearch.android.engine.PipelineStep$* { *; }
-keep class com.hyperresearch.android.engine.Modality { *; }
-keep class com.hyperresearch.android.engine.Modality$* { *; }
-keep class com.hyperresearch.android.engine.ResponseFormat { *; }
-keep class com.hyperresearch.android.engine.ResponseFormat$* { *; }
-keep class com.hyperresearch.android.engine.CitationStyle { *; }
-keep class com.hyperresearch.android.engine.CitationStyle$* { *; }
-keep class com.hyperresearch.android.engine.RegisterMode { *; }
-keep class com.hyperresearch.android.engine.RegisterMode$* { *; }
-keep class com.hyperresearch.android.engine.InferenceDepth { *; }
-keep class com.hyperresearch.android.engine.InferenceDepth$* { *; }
-keep class com.hyperresearch.android.engine.LocusFlavor { *; }
-keep class com.hyperresearch.android.engine.LocusFlavor$* { *; }
-keep class com.hyperresearch.android.engine.SourceTier { *; }
-keep class com.hyperresearch.android.engine.SourceTier$* { *; }
-keep class com.hyperresearch.android.engine.CiteVerdict { *; }
-keep class com.hyperresearch.android.engine.CiteVerdict$* { *; }
-keep class com.hyperresearch.android.engine.CriticFailureMode { *; }
-keep class com.hyperresearch.android.engine.CriticFailureMode$* { *; }
-keep class com.hyperresearch.android.engine.RunLevers { *; }
-keep class com.hyperresearch.android.engine.PromptDecomposition { *; }
-keep class com.hyperresearch.android.engine.ScoredLocus { *; }
-keep class com.hyperresearch.android.engine.CriticFinding { *; }
-keep class com.hyperresearch.android.engine.PatchHunk { *; }
-keep class com.hyperresearch.android.engine.CiteCheckFinding { *; }
-keep class com.hyperresearch.android.engine.ShipGateResult { *; }

# ------------------------------------------------------------------------------
# Ktor Server CIO, SSE, ContentNegotiation & CORS
# ------------------------------------------------------------------------------
-keep class io.ktor.** { *; }
-keep interface io.ktor.** { *; }
-keepclassmembers class io.ktor.** { *; }
-keep class kotlinx.coroutines.** { *; }
-keep class kotlinx.atomicfu.** { *; }
-keep class kotlinx.io.** { *; }
-dontwarn io.ktor.**
-dontwarn kotlinx.atomicfu.**
-dontwarn kotlinx.io.**
-dontwarn org.slf4j.**
-dontwarn java.lang.management.**

# ------------------------------------------------------------------------------
# Room Database, Entities & DAOs
# ------------------------------------------------------------------------------
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class com.hyperresearch.android.data.local.** { *; }
-keep @androidx.room.Dao interface com.hyperresearch.android.data.local.** { *; }
-keep class com.hyperresearch.android.data.local.**_Impl { *; }
-keep class androidx.room.** { *; }
-dontwarn androidx.room.**

# ------------------------------------------------------------------------------
# androidx.security.crypto (EncryptedSharedPreferences / MasterKey / Google Tink)
# ------------------------------------------------------------------------------
-keep class androidx.security.crypto.** { *; }
-keep class com.google.crypto.tink.** { *; }
-keep class com.google.crypto.tink.proto.** { *; }
-keep class com.google.crypto.tink.shaded.protobuf.** { *; }
-keepclassmembers class * extends com.google.crypto.tink.shaded.protobuf.GeneratedMessageLite {
    <fields>;
    <methods>;
}
-dontwarn com.google.crypto.tink.**
-dontwarn com.google.errorprone.annotations.**

# ------------------------------------------------------------------------------
# PdfBox-Android & Jsoup
# ------------------------------------------------------------------------------
-keep class com.tom_roush.pdfbox.** { *; }
-keep class com.tom_roush.fontbox.** { *; }
-keep class org.jsoup.** { *; }
-dontwarn com.tom_roush.pdfbox.**
-dontwarn com.tom_roush.fontbox.**
-dontwarn org.bouncycastle.**
-dontwarn org.jsoup.**
-dontwarn java.awt.**
-dontwarn javax.imageio.**
-dontwarn javax.swing.**

# ------------------------------------------------------------------------------
# OkHttp, Okio, Coroutines ServiceLoader & AndroidX Lifecycle
# ------------------------------------------------------------------------------
-keep class okhttp3.** { *; }
-keep interface okhttp3.** { *; }
-keep class okio.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn org.codehaus.mojo.animal_sniffer.IgnoreJRERequirement
-keepclassmembers class kotlinx.coroutines.android.AndroidDispatcherFactory { *; }
-keepclassmembers class kotlinx.coroutines.android.AndroidExceptionPreHandler { *; }
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembers class * extends androidx.lifecycle.ViewModel {
    <init>(...);
}
-keepclassmembers class * extends androidx.lifecycle.AndroidViewModel {
    <init>(android.app.Application, ...);
}
