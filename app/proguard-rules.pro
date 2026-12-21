# ---- R8 / ProGuard 规则（minifyEnabled = true）----

# 保留行号用于崩溃定位（release 也保留 line table 便于排查）
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# 我们的核心类：被 JNI / 反射 / Compose 状态机制引用，防裁剪
-keep class dev.mangahost.app.** { *; }

# Compose runtime：Compose 的 `remember` / 状态对象靠类名字段访问
-keep class androidx.compose.runtime.** { *; }
-keepclassmembers class androidx.compose.runtime.** { *; }

# miuix（KMP + Compose）—— 被 Compose 反射与序列化访问
-keep class top.yukonga.miuix.** { *; }
-keepclassmembers class top.yukonga.miuix.** { *; }

# material-kolor（动态取色，读反射枚举）
-keep class com.materialkolor.** { *; }

# Kotlin 元数据 / 协程
-keep class kotlin.** { *; }
-keep class kotlinx.coroutines.** { *; }
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod

# 不裁剪 Compose 编译器生成的 lambda 与 @Composable
-keepclassmembers class ** {
    public void **(androidx.compose.runtime.Composer, int);
}
-dontwarn androidx.compose.**
-dontwarn top.yukonga.miuix.**
-dontwarn kotlinx.**
-dontwarn com.materialkolor.**

# 移除 Log.d 等（release 减体积）
-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int v(...);
}

# fan.miuix（HyperCeiler 原版 provision/common 依赖的 AAR）：引用 MIUI / AOSP 平台内部类，
# 这些类在编译期 SDK 里不存在（仅存在于设备 bootclasspath），R8 全量 minify 会报 Missing class。
-dontwarn fan.**
-dontwarn miui.util.HapticFeedbackUtil
-dontwarn com.android.internal.view.menu.MenuBuilder
-dontwarn com.android.internal.**
-keep class fan.** { *; }
-keep class com.sevtinge.hyperceiler.common.** { *; }

# Coil 3（图片加载）：ServiceLoaderComponentRegistry / OkHttpNetworkFetcher 反射发现
-keep class coil3.** { *; }
-keep class coil3.network.** { *; }
-keep class coil3.network.okhttp.** { *; }
-keep class okhttp3.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**
