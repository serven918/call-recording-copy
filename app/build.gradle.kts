plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.calltranscript.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.calltranscript.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 18
        versionName = "2.7"
    }

    // 固定签名：以后重新编译的新版本可以直接覆盖安装。
    // 签名文件 release.keystore 不上传到 GitHub（防止别人冒充更新）；
    // 没有这个文件时自动改用临时签名，同样能编译，但不能覆盖安装用原签名装的版本。
    val keystore = file("release.keystore")
    signingConfigs {
        if (keystore.exists()) {
            create("fixed") {
                storeFile = keystore
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("fixed") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.09.03"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.work:work-runtime-ktx:2.9.1")

}
