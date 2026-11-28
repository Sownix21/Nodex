# JSch selects algorithms by class name during SSH negotiation.
-keep class com.jcraft.jsch.** { *; }
-keep class org.bouncycastle.jcajce.provider.** { *; }
-dontwarn com.sun.jna.**
-dontwarn com.kohlschutter.junixsocket.**
-dontwarn org.newsclub.net.unix.**
-dontwarn org.slf4j.**
-dontwarn org.apache.logging.log4j.**
-dontwarn org.apache.log4j.**
-dontwarn org.brotli.**
-dontwarn com.github.luben.zstd.**
# Android uses password and public-key authentication. Kerberos is unavailable.
-dontwarn org.ietf.jgss.**

# JavaScript calls these names from the packaged terminal renderer.
-keepclassmembers class io.github.sownix21.nodex.ShellInput { @android.webkit.JavascriptInterface <methods>; }
