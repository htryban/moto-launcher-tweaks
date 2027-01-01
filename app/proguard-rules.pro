-keep class com.trydent.launchertweaks.** { *; }
-dontwarn io.github.libxposed.**
# ML Kit's native code reads Java fields and classes by name.
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_text** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_common.** { *; }
