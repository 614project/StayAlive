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
        versionCode = 4
        versionName = "1.3"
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
    buildFeatures {
        compose = true
    }
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
