plugins {
    id("com.android.application")
}

android {
    namespace = "app.glassticker"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.glassticker"
        minSdk = 31
        targetSdk = 36
        versionCode = 2
        versionName = "0.2.0"
    }

    // 저장소에 포함된 고정 디버그 키로 서명 → 다시 빌드해도 덮어쓰기 설치가 됩니다.
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // Hi Rokid 앱의 외부 앱 서비스(AIDL) 인터페이스를 쓰기 위한 공식 SDK
    implementation("com.rokid.cxr:client-l:1.1.0")

    testImplementation("org.json:json:20240303")
}
