plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// CI passes a fixed key so that a new build installs over the previous one.
val signingStore: String? = System.getenv("SIGNING_STORE_FILE")

android {
    namespace = "dev.stz.player"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "dev.stz.player"
        minSdk = 31
        targetSdk = 36
        versionCode = System.getenv("BUILD_NUMBER")?.toInt() ?: 1
        versionName = "0.1.$versionCode"
        ndk { abiFilters += "arm64-v8a" }
    }

    signingConfigs {
        if (!signingStore.isNullOrEmpty()) {
            getByName("debug") {
                storeFile = file(signingStore)
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            // The same key as before, so the new APK installs over the old one.
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures { compose = true }
}

dependencies {
    val media3 = "1.11.1"

    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.core:core-ktx:1.19.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")

    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-session:$media3")
    implementation("androidx.media3:media3-decoder:$media3")
    // FLAC decoder built from source by scripts/build_ffmpeg_decoder.sh.
    implementation(files("libs/ffmpeg-decoder.aar"))

    implementation("dev.chrisbanes.haze:haze:1.7.3")
    implementation("androidx.palette:palette:1.0.0")
    testImplementation("junit:junit:4.13.2")
    implementation(project(":usbdac"))
    implementation("com.jakewharton.timber:timber:5.0.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
}
