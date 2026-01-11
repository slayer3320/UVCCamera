# UVC Recorder ProGuard Rules

-keep class com.serenegiant.uvcrecorder.** { *; }
-keep class com.serenegiant.encoder.** { *; }

# Keep Unity callback methods
-keepclassmembers class com.serenegiant.uvcrecorder.UVCRecorderBridge {
    public static *;
}
