# Keep Jsoup & OkHttp classes
-dontwarn org.jsoup.**
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**

# Keep WebView JavascriptInterface methods so R8 never strips FetchBridge callbacks
-keepattributes JavascriptInterface,Signature,InnerClasses,EnclosingMethod
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.javlib.forum.data.network.WebViewHttpEngine$FetchBridge {
    *;
}

# Strip verbose debug logs in release builds
-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int v(...);
}
