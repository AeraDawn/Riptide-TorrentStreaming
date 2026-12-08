# libtorrent4j: JNI/SWIG classes are looked up from native code.
-keep class org.libtorrent4j.** { *; }
-dontwarn org.libtorrent4j.**

# FFmpeg audio decoders are loaded by reflection from DefaultRenderersFactory.
-keep class androidx.media3.decoder.ffmpeg.** { *; }

# The app's own code is small; keep it whole (Room, reflection on SessionParams, crash traces).
-keep class io.github.aeradawn.riptide.** { *; }

-dontwarn javax.annotation.**
-dontwarn org.slf4j.**

# SnakeYAML (site definitions) refers to java.beans, which Android doesn't have; it isn't used.
-dontwarn java.beans.**
-keep class org.yaml.snakeyaml.** { *; }
-dontwarn org.jspecify.annotations.**

# libass-android (styled ASS subtitles): its Kotlin classes are called from native code.
-keep class io.github.peerless2012.ass.** { *; }
-dontwarn io.github.peerless2012.ass.**

# Subtitle edge thickness (ui/SubtitleStyle.kt) sets these Media3 fields by name.
-keepclassmembers class androidx.media3.ui.SubtitleView { android.view.View innerSubtitleView; }
-keepclassmembers class androidx.media3.ui.CanvasSubtitleOutput { java.util.List painters; }
-keep class androidx.media3.ui.SubtitlePainter { <init>(android.content.Context); float outlineWidth; float shadowRadius; float shadowOffset; }
