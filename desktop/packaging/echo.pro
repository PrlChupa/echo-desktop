# What ProGuard must not leave out of the installer's build: code reached by name, not by a call.
# After adding a library, start the release build and play something:
#   gradlew :desktop:createReleaseDistributable

# Echo itself (JNA interfaces and structures, the entry point).
-keep class dev.echo.** { *; }

# JNA finds functions by their Java names; its own native part calls back into its classes.
-keep class com.sun.jna.** { *; }
-keep class * extends com.sun.jna.Structure { *; }
-keep interface * extends com.sun.jna.Library { *; }
-keep interface * extends com.sun.jna.Callback { *; }

# libVLC's bindings are JNA too; discovery is a service.
-keep class uk.co.caprica.vlcj.** { *; }

# The JavaScript engine that solves YouTube's puzzles builds its objects by reflection.
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.** { *; }

# YouTube's answers: Protocol Buffers "lite" messages read their fields by name.
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite { *; }
-keep class org.schabi.newpipe.extractor.** { *; }

# Found through META-INF/services.
-keep class * implements coil3.util.FetcherServiceLoaderTarget { *; }
-keep class * implements coil3.util.DecoderServiceLoaderTarget { *; }
-keep class * implements kotlinx.coroutines.internal.MainDispatcherFactory { *; }
-keep class okhttp3.internal.platform.** { *; }
-keep class okhttp3.internal.publicsuffix.** { *; }

-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*,SourceFile,LineNumberTable

# Optional parts of the libraries that Echo doesn't have and doesn't use.
-dontwarn **
-dontnote **
