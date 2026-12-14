# Keep WebView JavaScript interfaces and AndroidX Webkit classes
-keepattributes *Annotation*
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class id.my.indof1.app.** { *; }
