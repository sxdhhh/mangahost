plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.mangahost.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "dev.mangahost.app"
        minSdk = 28
        targetSdk = 37
        // ★ 2026-12-20：版本号必须随每次 CI 构建递增，否则 UpdateCenter 无法判断更新
        //   （此前恒为 1/"1.0.0" → 任何 release 的 vN 都 > 1 → 每次启动都弹更新）。
        //   CI 传入 BUILD_NUMBER=${{ github.run_number }}；本地默认 1。
                val buildNumber = (System.getenv("BUILD_NUMBER") ?: "1").toIntOrNull() ?: 1
        versionCode = buildNumber
        versionName = "v$buildNumber"
    }

    signingConfigs {
        // release 用 debug 签名兜底（CI 无私有 keystore）。
        // debug 签名是 androiddebugkey，所有人都能重签同名包 —— 但对本应用无妨。
        create("ciRelease") {
            storeFile = file(System.getProperty("user.home") + "/.android/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.getByName("ciRelease")
            isDebuggable = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            // libnode.so / libcloudflared.so 必须在安装时解压到 nativeLibraryDir
            // （W^X 下 nativeLibraryDir 才允许执行；见 NodeRuntime.kt 的注释）
            useLegacyPackaging = true
        }
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.material.icons.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    // miuix（与逆向系老叟 / Praxis 同源）
    implementation(libs.miuix.ui)
    implementation(libs.miuix.icons)
    implementation(libs.miuix.blur)
    implementation(libs.miuix.shader)
    implementation(libs.miuix.nav)
    implementation(libs.miuix.preference)
    // HyperCeiler provision 引导（1:1 搬运）：Startup → Permission → Terms → Basic → Congratulation
    implementation(project(":provision"))

    implementation(libs.materialkolor)
    // Kyant backdrop：液态玻璃开关（LiquidToggle，Praxis 同款）+ 形状
    implementation(libs.kyant.backdrop)
    implementation(libs.kyant.shapes)
    // 小米穿戴 SDK（xms-wearable 1.4）：手机经「小米运动健康」与手表 @system.interconnect 通信
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar", "*.jar"))))
}

kotlin {
    jvmToolchain(21)
}
