// HyperCeiler library/provision 1:1 搬运（50 java / 73 res / 2 aidl / assets / 4 glsl）。
//
// 它与上游的差异只有两处，且都是 gradle 配置（源码不碰）：
//  - minSdk 28（上游 35 → 28，与 fan.miuix 1.0.13.0 全部 24 个 AAR 的 minSdk 一致）
//  - 使用项目统一的 AGP / Java 21 工具链
plugins {
    id("com.android.library")
}

android {
    namespace = "com.sevtinge.hyperceiler.provision"
    compileSdk = 37
    defaultConfig {
        minSdk = 28
    }
    buildFeatures {
        aidl = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    sourceSets {
        getByName("main") {
            assets.srcDirs("src/main/assets")
        }
    }
    lint {
        // 上游 17 个 locale 的翻译进度不齐（缺 key 属 warning），不让它挡住构建
        disable += "MissingTranslation"
    }
}

dependencies {
    api(project(":core:hyperceiler-common"))

    // 23 个 fan.miuix AAR（本地仓库），与 HyperCeiler 2.10.166 同版。
    api("fan.miuix:animation:1.0.13.0")
    api("fan.miuix:appcompat:1.0.13.0")
    api("fan.miuix:basewidget:1.0.13.0")
    api("fan.miuix:bottomsheet:1.0.13.0")
    api("fan.miuix:cardview:1.0.13.0")
    api("fan.miuix:core:1.0.13.0")
    api("fan.miuix:flexible:1.0.13.0")
    api("fan.miuix:folme:1.0.13.0")
    api("fan.miuix:graphics:1.0.13.0")
    api("fan.miuix:haptic:1.0.13.0")
    api("fan.miuix:navigator:1.0.13.0")
    api("fan.miuix:nestedheader:1.0.13.0")
    api("fan.miuix:pickerwidget:1.0.13.0")
    api("fan.miuix:popupwidget:1.0.13.0")
    api("fan.miuix:preference:1.0.13.0")
    api("fan.miuix:recyclerview:1.0.13.0")
    api("fan.miuix:slidingwidget:1.0.13.0")
    api("fan.miuix:smooth:1.0.13.0")
    api("fan.miuix:springback:1.0.13.0")
    api("fan.miuix:stretchablewidget:1.0.13.0")
    api("fan.miuix:theme:1.0.13.0")
    api("fan.miuix:transition:1.0.13.0")
    api("fan.miuix:viewpager:1.0.13.0")
    api("fan.miuix:viewpager2:1.0.13.0")

    // provision 的 Activity 继承 AppCompatActivity（fan/appcompat 那份是 HyperCeiler
    // 自己打包的同名类，只有 37 个 androidx 类，缺 AppCompatActivity）
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.fragment:fragment:1.9.0")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("androidx.activity:activity:1.13.0")
    implementation("androidx.core:core-ktx:1.19.0")
    implementation("androidx.annotation:annotation:1.9.1")
}

kotlin {
    jvmToolchain(21)
}
