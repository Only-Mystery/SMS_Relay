# Add project specific ProGuard rules here.
# Keep OkHttp / Kotlin coroutines / SQLite models safe when minification is enabled.
-dontwarn okhttp3.**
-dontwarn okio.**
-keepattributes Signature, InnerClasses, EnclosingMethod
-keepattributes *Annotation*
