# Alexa TV Controller ProGuard / R8 rules
-keepattributes Signature,InnerClasses,EnclosingMethod
-keepattributes RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations

# Servicios y BroadcastReceiver instanciados por Android / WorkManager
-keep class com.alexatv.controller.AlexaTvApplication { *; }
-keep class com.alexatv.controller.services.ControllerForegroundService { *; }
-keep class com.alexatv.controller.services.TvAccessibilityService { *; }
-keep class com.alexatv.controller.services.TvMediaNotificationListenerService { *; }
-keep class com.alexatv.controller.services.UpdateCheckWorker { *; }
-keep class com.alexatv.controller.receivers.BootReceiver { *; }
-keep class com.alexatv.controller.model.** { *; }

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Google Tink (androidx.security:security-crypto) anotaciones compile-only
-dontwarn com.google.errorprone.annotations.CanIgnoreReturnValue
-dontwarn com.google.errorprone.annotations.CheckReturnValue
-dontwarn com.google.errorprone.annotations.Immutable
-dontwarn com.google.errorprone.annotations.RestrictedApi
