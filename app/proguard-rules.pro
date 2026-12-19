# Add project specific ProGuard rules here.
# Keep OkHttp / Kotlin coroutines / SQLite models safe when minification is enabled.
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn androidx.work.**

-keepattributes Signature, InnerClasses, EnclosingMethod
-keepattributes *Annotation*

# App entry points, foreground & listener services, WorkManager worker, receivers
-keep class com.smsrelay.app.SmsRelayApplication { *; }
-keep class com.smsrelay.app.MainActivity { *; }
-keep class com.smsrelay.app.service.RelayForegroundService { *; }
-keep class com.smsrelay.app.service.SmsNotificationListenerService { *; }
-keep class com.smsrelay.app.service.ForwardWorker { *; }
-keep class com.smsrelay.app.receiver.** { *; }

# Keep model enums & data classes (enum names are serialized in SQLite / JSON config)
-keep class com.smsrelay.app.model.** { *; }
-keepclassmembers enum com.smsrelay.app.model.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Keep Room / WorkManager / Startup / ViewModel constructors under R8 full mode
-keep class * extends androidx.room.RoomDatabase {
    public <init>();
}
-keep class androidx.work.impl.WorkDatabase_Impl { *; }
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class * extends androidx.startup.Initializer {
    public <init>();
}
-keep class * extends androidx.lifecycle.ViewModel { *; }
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Keep org.json reflective / public API usage clean
-keep class org.json.** { *; }
