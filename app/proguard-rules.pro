# libtorrent4j: JNI/SWIG classes are looked up from native code.
-keep class org.libtorrent4j.** { *; }
-dontwarn org.libtorrent4j.**

# FFmpeg audio decoders are loaded by reflection from DefaultRenderersFactory.
-keep class androidx.media3.decoder.ffmpeg.** { *; }

# The app's own code is small; keep it whole (Room, reflection on SessionParams, crash traces).
-keep class io.github.aeradawn.riptide.** { *; }

-dontwarn javax.annotation.**
-dontwarn org.slf4j.**
