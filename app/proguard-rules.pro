# Preserve Android WebView JavaScript bridge entry points.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.personal.aivideostudio.MainActivity$SaveBridge { *; }
-keep class com.personal.aivideostudio.MainActivity$NativeMediaBridge { *; }

# Keep Media3 Transformer callback and reflective media implementation types safe.
-keep class androidx.media3.transformer.** { *; }
-keep interface androidx.media3.transformer.** { *; }

# ML Kit uses generated / reflective implementation details.
-keep class com.google.mlkit.** { *; }
-dontwarn com.google.mlkit.**
