# Mobina Movie Release R8/ProGuard rules

# Strip verbose/debug/info logs from release bytecode
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

# Keep WebView JS bridge class & methods annotated with @JavascriptInterface
-keepclassmembers class ir.mobinamovie.app.MainActivity$MobinaAppBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface, *Annotation*

# Keep WebView clients safely under R8
-keep class * extends android.webkit.WebViewClient { *; }
-keep class * extends android.webkit.WebChromeClient { *; }
-keepattributes Signature, InnerClasses, EnclosingMethod
