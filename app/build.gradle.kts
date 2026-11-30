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
    signingConfigs {
        // 저장소에 고정된 디버그 키. CI 러너는 매번 새 디버그 키를 만들기 때문에
        // 이 키가 없으면 빌드마다 서명이 달라져 기존 앱 위에 업데이트 설치가 되지 않는다.
        getByName("debug") {
            storeFile = file("stayalive-debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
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
