# Media3
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**

# kotlinx-serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.muse.**$$serializer { *; }
-keepclassmembers class com.muse.** { *** Companion; }
-keepclasseswithmembers class com.muse.** { kotlinx.serialization.KSerializer serializer(...); }

# Node JNI 桥接：native 方法名和 @JvmStatic 回调名必须与 native-lib.cpp 的 JNIEXPORT / GetStaticMethodID 一致
-keep class com.muse.core.noderuntime.NodeJniBridge { *; }

# ProviderError 子类通过类名区分（日志 / when 分支），保留可读名
-keepnames class com.muse.core.model.ProviderError$* { *; }
