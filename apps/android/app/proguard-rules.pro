# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# disable obfuscation
-dontobfuscate

# Keep JNI interface
-keep class com.osfans.trime.core.* { *; }

# alpha74 永久护栏：RimeApi 接口与 Rime/JNI 桥接类显式强保持。
# 背景：alpha69 给 RimeApi 加 processKeyBatch / flushResponseNow 后，wanwen 里的
# 匿名接口委托（object : RimeApi by realRime）在 R8 release 下缺委派方法，
# 真机每键 AbstractMethodError；这里锁住接口与 native 桥接，防未来新增 value class 签名再被裁。
-keep interface com.osfans.trime.core.RimeApi { *; }
-keep class com.osfans.trime.core.Rime { *; }
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# remove kotlin null checks
-assumenosideeffects class kotlin.jvm.internal.Intrinsics {
    static void checkNotNull(...);
    static void checkExpressionValueIsNotNull(...);
    static void checkNotNullExpressionValue(...);
    static void checkReturnedValueIsNotNull(...);
    static void checkFieldIsNotNull(...);
    static void checkParameterIsNotNull(...);
    static void checkNotNullParameter(...);
}

# Uncomment this to preserve the line number information for
# debugging stack traces.
-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile
