plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "dev.stayalive"
    compileSdk = 34

    defaultConfig {
        applicationId = "dev.stayalive"
        minSdk = 26
        // Termux 방식: 낮은 targetSdk 로 최신 안드로이드의 FGS 타입/타임아웃 규제를 피함 (사이드로딩 전용)
        targetSdk = 28
        versionCode = 2
        versionName = "1.1"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}
