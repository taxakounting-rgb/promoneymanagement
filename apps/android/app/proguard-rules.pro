# kotlinx.serialization (Supabase models)
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers @kotlinx.serialization.Serializable class com.promoney.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.promoney.**$$serializer { *; }
# Ktor / OkHttp
-dontwarn org.slf4j.**
-dontwarn okhttp3.internal.platform.**

# rememberLoad keys its screen cache by the fetch lambda's class name; keep those classes distinct
# (no merging of lambda classes) so two screens never share a cache entry.
-keep,allowobfuscation class com.promoney.app.ui.** extends kotlin.coroutines.jvm.internal.SuspendLambda
