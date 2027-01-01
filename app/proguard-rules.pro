# VLC's native code calls these by name.
-keep class org.videolan.libvlc.** { *; }# The YouTube player's page calls these by name.
-keepclassmembers class app.tandem.player.playback.** { @android.webkit.JavascriptInterface <methods>; }

# Google Cast makes this from its name in the manifest.
-keep class app.tandem.player.cast.CastOptionsProvider { *; }
