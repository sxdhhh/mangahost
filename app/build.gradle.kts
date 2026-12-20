plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.mangahost.app"
    compileSdk = 37

    defaultConfig {
        // [2026-12-20] applicationId 必须与手表快应用「腕上漫画」同包名：
        // xms-wearable 的 MessageApi.sendMessage(nodeId, bytes) 没有包名参数，
        // 「小米运动健康」按 Binder.getCallingUid() 推出调用方包名、只投递给
        // 手表上同包名的快应用（否则 Status.RESULT_PACKAGE_NOT_INSTALLED = app not installed）。
        // 手表端是 moe.yzf.comic（bandcomic/src/manifest.json），所以这里必须同名。
        // namespace 保持 dev.mangahost.app 不变（源码包/类名不受影响）。
        applicationId = "moe.yzf.comic"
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
        // [2026-12-20] 自签证书（与手表端「腕上漫画」RPK 同一张可自签证书）——
        // 小米运动健康要求手机 APK 的签名指纹 == 手表 RPK 的签名指纹
        // （否则 Status.RESULT_SIGNATURE_VERIFY_FAILED = fingerprint verify failed）。
        // RPK 用 bandcomic/sign/release/{private,certificate}.pem 自签，
        // 指纹 SHA-1 30:B5:E9:B2:26:12:6E:72:E6:B2:87:08:62:46:93:D0:78:1D:81:32。
        // APK 用同一把私钥转出的 PKCS12（keystore/mangahost.jks），指纹即一致。
        create("ciRelease") {
            storeFile = file("../keystore/mangahost.jks")
            storePassword = "mangahost"
            keyAlias = "mangahost"
            keyPassword = "mangahost"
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
