-keepclassmembers class com.semiconductortycoon.launcher.** {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class org.bouncycastle.** { *; }
-dontwarn org.bouncycastle.**
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn kotlinx.**
