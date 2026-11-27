plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// 改成你的 GitHub 用户名和仓库名。订阅地址自动推导:
// 主 raw.githubusercontent (push 即生效), 备 GitHub Pages (可选)
val subUser = "YG-USER"
val subRepo = "yg-vpn-hub"

android {
    namespace = "com.yg.vpnhub"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.yg.vpnhub"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0.0"
        buildConfigField("String", "SUB_URL", "\"https://raw.githubusercontent.com/$subUser/$subRepo/main/dist/sub.json\"")
        buildConfigField("String", "PAGES_URL", "\"https://$subUser.github.io/$subRepo/sub.json\"")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    packaging {
        resources.excludes += setOf("META-INF/*")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation(platform("androidx.compose:compose-bom:2024.09.03"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.work:work-runtime-ktx:2.9.1")

    // Xray 内核 (与 v2rayNG 同源)。首次构建前把 [版本] 换成
    // jitpack.io 上 AndroidLibXrayLite 的最新 release 号。
    // 坐标/版本见: https://jitpack.io/#torinko/AndroidLibXrayLite
    // implementation("com.github.torinko:AndroidLibXrayLite:[版本]")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
