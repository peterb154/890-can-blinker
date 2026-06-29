plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "cc.cloudshift.canblinker"
    compileSdk = 36
    // Pinned to a build-tools version already on disk, so no extra SDK download.
    buildToolsVersion = "36.1.0"

    defaultConfig {
        applicationId = "cc.cloudshift.canblinker"
        minSdk = 26          // TYPE_APPLICATION_OVERLAY + notification channels require API 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

// Intentionally zero RUNTIME dependencies beyond the Kotlin stdlib (pulled in by the
// Kotlin Android plugin) and the Android framework. No AndroidX, no Compose, no coroutines.
// JUnit is test-only and never ships in the APK.
dependencies {
    testImplementation("junit:junit:4.13.2")
}
