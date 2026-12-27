# Keep AndroidManifest components and AccessibilityService intact under R8
-keep class com.example.MainActivity { *; }
-keep class com.example.accessibility.ForceStopAccessibilityService { *; }
-dontwarn java.lang.invoke.StringConcatFactory
