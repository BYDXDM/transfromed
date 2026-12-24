# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile

# Tink 用到的 errorprone 注解只在编译期存在，运行时没有这些类，R8 会当成缺失类报错
-dontwarn com.google.errorprone.annotations.**

# jump3r 是 LGPL 的 LAME 移植：保留类名既满足 LGPL「可替换库」的要求，也避免 R8 在尚未真机实测的 release 包里裁掉或改写编码器
-keep class de.sciss.jump3r.** { *; }
# 上面这条 keep 会把 de.sciss.jump3r.lowlevel.LameEncoder 一并保留，而它引用的是 JDK 才有的
# javax.sound.sampled.AudioFormat（Android 上没有）。我们只用 mp3 包里的 Lame/Mp3StreamEncoder，
# 从不加载 lowlevel 那套包装类，所以只是声明缺失、不会真的解析失败，抑制警告即可。
-dontwarn javax.sound.sampled.**

# 原生 LAME JNI 桥接：方法名与 C 导出符号绑定，不能被 R8 改名
-keep class com.example.transfer.NativeLameBridge { *; }
