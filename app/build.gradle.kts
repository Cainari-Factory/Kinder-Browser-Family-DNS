plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.cainarifactory.kinderbrowser"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.cainarifactory.kinderbrowser"
        minSdk = 24
        targetSdk = 35
        versionCode = 3
        versionName = "1.2"
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("armeabi-v7a", "arm64-v8a", "x86_64")
            isUniversalApk = false
        }
    }

    buildTypes {
        debug {
            ndk {
                abiFilters += setOf("x86_64")
            }
        }
        release {
            isMinifyEnabled = false
            // This public GitHub APK follows the project's existing debug-key distribution model.
            // A private release keystore is not available in this repository/workflow.
            signingConfig = signingConfigs.getByName("debug")
            ndk {
                abiFilters += setOf("armeabi-v7a", "arm64-v8a", "x86_64")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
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

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.0")
    implementation("org.mozilla.geckoview:geckoview:162.0.20261204170453")

    testImplementation("junit:junit:4.13.2")
}
