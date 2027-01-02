# Keep WebView JavaScript Interface bridge & all @JavascriptInterface methods intact under R8
-keepattributes JavascriptInterface
-keepattributes *Annotation*

-keepclassmembers class ir.mobinamovie.app.MainActivity$MobinaBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Strip verbose & debug logs in Release builds
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
