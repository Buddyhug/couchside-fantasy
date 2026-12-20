# R8 rules for the release build. Most libraries (OkHttp, Media3, Coil,
# kotlinx.serialization, coroutines) ship their own rules; these cover the rest.

# NextLib's FFmpeg decoders are called from native code, which looks classes,
# fields and methods up by name.
-keep class io.github.anilbeesetti.nextlib.** { *; }
-dontwarn io.github.anilbeesetti.nextlib.**

# Media3's extension decoders are found by reflection when present.
-keep class androidx.media3.decoder.** { *; }

# Keep line numbers in crash traces, under a neutral file name.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
