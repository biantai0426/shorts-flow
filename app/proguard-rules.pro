# NewPipeExtractor & Rhino JS engine rules
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-dontwarn org.mozilla.javascript.tools.**
-dontwarn org.jsoup.**
-dontwarn org.schabi.newpipe.extractor.**
-keep class org.schabi.newpipe.extractor.** { *; }

# Keep Media3 and OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
-keep class androidx.media3.** { *; }
