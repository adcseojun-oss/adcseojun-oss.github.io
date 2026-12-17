plugins {
    id("com.android.application")
}

android {
    namespace = "com.adeccokorea.badgetag"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.adeccokorea.badgetag"
        minSdk = 26
        targetSdk = 35
        versionCode = (System.getenv("BT_VERSION_CODE") ?: "1").toInt()
        versionName = System.getenv("BT_VERSION_NAME") ?: "1.0.0"
    }

    signingConfigs {
        create("release") {
            // 고정 서명 키 — 업데이트가 기존 앱 위에 설치되려면 매번 같은 키여야 함
            storeFile = rootProject.file("keys/badgetag.jks")
            storePassword = "badgetag2026"
            keyAlias = "badgetag"
            keyPassword = "badgetag2026"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { buildConfig = true }
}

dependencies {
    implementation("androidx.core:core:1.15.0")
}
