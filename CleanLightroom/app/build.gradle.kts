import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) {
        keystorePropsFile.inputStream().use { load(it) }
    }
}
val hasReleaseKeystore = keystorePropsFile.exists() &&
    !keystoreProps.getProperty("storeFile").isNullOrBlank() &&
    rootProject.file(keystoreProps.getProperty("storeFile")).exists()

android {
    namespace = "com.cleanlr"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.cleanlr"
        minSdk = 26
        targetSdk = 35
        versionCode = 5
        versionName = "1.5.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // ABI Optimization:
        // - Pass `-PphoneOnly=true` (e.g. for Motorola Edge 60 Fusion / modern arm64 phones) to package ONLY arm64-v8a (~35-52MB smaller APK!).
        // - Default debug packages 64-bit arm64-v8a + x86_64 (drops legacy 32-bit armeabi-v7a & x86, saving ~25MB while supporting both phone & emulator).
        val phoneOnly = (project.findProperty("phoneOnly") as? String)?.toBoolean() ?: false
        ndk {
            if (phoneOnly) {
                abiFilters += listOf("arm64-v8a")
            } else {
                abiFilters += listOf("arm64-v8a", "x86_64")
            }
        }
    }

    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (hasReleaseKeystore) {
                signingConfig = signingConfigs.getByName("release")
            }
            ndk {
                abiFilters.clear()
                abiFilters += listOf("arm64-v8a")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    kotlinOptions {
        jvmTarget = "21"
    }
    buildFeatures {
        compose = true
    }
    // Auto-enable C++17 16-bit Native RAW Demosaic (CMake/NDK) when NDK+CMake are available or -PenableNativeRaw=true
    val forceNativeRaw = (project.findProperty("enableNativeRaw") as? String)?.toBoolean() ?: false
    val localPropsFile = rootProject.file("local.properties")
    val sdkDirPath = Properties().apply {
        if (localPropsFile.exists()) localPropsFile.inputStream().use { load(it) }
    }.getProperty("sdk.dir") ?: System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
    val hasNdkAndCmake = sdkDirPath != null &&
        file("$sdkDirPath/ndk").let { it.exists() && (it.listFiles()?.isNotEmpty() == true) } &&
        file("$sdkDirPath/cmake").let { it.exists() && (it.listFiles()?.isNotEmpty() == true) }
    if (forceNativeRaw || hasNdkAndCmake) {
        externalNativeBuild {
            cmake {
                path = file("src/main/cpp/CMakeLists.txt")
                version = "3.22.1"
            }
        }
    }

    androidResources {
        noCompress += listOf("onnx", "ort", "bin", "safetensors")
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")
    
    // Native ONNX Runtime Android (QNN / NNAPI / GPU / XNNPACK)
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")
    
    // Compose
    val composeBom = platform("androidx.compose:compose-bom:2024.10.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    
    // WorkManager & Background Tasks
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    
    // Serialization & Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    
    // Exif metadata support
    implementation("androidx.exifinterface:exifinterface:1.3.7")

    // ART Baseline Profile Installer (cuts cold-start & first-frame jank by 25-40%)
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")

    // Google Play Services Identity (AuthorizationClient for optional Google Drive OAuth)
    implementation("com.google.android.gms:play-services-auth:21.2.0")

    // Media3 (ExoPlayer + Transformer + GLSL Effects for Video & Reels Editing)
    val media3Version = "1.5.1"
    implementation("androidx.media3:media3-exoplayer:$media3Version")
    implementation("androidx.media3:media3-transformer:$media3Version")
    implementation("androidx.media3:media3-effect:$media3Version")
    implementation("androidx.media3:media3-common:$media3Version")
    implementation("androidx.media3:media3-ui:$media3Version")

    // Testing
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
