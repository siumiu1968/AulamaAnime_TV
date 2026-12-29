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

-keep class com.jing.sakura.http.** {*;}

# OpenCC's Instances.singleton creates the segmenter, converter and dictionaries by reflection.
-keep,allowobfuscation class com.github.houbb.opencc4j.support.segment.impl.FastForwardSegment { public <init>(); }
-keep,allowobfuscation class com.github.houbb.opencc4j.support.datamap.impl.DataMapDefault { public <init>(); }
-keep,allowobfuscation class com.github.houbb.opencc4j.support.convert.core.impl.DefaultUnitConvert { public <init>(); }
-keep,allowobfuscation class com.github.houbb.opencc4j.support.data.impl.ST*Data { public <init>(); }
-keep,allowobfuscation class com.github.houbb.opencc4j.support.data.impl.TS*Data { public <init>(); }

# These names are part of the existing on-disk JSON format. Retain fields read
# through Gson even when upgrading from a build that did not use R8.
-keep,allowoptimization class com.jing.sakura.data.** { <fields>; }
-keep,allowoptimization class com.jing.sakura.detail.DetailPageCache$Entry { <fields>; }
-keep,allowoptimization class com.jing.sakura.detail.DetailPageCache$Rating { <fields>; }
-keep,allowoptimization class com.jing.sakura.auth.AuthSession { <fields>; }
-keep,allowoptimization class com.jing.sakura.auth.AulamaAccount { <fields>; }
-keep,allowoptimization class com.jing.sakura.auth.FavoritePayload { <fields>; }
-keep,allowoptimization class com.jing.sakura.auth.QueuedPlaybackHistory { <fields>; }
-keep,allowoptimization class com.jing.sakura.auth.PlaybackHistoryPayload { <fields>; }
-keep,allowoptimization class com.jing.sakura.auth.QueuedSearchHistoryMutation { <fields>; }
-keep enum com.jing.sakura.auth.SearchHistoryMutationType { *; }
-keep,allowoptimization class kotlin.Pair { <fields>; }

# Android uses JAAD's AAC decoder directly. Its optional Java Sound desktop
# plugin is excluded from the APK and cannot be loaded on TV.
-dontwarn javax.sound.sampled.AudioFileFormat$Type
-dontwarn javax.sound.sampled.AudioFormat$Encoding
-dontwarn javax.sound.sampled.spi.AudioFileReader

# Gson uses generic type information stored in a class file when working with
# fields. Proguard removes such information by default, keep it.
-keepattributes Signature

# This is also needed for R8 in compat mode since multiple
# optimizations will remove the generic signature such as class
# merging and argument removal. See:
# https://r8.googlesource.com/r8/+/refs/heads/main/compatibility-faq.md#troubleshooting-gson-gson
-keep class com.google.gson.reflect.TypeToken { *; }
-keep class * extends com.google.gson.reflect.TypeToken

# Optional. For using GSON @Expose annotation
-keepattributes AnnotationDefault,RuntimeVisibleAnnotations

# Leanback exposes progress colours but not the background or the gradient.
-keepclassmembers class androidx.leanback.widget.SeekBar {
    android.graphics.Paint mBackgroundPaint;
    android.graphics.Paint mProgressPaint;
}
