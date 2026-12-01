# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-keepclassmembers class app.senfo.** { *** Companion; }
-keepclasseswithmembers class app.senfo.** { kotlinx.serialization.KSerializer serializer(...); }
-keep class app.senfo.harness.HarnessPack { *; }
# QuickJS native bridge
-keep class com.dokar.quickjs.** { *; }
# OkHttp
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
# Game WebView bridge
-keepclassmembers class app.senfo.android.GameBridge { @android.webkit.JavascriptInterface <methods>; }
# Anthropic SDK pulls in OpenTelemetry, which references AutoValue annotations that are compile-time only.
-dontwarn com.google.auto.value.**
# The SDK parses JSON through Jackson's Kotlin module, which reads Kotlin metadata at run time.
-keep class kotlin.Metadata { *; }
-keepattributes RuntimeVisibleAnnotations, Signature, EnclosingMethod
