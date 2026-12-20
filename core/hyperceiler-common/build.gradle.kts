// HyperCeiler library/common 原样搬运（31 源文件）：:provision 只用其中 6 个类，
// 但那 6 个又牵扯 PrefsBridge/PrefsConfigurator/PermissionUtils/AppSettingsStore，
// 整包搬比逐类裁剪更省事，也满足「1:1 copy」要求。
plugins {
    id("com.android.library")
}

android {
    namespace = "com.sevtinge.hyperceiler.common"
    compileSdk = 37
    defaultConfig {
        minSdk = 28
        buildConfigField("String", "APP_MODULE_ID", "\"com.sevtinge.hyperceiler\"")
    }
    buildFeatures {
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    jvmToolchain(21)
}

dependencies {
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
}
