import java.io.File

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.bambusnaptap"
    compileSdk = 35

    val resolvedVersionName = (System.getenv("ANDROID_VERSION_NAME") ?: "1.0.0")
        .trim()
        .removePrefix("v")
        .ifBlank { "1.0.0" }
    val resolvedVersionCode = System.getenv("ANDROID_VERSION_CODE")?.let { raw ->
        raw.trim().toIntOrNull()?.takeIf { it > 0 }
            ?: error("ANDROID_VERSION_CODE must be a positive Int")
    } ?: 1

    defaultConfig {
        applicationId = "com.spoolsnaptap"
        minSdk = 26
        targetSdk = 35
        versionCode = resolvedVersionCode
        versionName = resolvedVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Build lean per-ABI APKs (< 20 MiB each) for all mainstream Android architectures
    // supported by ML Kit & CameraX, plus a universal fallback APK.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
            isUniversalApk = true
        }
    }

    val envKeystorePath = System.getenv("ANDROID_KEYSTORE_PATH")
        ?: System.getenv("KEYSTORE_PATH")
    val hasReleaseKeystore = !envKeystorePath.isNullOrBlank() && File(envKeystorePath).isFile
    check(System.getenv("ANDROID_REQUIRE_RELEASE_SIGNING") != "true" || hasReleaseKeystore) {
        "Release signing was requested but ANDROID_KEYSTORE_PATH is missing"
    }

    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                storeFile = File(envKeystorePath!!)
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                    ?: System.getenv("KEYSTORE_PASSWORD")
                    ?: ""
                keyAlias = System.getenv("ANDROID_KEY_ALIAS")
                    ?: System.getenv("KEY_ALIAS")
                    ?: ""
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
                    ?: System.getenv("KEY_PASSWORD")
                    ?: ""
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // Fall back to debug signing when keystore env vars are absent so app-release.apk
            // can be installed directly onto test hardware (e.g. Xiaomi 14) via `adb install`.
            signingConfig = if (hasReleaseKeystore) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            // MANDATORY for < 20 MiB per-ABI APKs: compresses libmlkit_google_ocr_pipeline.so
            // inside each APK (e.g. arm64-v8a 10.55 MiB raw -> 4.20 MiB compressed).
            useLegacyPackaging = true
        }
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/DEPENDENCIES",
                "/META-INF/LICENSE*",
                "/META-INF/NOTICE*",
                "third_party_licenses.*",
                "DebugProbesKt.bin",
            )
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.1")
    implementation("androidx.navigation:navigation-compose:2.9.0")

    // Jetpack Compose (Maven-verified for compileSdk 35 & AGP 8.9.1)
    implementation(platform("androidx.compose:compose-bom:2025.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    // Core icons only (avoid material-icons-extended to keep DEX lean)
    implementation("androidx.compose.material:material-icons-core")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // CameraX 1.5.3 (Maven-verified for compileSdk 35 & AGP 8.9.1)
    val cameraXVersion = "1.5.3"
    implementation("androidx.camera:camera-core:$cameraXVersion")
    implementation("androidx.camera:camera-camera2:$cameraXVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraXVersion")
    implementation("androidx.camera:camera-view:$cameraXVersion")

    // Bundled offline Chinese + Latin OCR (includes both Hani_ctc & Latn_ctc; zero GMS runtime required; NO barcode libs)
    implementation("com.google.mlkit:text-recognition-chinese:16.0.1") {
        // Only the bundled recognizer is needed. Its logging calls use our offline Java sink.
        exclude(group = "com.google.android.datatransport")
    }

    // Local Room ledger + DataStore settings
    val roomVersion = "2.7.2"
    implementation("androidx.room:room-runtime:$roomVersion")
    implementation("androidx.room:room-ktx:$roomVersion")
    ksp("androidx.room:room-compiler:$roomVersion")

    implementation("androidx.datastore:datastore-preferences:1.1.7")

    // Serialization & Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    // JVM Unit Tests
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.xerial:sqlite-jdbc:3.41.2.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
}
