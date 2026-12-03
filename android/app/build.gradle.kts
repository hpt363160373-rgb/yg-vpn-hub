plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// 内置订阅: 指向本仓库 dist/ (由 Actions 每日采集), 多路回退在 SubStore 里
val subUser = "hpt363160373-rgb"
val subRepo = "yg-vpn-hub"

android {
    namespace = "com.yg.vpnhub"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.yg.vpnhub"
        minSdk = 26
        targetSdk = 34
        versionCode = 2
        versionName = "1.2.0"
        buildConfigField("String", "SUB_USER", "\"$subUser\"")
        buildConfigField("String", "SUB_REPO", "\"$subRepo\"")
        buildConfigField("String", "SUB_URL", "\"https://raw.githubusercontent.com/$subUser/$subRepo/main/dist/sub.txt\"")
        ndk { abiFilters += listOf("arm64-v8a") }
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
        resources.excludes += setOf("META-INF/*", "META-INF/**")
        // 只保留 arm64, 砍掉 aar 里其它 ABI 的 so
        jniLibs.excludes += setOf(
            "lib/armeabi-v7a/**",
            "lib/x86/**",
            "lib/x86_64/**",
        )
    }

    buildTypes {
        debug {
            applicationIdSuffix = ""
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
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
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // 可选: 把 AndroidLibXrayLite 的 aar 放进 app/libs 即自动接入内核
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar", "*.jar"))))

    debugImplementation("androidx.compose.ui:ui-tooling")
}
