# Keep AndroidManifest components and AccessibilityService intact under R8
-keep public class * extends android.accessibilityservice.AccessibilityService { *; }
-keep class com.example.MainActivity { *; }
-keep class com.example.accessibility.** { *; }
-dontwarn java.lang.invoke.StringConcatFactory
